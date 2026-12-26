package dev.jdtech.jellyfin.application.downloads.service

import dev.jdtech.jellyfin.application.downloads.port.StoredSource
import dev.jdtech.jellyfin.domain.common.model.MediaSourceId
import dev.jdtech.jellyfin.domain.downloads.rule.EarlierVersion

/**
 * What a start does with the partial downloads its item has: go on with [resume], or remove
 * [replace] and start afresh. With neither it starts afresh and leaves what there is.
 */
data class PartialForStart(val resume: StoredSource? = null, val replace: StoredSource? = null)

/**
 * The partial of download [id] among these partial rows of one item, as a restore can bring back
 * two (#1109), else the first. Two rows that share one file (the path has no source id) are one
 * download: both go on as the first.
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
 * partial gives way (#1304, #1309).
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
        resumeDownloadId == null -> PartialForStart(replace = found)
        else -> PartialForStart()
    }
}
