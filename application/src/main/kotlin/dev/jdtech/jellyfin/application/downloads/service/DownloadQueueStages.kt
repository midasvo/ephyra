package dev.jdtech.jellyfin.application.downloads.service

import dev.jdtech.jellyfin.domain.downloads.model.DownloadFacts
import dev.jdtech.jellyfin.domain.downloads.model.DownloadStage
import dev.jdtech.jellyfin.domain.downloads.model.Transfer
import dev.jdtech.jellyfin.domain.downloads.model.TransferProgress
import dev.jdtech.jellyfin.models.Item
import dev.jdtech.jellyfin.repository.DownloadText

/*
 * #970, ADR 0003, step 3: the queue decides through the download state machine of `domain`, and
 * its entries are the published view of the stages. An entry is turned into its stage before each
 * event, and the stage the machine returns back into an entry.
 *
 * The entries are still what the queue stores: step 1's characterisation tests put an entry in the
 * list directly, and `downloads` reads `Entry` and `EntryState` until step 7. Step 6 moved this
 * mapping to `application` with the queue; a failure's text is a `DownloadText` since.
 */

/** The download id of a running entry that has none, which no running entry should be. */
private const val NO_DOWNLOAD = -1L

/**
 * The stage of this entry. A failed entry's reason is not read back: every event either leaves a
 * Failed stage as it is, and the queue then keeps the entry and its text, or moves it out of
 * Failed.
 */
internal fun DownloadQueue.Entry.toStage(): DownloadStage {
    val facts = DownloadFacts(id, maxBitrate, smartQueued, addedAt, retryCount)
    val transfer =
        Transfer(
            downloadId = downloadId ?: NO_DOWNLOAD,
            // A running entry always has a start time; addedAt sorts the same way (`sort`).
            startedAt = startedAt ?: addedAt,
            isTranscode = isTranscode,
            progress =
                TransferProgress(
                    percent = progress,
                    bytesDownloaded = bytesDownloaded,
                    totalBytes = totalBytes,
                    totalBytesEstimated = totalBytesEstimated,
                    bytesPerSecond = bytesPerSecond,
                ),
        )
    return when (state) {
        DownloadQueue.EntryState.Pending ->
            DownloadStage.Queued(facts, retryAt, waitingForNetwork, startAttemptId)
        DownloadQueue.EntryState.Downloading -> DownloadStage.Running(facts, transfer)
        DownloadQueue.EntryState.Paused -> DownloadStage.Paused(facts, transfer)
        DownloadQueue.EntryState.Completed -> DownloadStage.Finished(facts, transfer)
        is DownloadQueue.EntryState.Failed ->
            DownloadStage.Failed(
                facts,
                reason = null,
                resumesWhenServerReturns = retryWhenServerReturns,
                transfer = transfer.takeIf { downloadId != null },
            )
    }
}

/**
 * The entry that shows this stage. What the stage does not hold is kept from [previous], the entry
 * before the event, or is a new entry's default when there was none (a download queued, restored or
 * re-attached afresh, for [item]).
 *
 * The numbers of a transfer (progress, bytes, speed) come from the stage only when the engine
 * reported them ([fromEngine], the poll). Otherwise they are kept, as the queue kept them before
 * step 3: a download queued again keeps its last byte counts, and the screens show bytes only while
 * it downloads, where the next poll replaces them. [failure] is the text of a Failed stage.
 */
internal fun DownloadStage.toEntry(
    item: Item,
    previous: DownloadQueue.Entry?,
    failure: DownloadText? = null,
    fromEngine: Boolean = false,
): DownloadQueue.Entry {
    val base =
        (previous
                ?: DownloadQueue.Entry(
                    id = facts.itemId,
                    item = item,
                    addedAt = facts.addedAt,
                    state = DownloadQueue.EntryState.Pending,
                ))
            .copy(
                addedAt = facts.addedAt,
                maxBitrate = facts.maxBitrate,
                smartQueued = facts.smartQueued,
                retryCount = facts.retryCount,
            )
    return when (this) {
        is DownloadStage.Queued ->
            base.copy(
                state = DownloadQueue.EntryState.Pending,
                downloadId = null,
                // #1109: a retry resumes the partial the entry was writing.
                resumeDownloadId = base.downloadId ?: base.resumeDownloadId,
                startedAt = null,
                progress = 0,
                bytesPerSecond = 0L,
                retryAt = retryAt,
                waitingForNetwork = waitingForNetwork,
                startAttemptId = startAttemptId,
                retryWhenServerReturns = false,
            )
        is DownloadStage.Running ->
            base.transferring(DownloadQueue.EntryState.Downloading, transfer, fromEngine)
        is DownloadStage.Paused ->
            base.transferring(DownloadQueue.EntryState.Paused, transfer, fromEngine)
        // Never published: the poll that finalizes publishes what the finalize came to.
        is DownloadStage.Finalizing ->
            base.transferring(DownloadQueue.EntryState.Downloading, transfer, fromEngine)
        is DownloadStage.Finished ->
            base
                .copy(state = DownloadQueue.EntryState.Completed)
                .withNumbers(transfer.progress.takeIf { fromEngine })
        is DownloadStage.Failed ->
            base
                .copy(
                    state = DownloadQueue.EntryState.Failed(failure),
                    downloadId = transfer?.downloadId,
                    retryWhenServerReturns = resumesWhenServerReturns,
                    startAttemptId = null,
                )
                .withNumbers(transfer?.progress?.takeIf { fromEngine })
    }
}

private fun DownloadQueue.Entry.transferring(
    state: DownloadQueue.EntryState,
    transfer: Transfer,
    fromEngine: Boolean,
): DownloadQueue.Entry =
    copy(
            state = state,
            downloadId = transfer.downloadId.takeIf { it != NO_DOWNLOAD } ?: downloadId,
            startedAt = transfer.startedAt,
            isTranscode = transfer.isTranscode,
            waitingForNetwork = false,
            startAttemptId = null,
        )
        .withNumbers(transfer.progress.takeIf { fromEngine })

private fun DownloadQueue.Entry.withNumbers(progress: TransferProgress?): DownloadQueue.Entry =
    if (progress == null) {
        this
    } else {
        copy(
            progress = progress.percent,
            bytesDownloaded = progress.bytesDownloaded,
            totalBytes = progress.totalBytes,
            totalBytesEstimated = progress.totalBytesEstimated,
            bytesPerSecond = progress.bytesPerSecond,
        )
    }
