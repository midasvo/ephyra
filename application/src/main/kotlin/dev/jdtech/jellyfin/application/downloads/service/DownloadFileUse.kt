package dev.jdtech.jellyfin.application.downloads.service

import dev.jdtech.jellyfin.application.downloads.port.DownloadSources
import dev.jdtech.jellyfin.application.downloads.port.StoredSource
import dev.jdtech.jellyfin.domain.common.model.MediaSourceId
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
 * Whether a start of version [id] to the file [path] has to be refused, as another download has
 * that file, finished or not. [partials] are the partials of the item that the start left alone:
 * the same version is not started again next to one, because its row would be replaced.
 */
suspend fun DownloadSources.isFileInUse(
    path: String,
    id: MediaSourceId,
    partials: List<StoredSource>,
): Boolean =
    partials.any { it.id == id } ||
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
