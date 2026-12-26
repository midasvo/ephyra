package dev.jdtech.jellyfin.domain.downloads.rule

import dev.jdtech.jellyfin.domain.downloads.model.DownloadStage

/*
 * #970, ADR 0003 step 6: which downloads the queue starts next. The queue polls, then fills its free
 * slots from the downloads that wait, in the queue's order; this is the choice it makes there, and
 * the machine's row 5 checks the same stage again when the start is sent.
 */

/**
 * Waiting, not being started, and past its retry time ([now] in epoch milliseconds). A download
 * still in its backoff, or one whose start is in flight (#1003), does not start.
 */
fun DownloadStage.mayStart(now: Long): Boolean =
    this is DownloadStage.Queued && startAttemptId == null && (retryAt == null || retryAt <= now)

/**
 * Whether the download holds one of the queue's slots: the engine transfers it, or it was paused
 * for a network the settings forbid and keeps its slot until the engine goes on.
 */
val DownloadStage.holdsSlot: Boolean
    get() =
        this is DownloadStage.Running ||
            this is DownloadStage.Paused ||
            this is DownloadStage.Finalizing

/**
 * The order of the queue: what is transferred, then what waits, what failed and what is finished;
 * within each by when its transfer started, or else when it was queued.
 */
val queueOrder: Comparator<DownloadStage> =
    compareBy(
        { stage ->
            when (stage) {
                is DownloadStage.Running,
                is DownloadStage.Paused,
                is DownloadStage.Finalizing -> 0
                is DownloadStage.Queued -> 1
                is DownloadStage.Failed -> 2
                is DownloadStage.Finished -> 3
            }
        },
        { stage -> stage.startedAt ?: stage.facts.addedAt },
        { stage -> stage.facts.addedAt },
    )

private val DownloadStage.startedAt: Long?
    get() =
        when (this) {
            is DownloadStage.Queued -> null
            is DownloadStage.Running -> transfer.startedAt
            is DownloadStage.Paused -> transfer.startedAt
            is DownloadStage.Finalizing -> transfer.startedAt
            is DownloadStage.Finished -> transfer.startedAt
            is DownloadStage.Failed -> transfer?.startedAt
        }

/**
 * The downloads of [queue], in its order, that start now: none without a network ([online], #530),
 * else as many of those that [mayStart] as there are free slots of [maxConcurrent]. [stageOf] gives
 * the stage of each.
 */
fun <T> nextDownloads(
    queue: List<T>,
    stageOf: (T) -> DownloadStage,
    now: Long,
    maxConcurrent: Int,
    online: Boolean,
): List<T> {
    val freeSlots = (maxConcurrent - queue.count { stageOf(it).holdsSlot }).coerceAtLeast(0)
    if (!online || freeSlots == 0) return emptyList()
    return queue.filter { stageOf(it).mayStart(now) }.take(freeSlots)
}
