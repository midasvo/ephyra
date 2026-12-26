package dev.jdtech.jellyfin.application.downloads.service

import dev.jdtech.jellyfin.application.downloads.port.DownloadSources
import dev.jdtech.jellyfin.application.downloads.port.StoredSource
import dev.jdtech.jellyfin.domain.common.model.ItemId
import dev.jdtech.jellyfin.domain.common.model.MediaSourceId
import dev.jdtech.jellyfin.domain.common.model.ServerId
import dev.jdtech.jellyfin.domain.downloads.model.DownloadFiles
import dev.jdtech.jellyfin.domain.downloads.rule.EarlierVersion

/*
 * CE (#1412): a file belongs to one download. Until then the path of a movie or an episode did not
 * have the version in it, so the rows of two versions stored by an older build can have one path.
 */

/**
 * What a start does with [partials], the partial rows of its item ([partialFor]). One whose
 * finished file is another download's does not go on: its end would replace that file. The same
 * version starts afresh, to a file of its own.
 */
suspend fun DownloadSources.partialForStart(
    partials: List<StoredSource>,
    resumeDownloadId: Long?,
    sourceId: MediaSourceId?,
    maxBitrate: Int?,
    like: EarlierVersion?,
): PartialForStart {
    val choice = partials.partialFor(resumeDownloadId, sourceId, maxBitrate, like)
    val resume = choice.resume ?: return choice
    if (!finishesInAnothersFile(resume)) return choice
    return PartialForStart(replace = listOf(resume), restart = resume.id)
}

/**
 * The rows of an item when a start makes room: [goes] make way for it, [stays] do not. For a new
 * request that is at once. For a recovery ([PartialForStart.restart]) it is after every check that
 * can refuse the start (#1412): the row it removes is what tells the next try its version.
 */
class RowsAtStart(val goes: List<StoredSource>, val stays: List<StoredSource>) {
    /**
     * The transfers to stop: those of [goes], and any other to one of their files. The row of such
     * another one stays, so its entry of the queue starts it again, to a file of its own.
     */
    val transfersToStop: List<Long>
        get() {
            val paths = goes.map { it.path }.toSet()
            return (goes + stays).filter { it.path in paths }.mapNotNull { it.downloadId }
        }
}

/**
 * [RowsAtStart] of item [itemId] on [serverId], when [replace] ([PartialForStart]) make way. Read
 * again here: one that finished while the start asked the server stays.
 */
suspend fun DownloadSources.rowsAtStart(
    itemId: ItemId,
    serverId: ServerId,
    replace: List<StoredSource>,
): RowsAtStart {
    val ids = replace.map { it.downloadId }.toSet()
    val (goes, stays) =
        sourcesOfServer(itemId, serverId).partition {
            it.downloadId in ids && DownloadFiles.isPartial(it.path)
        }
    return RowsAtStart(goes, stays)
}

/**
 * Whether a start of version [id] to the file [path] has to be refused: another download has that
 * file, finished or not, or this version has a row that stays ([rows]), which the start would
 * replace. That row is a partial of another entry, or a finished download that still plays.
 */
suspend fun DownloadSources.isFileInUse(
    path: String,
    id: MediaSourceId,
    rows: RowsAtStart,
): Boolean =
    rows.stays.any {
        it.id == id && (it.downloadId != null || !DownloadFiles.isPartial(it.path))
    } ||
        (activeDownloadSources() + completedDownloadSources()).any {
            it.id != id && it.sharesFile(path)
        }

/**
 * Whether the finished file of this download in progress is another download's: it says nothing
 * about this one's transfer, and finishing this one would replace it.
 */
suspend fun DownloadSources.finishesInAnothersFile(source: StoredSource): Boolean =
    completedDownloadSources().any { it.id != source.id && it.sharesFile(source.path) }

/** The storage of a phone does not tell two names apart by case. */
private fun StoredSource.sharesFile(other: String): Boolean =
    DownloadFiles.finalPath(path).equals(DownloadFiles.finalPath(other), ignoreCase = true)
