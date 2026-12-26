package dev.jdtech.jellyfin.application.downloads.service

import dev.jdtech.jellyfin.application.downloads.port.DownloadQueueLog
import dev.jdtech.jellyfin.application.downloads.port.DownloadSources
import dev.jdtech.jellyfin.application.downloads.port.Downloader
import dev.jdtech.jellyfin.application.downloads.port.StoredSource
import dev.jdtech.jellyfin.domain.common.model.ItemId
import dev.jdtech.jellyfin.domain.common.model.MediaSourceId
import dev.jdtech.jellyfin.domain.common.model.asString
import dev.jdtech.jellyfin.domain.downloads.model.DownloadEvent
import dev.jdtech.jellyfin.domain.downloads.rule.EarlierVersion

/**
 * What a start does with the partial downloads its item has: go on with [resume], or remove
 * [replace] and start afresh. With neither it starts afresh and leaves what there is. [restart] is
 * the version to take then, when the start names none itself ([partialForStart]).
 */
data class PartialForStart(
    val resume: StoredSource? = null,
    val replace: List<StoredSource> = emptyList(),
    val restart: MediaSourceId? = null,
)

/**
 * The partial of download [id] among these partial rows of one item, as a restore can bring back
 * two (#1109), else the first. Two rows that share one file (an older build gave the versions of an
 * item one path, #1412) are one download: both go on as the first.
 */
fun List<StoredSource>.partialOf(id: Long?): StoredSource? =
    firstOrNull { own -> own.downloadId == id && none { it.path == own.path && it !== own } }
        ?: firstOrNull()

/**
 * What a start does with these partial rows of its item.
 *
 * A start that names its partial ([resumeDownloadId]) recovers that download, whatever version or
 * cap it carries. When that row is gone, it goes on with another partial only when that is what it
 * asks for, and otherwise leaves it: it belongs to another entry of the queue (#1340).
 *
 * A start that names none is a new request. It goes on with the partial it asks for again
 * ([isAskedAgain]). A request for another version, cap or comparison is another download, and the
 * partial gives way (#1304, #1309). So does another one in the same file, which goes with it, and
 * one of the version named, whose row the new download takes (#1412).
 */
fun List<StoredSource>.partialFor(
    resumeDownloadId: Long?,
    sourceId: MediaSourceId?,
    maxBitrate: Int?,
    like: EarlierVersion?,
): PartialForStart {
    val found = partialOf(resumeDownloadId) ?: return PartialForStart()
    val recovers = resumeDownloadId != null && any { it.downloadId == resumeDownloadId }
    return when {
        recovers || found.isAskedAgain(sourceId, maxBitrate, like) -> PartialForStart(found)
        resumeDownloadId == null ->
            PartialForStart(replace = filter { it.path == found.path || it.id == sourceId })
        else -> PartialForStart()
    }
}

/**
 * What the queue is told when a screen hands it download [downloadId] (row 33). What was asked for
 * stays so (#1340): a picked version, the cap and what it is like, from its source row. So does the
 * Smart Downloads mark (#1429): only a request for it makes the download the user's own.
 */
suspend fun DownloadSources.reattached(itemId: ItemId, downloadId: Long): DownloadEvent.Reattached {
    val row = sourceByDownloadId(downloadId)
    return DownloadEvent.Reattached(
        itemId,
        downloadId,
        row?.pickedId,
        row?.downloadMaxBitrate,
        row?.like,
        row?.smartQueued ?: false,
    )
}

/** The user asked for the download of [itemId]: its rows lose the Smart Downloads mark (#1429). */
suspend fun DownloadSources.claimForUser(itemId: ItemId, log: DownloadQueueLog) {
    try {
        clearSmartQueued(itemId)
    } catch (e: Exception) {
        log.error(e, "Failed to mark download ${itemId.asString()} as user-started")
    }
}

/**
 * The partials [active] found at process start, with the claims of their [pending] rows (#1432). A
 * start keeps its pending row until it is done, and a claim during the start marks that row only.
 * When the app stopped before the start was done, the source row still has the mark.
 */
suspend fun DownloadSources.withClaims(
    active: List<Downloader.ActiveDownload>,
    pending: List<Downloader.PendingDownload>,
    log: DownloadQueueLog,
): List<Downloader.ActiveDownload> {
    val ofUser = pending.filter { !it.smartQueued }.map { it.item.id }.toSet()
    return active.map {
        if (!it.smartQueued || it.item.id !in ofUser) return@map it
        claimForUser(it.item.id, log)
        it.copy(smartQueued = false)
    }
}
