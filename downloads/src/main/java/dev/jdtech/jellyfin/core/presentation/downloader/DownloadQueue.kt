package dev.jdtech.jellyfin.core.presentation.downloader

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.getSystemService
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.jdtech.jellyfin.domain.downloads.model.DownloadEffect
import dev.jdtech.jellyfin.domain.downloads.model.DownloadEvent
import dev.jdtech.jellyfin.domain.downloads.model.DownloadFailure
import dev.jdtech.jellyfin.domain.downloads.model.DownloadStage
import dev.jdtech.jellyfin.domain.downloads.model.TransferProgress
import dev.jdtech.jellyfin.domain.downloads.rule.Transition
import dev.jdtech.jellyfin.domain.downloads.rule.on
import dev.jdtech.jellyfin.domain.downloads.rule.retryBackoffMs
import dev.jdtech.jellyfin.downloads.R as DownloadsR
import dev.jdtech.jellyfin.models.DownloadFiles
import dev.jdtech.jellyfin.models.Episode
import dev.jdtech.jellyfin.models.Item
import dev.jdtech.jellyfin.models.ItemId
import dev.jdtech.jellyfin.models.Playable
import dev.jdtech.jellyfin.models.UiText
import dev.jdtech.jellyfin.models.asString
import dev.jdtech.jellyfin.repository.DataChangeEvents
import dev.jdtech.jellyfin.repository.DownloadEntry
import dev.jdtech.jellyfin.repository.DownloadEntryState
import dev.jdtech.jellyfin.repository.DownloadQueuePort
import dev.jdtech.jellyfin.repository.DownloadSettings
import dev.jdtech.jellyfin.repository.DownloadSources
import dev.jdtech.jellyfin.repository.DownloadText
import dev.jdtech.jellyfin.repository.ServerAvailability
import dev.jdtech.jellyfin.utils.Downloader
import dev.jdtech.jellyfin.utils.NetworkConnectivity
import dev.jdtech.jellyfin.utils.download.DownloadStatus
import dev.jdtech.jellyfin.utils.download.DownloadTexts
import dev.jdtech.jellyfin.utils.download.estimateCappedDownloadSize
import java.util.IdentityHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import timber.log.Timber

/**
 * CE (#560): whether [entries] hold anything the queue still has to do: a download that is running
 * or paused, or one that waits for a free slot, its retry or the network. The pump runs for as long
 * as this holds, and the download service runs for as long as the pump does.
 */
internal fun hasDownloadWork(entries: List<DownloadQueue.Entry>): Boolean = entries.any {
    it.isDownloadWork()
}

internal fun DownloadQueue.Entry.isDownloadWork(): Boolean = toStage().isWork

/** The events sent to every entry, which apply to some stages only: not worth a log line. */
private val DownloadEvent.isBroadcast: Boolean
    get() =
        this is DownloadEvent.NetworkChanged ||
            this == DownloadEvent.ServerConfirmed ||
            this is DownloadEvent.ServerConfirmedDuringPoll ||
            this == DownloadEvent.ClearFinished

/**
 * Central download scheduler. Holds a list of queued/active downloads, respects the user's
 * max-concurrent-downloads setting, and drives Downloader.downloadItem() as slots open up. Single
 * source of truth for download state across the app.
 *
 * #970, ADR 0003, step 3: what happens to one download is decided by the state machine of `domain`
 * (`DownloadStage?.on`), and the queue carries out its effects. The queue still chooses what starts
 * next, when it polls and which slots are free. [Entry] and [EntryState] are the published view of
 * each download's stage (`DownloadQueueStages.kt`).
 */
class DownloadQueue(
    private val downloader: Downloader,
    private val settings: DownloadSettings,
    private val downloadSources: DownloadSources,
    @ApplicationContext private val context: Context,
    // CE (#901): the texts of core's resources.
    private val texts: DownloadTexts,
    private val dataChanges: DataChangeEvents = DataChangeEvents(),
    private val connectivity: NetworkConnectivity = AlwaysOnline,
    // CE (#912): a download that failed for want of the server goes on when the server is back.
    private val serverAvailability: ServerAvailability = ServerAvailability.NONE,
    // #970, step 4: injected, so the tests run in virtual time; `DownloaderModule` passes the real
    // ones. Wall time for what is stored or compared with stored times (`addedAt`, `retryAt`); a
    // monotonic clock (ns) for the #912 guard, where only the order counts.
    private val wallClock: () -> Long = System::currentTimeMillis,
    private val monotonicClock: () -> Long = System::nanoTime,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + io),
) : DownloadQueuePort {
    sealed interface EntryState {
        data object Pending : EntryState

        data object Downloading : EntryState

        data object Paused : EntryState

        data object Completed : EntryState

        data class Failed(val error: UiText?) : EntryState
    }

    data class Entry(
        val id: ItemId,
        val item: Item,
        val addedAt: Long,
        val state: EntryState,
        val downloadId: Long? = null,
        val startedAt: Long? = null,
        /** 0..100 */
        val progress: Int = 0,
        /** Bytes downloaded so far, -1 if unknown. */
        val bytesDownloaded: Long = -1L,
        /** Total bytes, -1 if unknown. */
        val totalBytes: Long = -1L,
        /**
         * True when [totalBytes] is an estimate rather than a figure from the download engine —
         * happens for transcodes, whose length is not known up front so we fall back to the item's
         * original file size.
         */
        val totalBytesEstimated: Boolean = false,
        /** True when the server is transcoding this download (e.g. Dolby Vision). */
        val isTranscode: Boolean = false,
        /**
         * User-selected download quality cap (bits/sec) for this entry, or null for original
         * quality. Carried through retries.
         */
        val maxBitrate: Int? = null,
        /**
         * True when Smart Downloads queued this entry, which is what lets it remove the download
         * once the episode has been watched.
         */
        val smartQueued: Boolean = false,
        /** Moving-average bytes/sec, or 0 if not computed yet. */
        val bytesPerSecond: Long = 0L,
        /** How many times this entry has been auto-retried. */
        val retryCount: Int = 0,
        /** Epoch ms at which an auto-retry should fire, or null. */
        val retryAt: Long? = null,
        /**
         * CE (#530): a Pending entry held back because the device has no network. It starts by
         * itself once the network returns; the UI shows it as waiting for the network.
         */
        val waitingForNetwork: Boolean = false,
        /**
         * CE (#912): a Failed entry that failed for want of the server (it did not answer, as
         * opposed to refusing the download), so it goes on by itself when the server is back.
         */
        val retryWhenServerReturns: Boolean = false,
        /**
         * CE (#1003): attempt id held while [startDownload] is in flight, so a stale start's result
         * never attaches to a newer entry for the same item.
         */
        val startAttemptId: Long? = null,
    )

    private val _entries = MutableStateFlow<List<Entry>>(emptyList())
    val entries: StateFlow<List<Entry>> = _entries.asStateFlow()

    private val _queueEntries = MutableStateFlow<List<DownloadEntry>>(emptyList())
    override val queueEntries: StateFlow<List<DownloadEntry>> = _queueEntries.asStateFlow()

    private fun setEntries(entries: List<Entry>) {
        _entries.value = entries
        _queueEntries.value = entries.map { it.toDownloadEntry() }
    }

    /**
     * CE (#560): true from the moment the pump is started until it finds no work left. Both ends
     * are decided under the mutex, so this is the one place that says whether the download service
     * is needed; the service follows it instead of counting entries by itself.
     */
    private val _pumpActive = MutableStateFlow(false)
    val pumpActive: StateFlow<Boolean> = _pumpActive.asStateFlow()

    private val mutex = Mutex()
    // Serializes pending_downloads writes/deletes and reconciles them against _entries (#1002,
    // #1003).
    // Lock ordering: never acquire pendingRowMutex while holding mutex.
    private val pendingRowMutex = Mutex()

    init {
        scope.launch(io) {
            serverAvailability.serverConfirmed.collect {
                lastServerConfirmedAt = monotonicClock()
                retryAfterServerReturned()
            }
        }
    }

    /**
     * CE (#912): when the server was last confirmed, so a confirmation that arrives while the pump
     * is publishing an engine failure still counts for that failure ([pump] checks it).
     */
    @Volatile private var lastServerConfirmedAt = 0L

    // Refreshed at most every MEDIA_STREAM_RETRY_INTERVAL_MS, keyed by downloadId, by a
    // fire-and-forget check so the tight progress-polling loop below is never blocked on
    // a network call.
    private val lastMediaStreamRetryCheck = ConcurrentHashMap<Long, Long>()
    private var pumpJob: Job? = null
    private val nextStartAttemptId = AtomicLong(0L)

    /** Previous bytes + wall-clock (ms) sample per downloadId, for speed calc. */
    private val lastSamples = mutableMapOf<Long, Pair<Long, Long>>()

    override suspend fun enqueue(item: Item, maxBitrate: Int?, smartQueued: Boolean) {
        var effects = emptyList<DownloadEffect>()
        mutex.withLock {
            // A live entry of the item first: a restore can also have kept an ended one.
            val existing =
                _entries.value.firstOrNull { it.id == item.id && it.isDownloadWork() }
                    ?: _entries.value.firstOrNull { it.id == item.id }
            val stage = existing?.toStage()
            val event = DownloadEvent.Enqueue(item.id, maxBitrate, smartQueued)
            val transition = decide(item.id, stage, event, wallClock())
            effects = transition.effects
            val next = transition.stage
            if (next == null || next == stage) return@withLock
            if (existing != null && DownloadEffect.ClearSmartQueued in effects) {
                // Row 3: the user takes over a download Smart Downloads queued.
                setEntries(
                    _entries.value.map {
                        if (it === existing) next.toEntry(item, previous = existing) else it
                    }
                )
            } else {
                // Rows 1 and 2: a new entry, which replaces a failed or finished one.
                val entry = next.toEntry(item, previous = null)
                setEntries(sort(_entries.value.filter { it.id != item.id } + entry))
            }
        }
        if (DownloadEffect.SavePendingRow in effects) syncPendingRow(item.id)
        if (DownloadEffect.ClearSmartQueued in effects) claimSmartQueued(item.id)
        ensurePump()
    }

    private suspend fun claimSmartQueued(itemId: ItemId) {
        try {
            downloadSources.clearSmartQueued(itemId)
        } catch (e: Exception) {
            Timber.e(e, "Failed to mark download ${itemId.asString()} as user-started")
        }
    }

    /**
     * Re-attaches an in-flight download started in a previous app session. No-op if the item is
     * already tracked.
     */
    override suspend fun restore(item: Item, downloadId: Long) {
        mutex.withLock {
            val existing = _entries.value.firstOrNull { it.id == item.id }
            val stage = existing?.toStage()
            // Row 33: a live download is left alone; a failed or finished one is replaced, so the
            // UI shows the download in flight instead of the old end.
            val event = DownloadEvent.Reattached(item.id, downloadId)
            val next = decide(item.id, stage, event, wallClock()).stage
            if (next == null || next == stage) return@withLock
            val entry = next.toEntry(item, previous = null)
            setEntries(sort(_entries.value.filter { it.id != item.id } + entry))
        }
        ensurePump()
    }

    /**
     * Re-attaches every in-flight download from the DB. Call on app startup to recover queue state
     * after process death. Unlike the old DownloadManager model (where DM continued running
     * independently), the OkHttp engine is in-process and does NOT survive process death. So
     * restored active partials are added as [EntryState.Pending] rather than Downloading, causing
     * the pump to call startDownload -> downloadItem, which detects the existing source row and
     * resumes from the partial file via Range. Ordering: restored actives sort before fresh
     * pendings via their addedAt timestamp.
     */
    suspend fun restoreAll() {
        // CE (#573): subtitles of finished downloads that older builds left as `.download`.
        try {
            downloader.finalizeFinishedMediaStreams()
        } catch (e: Exception) {
            Timber.e(e, "Failed to finalize the subtitles of finished downloads")
        }
        val active =
            try {
                downloader.getActiveDownloads()
            } catch (e: Exception) {
                Timber.e(e, "Failed to query active downloads for restore")
                emptyList()
            }
        val pending =
            try {
                downloader.getPendingDownloads()
            } catch (e: Exception) {
                Timber.e(e, "Failed to query pending downloads for restore")
                emptyList()
            }
        if (active.isEmpty() && pending.isEmpty()) return
        mutex.withLock {
            val known = _entries.value.associate { it.id to it.toStage() }
            val now = wallClock()
            // Row 29: restored active partials re-enter as Queued, so the pump drives the resume
            // through downloadItem (which detects the existing source row and does Range resume).
            // Each is decided against the queue as it was before the restore.
            val addedActive = active.mapNotNull { restored ->
                val item = restored.item
                val stage = known[item.id]
                val event =
                    DownloadEvent.RestoredPartial(
                        item.id,
                        restored.maxBitrate,
                        restored.smartQueued,
                    )
                decide(item.id, stage, event, now)
                    .stage
                    ?.takeIf { it != stage }
                    ?.toEntry(item, previous = null)
            }
            // Row 30: a pending row of an item restored above, or already queued, is skipped.
            val activeStages = addedActive.associate { it.id to it.toStage() }
            val addedPending = pending.mapNotNull { restored ->
                val item = restored.item
                val stage = known[item.id] ?: activeStages[item.id]
                val event =
                    DownloadEvent.RestoredPending(
                        item.id,
                        restored.maxBitrate,
                        restored.smartQueued,
                        restored.addedAt,
                    )
                decide(item.id, stage, event, now)
                    .stage
                    ?.takeIf { it != stage }
                    ?.toEntry(item, previous = null)
            }
            val added = addedActive + addedPending
            if (added.isEmpty()) return@withLock
            setEntries(sort(_entries.value + added))
        }
        ensurePump()
    }

    override suspend fun enqueueAll(items: List<Item>, maxBitrate: Int?) {
        val persistedItems = mutableListOf<Item>()
        // Already queued by Smart Downloads; the user asking for them makes them theirs.
        val claimedIds = mutableSetOf<ItemId>()
        mutex.withLock {
            val before = _entries.value
            val byId = before.groupBy { it.id }
            val base = wallClock()
            val claimed = IdentityHashMap<Entry, Entry>()
            val newEntries = mutableListOf<Entry>()
            // Each item is decided against every entry of it before the call (rows 1 to 4): a
            // restore can hold two for one item, and each live one is claimed by itself. New ones
            // are one millisecond apart, so they keep the order they were given in.
            for (item in items) {
                val event = DownloadEvent.Enqueue(item.id, maxBitrate, smartQueued = false)
                val entries = byId[item.id].orEmpty()
                val live = entries.filter { it.isDownloadWork() }
                if (live.isEmpty()) {
                    val stage = entries.lastOrNull()?.toStage()
                    val next = decide(item.id, stage, event, base + newEntries.size).stage
                    if (next != null && next != stage) newEntries.add(next.toEntry(item, null))
                    continue
                }
                for (entry in live) {
                    val transition = decide(item.id, entry.toStage(), event, base)
                    if (DownloadEffect.ClearSmartQueued !in transition.effects) continue
                    claimed[entry] = transition.stage!!.toEntry(entry.item, previous = entry)
                }
                // The claim is the item's: its ended entries lose the mark too, as its rows do.
                if (entries.none { it.smartQueued }) continue
                claimedIds.add(item.id)
                entries
                    .filter { it.smartQueued && !it.isDownloadWork() }
                    .forEach { claimed[it] = it.copy(smartQueued = false) }
            }
            if (claimed.isNotEmpty()) {
                setEntries(_entries.value.map { claimed[it] ?: it })
            }
            if (newEntries.isEmpty()) return@withLock
            val newIds = newEntries.map { it.id }.toSet()
            val kept = _entries.value.filter { it.id !in newIds }
            setEntries(sort(kept + newEntries))
            persistedItems.addAll(newEntries.map { it.item })
        }
        for (item in persistedItems) {
            syncPendingRow(item.id)
        }
        claimedIds.forEach { claimSmartQueued(it) }
        ensurePump()
    }

    /**
     * Cancels a download that has not finished (its partial file and rows go too) or drops a
     * completed entry.
     */
    override fun remove(id: ItemId) {
        scope.launch(io) {
            var target: Entry? = null
            var effects = emptyList<DownloadEffect>()
            mutex.withLock {
                target = _entries.value.firstOrNull { it.id == id }
                // Rows 26 to 28: the pending row goes in any case.
                effects = decide(id, target?.toStage(), DownloadEvent.Remove, wallClock()).effects
                if (target != null) setEntries(_entries.value.filter { it.id != id })
            }
            if (DownloadEffect.DeletePendingRow in effects) syncPendingRow(id)
            val removed = target
            val cancel = effects.filterIsInstance<DownloadEffect.CancelUnfinished>().firstOrNull()
            if (removed != null && cancel != null) {
                for (dlId in unfinishedDownloadIds(removed, cancel.downloadId)) {
                    try {
                        downloader.cancelDownload(removed.item, dlId)
                    } catch (e: Exception) {
                        Timber.e(e, "Failed to cancel download for ${removed.item.name}")
                    }
                }
            }
            ensurePump()
        }
    }

    /**
     * The downloads to cancel for [entry]: [downloadId], and the others it left. Not only a running
     * or paused one: a download waiting for its auto-retry, a failed one and one restored at start
     * have no download id of their own but keep their source row and partial file, which would
     * bring them back at the next start (#426). Their ids are on the source rows.
     */
    private suspend fun unfinishedDownloadIds(entry: Entry, downloadId: Long?): List<Long> {
        val fromRows =
            try {
                downloadSources
                    .sources(entry.id)
                    .filter { DownloadFiles.isPartial(it.path) }
                    .mapNotNull { it.downloadId }
            } catch (e: Exception) {
                Timber.e(e, "Failed to read the source rows of ${entry.item.name}")
                emptyList()
            }
        return (listOfNotNull(downloadId) + fromRows).distinct()
    }

    /** Re-queues a failed entry. */
    override fun retry(id: ItemId) {
        scope.launch(io) { requeueFailed(DownloadEvent.Retry) { it.id == id } }
    }

    /**
     * CE (#912): the server answers again, so the downloads that failed for want of it go on from
     * their partial files, as if the user had pressed Retry. Others stay failed: a refusal by the
     * server is no different now.
     */
    private suspend fun retryAfterServerReturned(
        event: DownloadEvent = DownloadEvent.ServerConfirmed
    ) {
        if (requeueFailed(event)) {
            Timber.i("Server reachable again: resuming the downloads that failed without it")
        }
    }

    /**
     * Sends [event] (Retry, or the server's return) to the entries that match, and puts the Failed
     * ones it applies to back to Pending (rows 22 to 25). True when there were any.
     */
    private suspend fun requeueFailed(
        event: DownloadEvent,
        matches: (Entry) -> Boolean = { true },
    ): Boolean {
        val retried = mutableListOf<ItemId>()
        mutex.withLock {
            val now = wallClock()
            setEntries(
                sort(
                    _entries.value.map { entry ->
                        if (!matches(entry)) return@map entry
                        val stage = entry.toStage()
                        val next = decide(entry.id, stage, event, now).stage
                        if (next == null || next == stage) {
                            entry
                        } else {
                            retried.add(entry.id)
                            next.toEntry(entry.item, previous = entry)
                        }
                    }
                )
            )
        }
        for (id in retried) {
            syncPendingRow(id)
        }
        if (retried.isNotEmpty()) ensurePump()
        return retried.isNotEmpty()
    }

    /** Removes all Completed entries from the queue view. */
    fun clearCompleted() {
        scope.launch(io) {
            mutex.withLock {
                val now = wallClock()
                // Row 28: a finished download leaves the list; its files stay.
                setEntries(
                    _entries.value.filter {
                        decide(it.id, it.toStage(), DownloadEvent.ClearFinished, now).stage != null
                    }
                )
            }
        }
    }

    /**
     * True when the item has a Dolby Vision video stream. Those downloads are transcoded
     * server-side (so they play offline), which makes their final size unknown while in flight.
     */
    private fun Item.hasDolbyVision(): Boolean =
        (this as? Playable)?.sources?.any { source ->
            source.mediaStreams.any { it.videoDoViTitle != null }
        } == true

    private fun sort(entries: List<Entry>): List<Entry> {
        fun priority(state: EntryState): Int =
            when (state) {
                is EntryState.Downloading -> 0
                is EntryState.Paused -> 0
                is EntryState.Pending -> 1
                is EntryState.Failed -> 2
                is EntryState.Completed -> 3
            }
        return entries.sortedWith(
            compareBy({ priority(it.state) }, { it.startedAt ?: it.addedAt }, { it.addedAt })
        )
    }

    private suspend fun ensurePump() {
        mutex.withLock {
            if (pumpJob?.isActive == true) return
            // Keep the app process alive while we have work to pump. The service
            // stops itself once the pump is no longer active.
            _pumpActive.value = true
            DownloadPumpService.start(context)
            pumpJob =
                scope.launch(io) {
                    try {
                        pump()
                    } catch (e: Exception) {
                        Timber.e(e, "DownloadQueue pump crashed")
                        // Nothing pumps any more: let the service go. The next ensurePump()
                        // starts both again.
                        _pumpActive.value = false
                    }
                }
        }
    }

    /**
     * What one poll did to a download: the entry before it, with the engine's numbers, the engine's
     * [event] and the transition it led to.
     */
    private class Polled(
        val before: Entry,
        val event: DownloadEvent,
        val stage: DownloadStage,
        val effects: List<DownloadEffect>,
    )

    private suspend fun pump() {
        while (true) {
            // 1. Poll active downloads and transition completed/failed. Paused entries
            //    keep their engine task active, so poll them too so we can
            //    flip back to Downloading when the engine resumes (e.g. wifi reconnects).
            val active =
                _entries.value.filter {
                    it.state is EntryState.Downloading || it.state is EntryState.Paused
                }
            // Prune speed samples for download ids no longer active (removed,
            // completed, or failed).
            if (lastSamples.isNotEmpty()) {
                val activeDlIds = active.mapNotNull { it.downloadId }.toSet()
                lastSamples.keys.retainAll(activeDlIds)
                lastMediaStreamRetryCheck.keys.retainAll(activeDlIds)
            }
            if (active.isNotEmpty()) {
                val now = wallClock()
                val dlIds = active.mapNotNull { it.downloadId }
                val polledAt = monotonicClock()
                val snapshots = downloader.getProgress(dlIds)
                // By download, not by item: a restore can leave two entries of one item (#1106).
                val polled = linkedMapOf<Long, Polled>()
                for (entry in active) {
                    val dlId = entry.downloadId ?: continue
                    val snapshot = snapshots[dlId] ?: NO_TASK
                    // A server-side transcode (e.g. a Dolby Vision download) streams
                    // output of unknown length, so the engine reports totalBytes=-1.
                    // Fall back to the item's original file size as an estimate, so the
                    // UI can show an approximate %/ETA instead of a frozen 0%.
                    val originalSize =
                        (entry.item as? Playable)?.sources?.maxOfOrNull { it.size } ?: 0L
                    // A quality-capped transcode is far smaller than the original, so
                    // estimate it from the cap instead (never above the original size).
                    val cappedSize =
                        entry.maxBitrate?.let {
                            estimateCappedDownloadSize(entry.item.runtimeTicks, it)
                        } ?: 0L
                    val estimatedSize =
                        when {
                            cappedSize <= 0L -> originalSize
                            originalSize <= 0L -> cappedSize
                            else -> minOf(cappedSize, originalSize)
                        }
                    val estimating =
                        snapshot.totalBytes <= 0L &&
                            estimatedSize > 0L &&
                            snapshot.bytesDownloaded in 0 until estimatedSize
                    val effectiveTotal = if (estimating) estimatedSize else snapshot.totalBytes
                    // External subtitle/media-stream downloads have no retry/backoff of
                    // their own (unlike this entry's video downloadId, tracked above) — a
                    // transient failure otherwise permanently drops that subtitle track
                    // with no recovery. Throttled and fire-and-forget so this network call
                    // never blocks the poll loop; only while genuinely downloading, not
                    // paused/offline.
                    if (entry.state is EntryState.Downloading) {
                        val lastCheck = lastMediaStreamRetryCheck[dlId] ?: 0L
                        if (now - lastCheck >= MEDIA_STREAM_RETRY_INTERVAL_MS) {
                            lastMediaStreamRetryCheck[dlId] = now
                            val item = entry.item
                            scope.launch(io) {
                                try {
                                    downloader.retryFailedMediaStreams(item)
                                } catch (e: Exception) {
                                    Timber.w(e, "Failed to retry media streams for ${item.name}")
                                }
                            }
                        }
                    }
                    val newProgress =
                        if (estimating) {
                            // Cap at 99: the estimate may undershoot, and we only want
                            // to show 100% once the download has genuinely completed.
                            (snapshot.bytesDownloaded * 100 / estimatedSize).toInt().coerceIn(0, 99)
                        } else {
                            snapshot.progress.coerceAtLeast(0).coerceAtMost(100)
                        }
                    val speedSample =
                        nextDownloadSpeed(
                            prevSample = lastSamples[dlId],
                            currentBytes = snapshot.bytesDownloaded,
                            nowMs = now,
                            previousSpeed = entry.bytesPerSecond,
                        )
                    val speed = speedSample.bytesPerSecond
                    if (speedSample.advanced) {
                        lastSamples[dlId] = snapshot.bytesDownloaded to now
                    }
                    // Rows 12 to 16 and 19 to 21: what the engine reported.
                    val stage = entry.toStage()
                    val reported =
                        TransferProgress(
                            percent = newProgress,
                            bytesDownloaded = snapshot.bytesDownloaded,
                            totalBytes = effectiveTotal,
                            totalBytesEstimated = estimating,
                            bytesPerSecond = speed,
                        )
                    val event = engineEvent(dlId, snapshots[dlId], reported)
                    val transition = decide(entry.id, stage, event, now)
                    val next = transition.stage ?: continue
                    val bytesChanged =
                        snapshot.bytesDownloaded != entry.bytesDownloaded ||
                            effectiveTotal != entry.totalBytes ||
                            estimating != entry.totalBytesEstimated
                    val speedChanged = isSignificantSpeedChange(entry.bytesPerSecond, speed)
                    if (
                        next::class != stage::class ||
                            newProgress != entry.progress ||
                            bytesChanged ||
                            speedChanged
                    ) {
                        val before =
                            entry.copy(
                                bytesDownloaded = snapshot.bytesDownloaded,
                                totalBytes = effectiveTotal,
                                totalBytesEstimated = estimating,
                            )
                        polled[dlId] = Polled(before, event, next, transition.effects)
                    }
                }
                if (polled.isNotEmpty()) {
                    // Finalize completed downloads (rename .download → final, update
                    // DB path) BEFORE pushing the new state to observers. The
                    // DownloadsViewModel reacts to busy→idle by reloading the
                    // library — if we push first, that reload races the rename
                    // and the library tab comes up empty.
                    for ((id, done) in polled.entries.toList()) {
                        val finalize =
                            done.effects.filterIsInstance<DownloadEffect.Finalize>().firstOrNull()
                                ?: continue
                        val finalized =
                            try {
                                downloader.finalizeDownload(finalize.downloadId)
                            } catch (e: Exception) {
                                Timber.e(e, "finalizeDownload threw for ${done.before.item.name}")
                                false
                            }
                        if (!finalized) {
                            // CE (#848), row 18: the transfer is done but the file is not where
                            // the item is played from, so it is not completed. The downloader keeps
                            // the finished `.download` file and its row: Retry finalizes it again.
                            Timber.e(
                                "Failed to finalize ${done.before.item.name} (id=${finalize.downloadId})"
                            )
                        }
                        val event =
                            if (finalized) DownloadEvent.Finalized(finalize.downloadId)
                            else DownloadEvent.FinalizeFailed(finalize.downloadId)
                        val outcome = decide(done.before.id, done.stage, event, now)
                        val stage = outcome.stage ?: continue
                        polled[id] = Polled(done.before, done.event, stage, outcome.effects)
                    }
                    // Row 19: the retry waits from now, after the finalize above, so a slow
                    // finalize does not eat into the backoff.
                    val afterFinalize = wallClock()
                    for ((id, done) in polled.entries.toList()) {
                        if (done.stage !is DownloadStage.Queued) continue
                        val retry =
                            decide(done.before.id, done.before.toStage(), done.event, afterFinalize)
                        polled[id] =
                            Polled(done.before, done.event, retry.stage ?: continue, retry.effects)
                    }
                    val updates = mutableMapOf<Long?, Entry>()
                    val autoRetried = mutableListOf<ItemId>()
                    val exhausted = mutableListOf<Entry>()
                    for ((id, done) in polled) {
                        val stage = done.stage
                        // A failed download keeps its partial .download file and source row so
                        // the next attempt (auto-retry or manual retry) can resume from where it
                        // left off via Range. Only the speed sample goes.
                        if (stage is DownloadStage.Queued || stage is DownloadStage.Failed) {
                            done.before.downloadId?.let { lastSamples.remove(it) }
                        }
                        // CE (#560), row 19: a retry goes straight to waiting for it, in the same
                        // update as everything else. Published as Failed first, a queue with
                        // nothing else in flight looked finished in between.
                        if (stage is DownloadStage.Queued) {
                            autoRetried.add(done.before.id)
                            Timber.i(
                                "Auto-retry #${stage.facts.retryCount} for ${done.before.item.name} in ${retryBackoffMs(done.before.retryCount) / 1000}s"
                            )
                        }
                        if (DownloadEffect.NotifyFailure in done.effects) exhausted.add(done.before)
                        updates[id] =
                            stage.toEntry(
                                done.before.item,
                                previous = done.before,
                                failure = (stage as? DownloadStage.Failed)?.let(::failureText),
                                fromEngine = true,
                            )
                    }
                    val updated = { e: Entry ->
                        updates[e.downloadId]?.takeIf { it.id == e.id } ?: e
                    }
                    mutex.withLock { setEntries(sort(_entries.value.map(updated))) }
                    autoRetried.forEach { syncPendingRow(it) }
                    // CE (#912), row 22: the server was confirmed while these failures were being
                    // decided: that confirmation found them still running, so it is applied now.
                    if (exhausted.isNotEmpty()) {
                        val confirmedAt = lastServerConfirmedAt.takeIf { it != 0L }
                        retryAfterServerReturned(
                            DownloadEvent.ServerConfirmedDuringPoll(polledAt, confirmedAt)
                        )
                    }
                    // A finished download changes what the screens show (#251).
                    if (polled.values.any { DownloadEffect.PublishDataChange in it.effects }) {
                        dataChanges.onChanged()
                    }
                    // Notify for the failures that stay failed.
                    exhausted.forEach { notifyFailure(it.item) }
                    for (done in polled.values) {
                        if (done.stage is DownloadStage.Finished) {
                            done.before.downloadId?.let { lastSamples.remove(it) }
                        }
                    }
                }
            }

            // 2. Fill free slots from Pending queue. Without a network nothing can start: the
            //    pending entries wait for it instead of failing (#530).
            val online = connectivity.isOnline()
            markWaitingForNetwork(waiting = !online)
            val maxConcurrent = settings.maxConcurrentDownloads
            val currentlyActive =
                _entries.value.count {
                    it.state is EntryState.Downloading || it.state is EntryState.Paused
                }
            val freeSlots = (maxConcurrent - currentlyActive).coerceAtLeast(0)
            if (online && freeSlots > 0) {
                val now = wallClock()
                val pending = _entries.value.filter { it.mayStart(now) }.take(freeSlots)
                for (entry in pending) startDownload(entry)
            }

            // 3. Decide whether to keep pumping (under mutex to avoid starvation race
            //    with enqueue calling ensurePump between our check and our nulling of
            //    pumpJob).
            val shouldExit = mutex.withLock {
                if (!hasDownloadWork(_entries.value)) {
                    pumpJob = null
                    _pumpActive.value = false
                    true
                } else {
                    false
                }
            }
            if (shouldExit) return
            delay(pollIntervalMs(_entries.value.count { it.state is EntryState.Downloading }))
        }
    }

    /**
     * The machine's event for what the engine reported for [downloadId]; null [snapshot]: no task.
     */
    private fun engineEvent(
        downloadId: Long,
        snapshot: Downloader.Progress?,
        reported: TransferProgress,
    ): DownloadEvent =
        when (snapshot?.status) {
            // Row 15: the engine has no task for it.
            null -> DownloadEvent.EngineLost(downloadId)
            DownloadStatus.PENDING,
            DownloadStatus.RUNNING -> DownloadEvent.EngineRunning(downloadId, reported)
            DownloadStatus.PAUSED -> DownloadEvent.EnginePaused(downloadId, reported)
            DownloadStatus.SUCCESSFUL -> DownloadEvent.EngineSucceeded(downloadId, reported)
            DownloadStatus.FAILED ->
                DownloadEvent.EngineFailed(downloadId, snapshot.httpStatus, reported)
            // Unknown status: failed, rather than silently claiming success.
            else -> DownloadEvent.EngineFailed(downloadId, null, reported)
        }

    private suspend fun startDownload(entry: Entry) {
        val attemptId = nextStartAttemptId.incrementAndGet()
        val activeEntry = mutex.withLock {
            // Row 5: the slot and the network were checked by the pump. The entry it chose, or one
            // of
            // its item that may start now: not a sibling still in its backoff (#1106).
            val now = wallClock()
            val current =
                _entries.value.firstOrNull { it === entry }
                    ?: _entries.value.firstOrNull { it.id == entry.id && it.mayStart(now) }
                    ?: return
            val stage = current.toStage()
            val start = DownloadEvent.Start(attemptId)
            val next = decide(current.id, stage, start, now).stage
            if (next == null || next == stage) return
            val marked = next.toEntry(current.item, previous = current)
            setEntries(_entries.value.map { if (it === current) marked else it })
            marked
        }
        val storageIndex = settings.downloadStorageIndex?.toIntOrNull() ?: 0
        // A Dolby Vision item (with the setting on) or a quality-capped download may
        // be transcoded server-side, which makes the download's length unknown up
        // front — flag it so the UI can say so.
        val isTranscode =
            activeEntry.maxBitrate != null ||
                (settings.downloadTranscodeDolbyVision && activeEntry.item.hasDolbyVision())
        var threw = false
        val (downloadId, errorText) =
            try {
                downloader.downloadItem(
                    item = activeEntry.item,
                    storageIndex = storageIndex,
                    maxBitrate = activeEntry.maxBitrate,
                    smartQueued = activeEntry.smartQueued,
                )
            } catch (e: Exception) {
                Timber.e(e, "downloadItem threw for ${activeEntry.item.name}")
                threw = true
                // Surface something to the Queue UI instead of a blank error — the
                // raw exception message could leak URLs/stack info, so pick a
                // generic localized string.
                Pair(-1L, texts.downloadingError())
            }

        // Rows 6 to 10. A start that failed because the network went away is not a failure of the
        // download: it waits for the network as the queue does and is not counted as a retry
        // (#530). A failure while online stays Failed, with Retry, and goes on when the server is
        // back (#912). Until step 5 the downloader gives a text, not a reason: the text is shown.
        val event =
            if (downloadId != -1L) {
                DownloadEvent.Started(attemptId, downloadId, isTranscode)
            } else {
                DownloadEvent.StartFailed(
                    attemptId,
                    reason = if (threw) DownloadFailure.DownloadingError else null,
                    online = connectivity.isOnline(),
                )
            }
        var effects = emptyList<DownloadEffect>()
        mutex.withLock {
            val current =
                _entries.value.firstOrNull {
                    it.id == activeEntry.id && it.startAttemptId == attemptId
                }
            val stage = current?.toStage()
            val transition = decide(activeEntry.id, stage, event, wallClock())
            effects = transition.effects
            val next = transition.stage
            if (current == null || next == null || next == stage) return@withLock
            val updated = next.toEntry(current.item, previous = current, failure = errorText)
            setEntries(sort(_entries.value.map { if (it === current) updated else it }))
        }
        // CE (#1002): the pending row goes only once the downloader has written (or resumed) a
        // source row; a start that waits for the network saves it again. If the process dies
        // between the two writes, restoreAll() skips any pending row whose item already has an
        // active download.
        if (
            DownloadEffect.DeletePendingRow in effects || DownloadEffect.SavePendingRow in effects
        ) {
            syncPendingRow(activeEntry.id)
        }
        // Rows 7 and 8 (#1003): the entry was removed while the download started, maybe queued
        // again since. The engine task belongs to no live attempt, so it is cancelled instead of
        // attached to a newer entry.
        for (orphan in effects.filterIsInstance<DownloadEffect.CancelDownload>()) {
            try {
                downloader.cancelDownload(activeEntry.item, orphan.downloadId)
            } catch (e: Exception) {
                Timber.e(e, "Failed to clean up orphaned download ${activeEntry.item.name}")
            }
        }
    }

    /** Waiting, not being started, and past its retry time. */
    private fun Entry.mayStart(now: Long): Boolean =
        state is EntryState.Pending && startAttemptId == null && (retryAt == null || retryAt <= now)

    /**
     * Whether the `pending_downloads` row of a download with this entry is kept: while it is
     * queued, and while it failed waiting for the server (#1002, row 10).
     */
    private fun Entry.needsPendingRow(): Boolean =
        when (val stage = toStage()) {
            is DownloadStage.Queued -> true
            is DownloadStage.Failed -> stage.resumesWhenServerReturns
            else -> false
        }

    /**
     * Carries out the machine's [DownloadEffect.SavePendingRow] and
     * [DownloadEffect.DeletePendingRow]: reconciles the persisted `pending_downloads` row for [id]
     * with the current queue entry. Serialized by [pendingRowMutex] so concurrent `enqueue`,
     * `remove`, and `startDownload` completions cannot delete a newly queued row or leave a
     * cancelled row behind (#1002, #1003).
     */
    private suspend fun syncPendingRow(id: ItemId) {
        pendingRowMutex.withLock {
            val entry = mutex.withLock { _entries.value.firstOrNull { it.id == id } }
            if (entry != null && entry.needsPendingRow()) {
                var saved = false
                try {
                    downloader.savePendingDownload(entry.item, entry.maxBitrate, entry.smartQueued)
                    saved = true
                } catch (e: Exception) {
                    Timber.e(e, "Failed to persist pending download ${entry.item.name}")
                }
                if (saved) {
                    val dropped = mutex.withLock {
                        _entries.value.none { it.id == id && it.needsPendingRow() }
                    }
                    if (dropped) {
                        try {
                            downloader.removePendingDownload(id)
                        } catch (e: Exception) {
                            Timber.e(e, "Failed to drop stale pending row for ${entry.item.name}")
                        }
                    }
                }
            } else {
                try {
                    downloader.removePendingDownload(id)
                } catch (e: Exception) {
                    Timber.e(e, "Failed to drop persisted pending row for ${id.asString()}")
                }
            }
        }
    }

    /**
     * The machine's transition for [event] at [stage], for the download of item [id]. A pair the
     * table does not name changes nothing and is logged, except for the events sent to every entry,
     * which apply to some stages only.
     */
    private fun decide(
        id: ItemId,
        stage: DownloadStage?,
        event: DownloadEvent,
        now: Long,
    ): Transition {
        val transition = stage.on(event, now)
        if (!transition.legal && !event.isBroadcast) {
            Timber.w(
                "Download ${id.asString()}: $event does not apply to ${stage?.javaClass?.simpleName}"
            )
        }
        return transition
    }

    /** The text of a failure the poll decided (rows 18, 20 and 21). */
    private fun failureText(failed: DownloadStage.Failed): UiText? =
        when (val reason = failed.reason) {
            null -> null
            is DownloadFailure.ServerRefused -> serverRefused(reason.httpStatus)
            // The finalize (row 18). The reasons of a start come with the downloader's own text
            // until step 5 (row 10), so they never come here.
            else -> texts.downloadingError()
        }

    /** Marks the Pending entries as waiting for the network, or clears the mark (#530). */
    private suspend fun markWaitingForNetwork(waiting: Boolean) {
        fun stale(entry: Entry) =
            entry.state is EntryState.Pending && entry.waitingForNetwork != waiting
        if (_entries.value.none(::stale)) return
        mutex.withLock {
            val now = wallClock()
            // Row 11: only a queued download follows the network.
            val event = DownloadEvent.NetworkChanged(online = !waiting)
            setEntries(
                _entries.value.map { entry ->
                    val stage = entry.toStage()
                    val next = decide(entry.id, stage, event, now).stage
                    if (next == null || next == stage) entry
                    else next.toEntry(entry.item, previous = entry)
                }
            )
        }
    }

    /** The reason a download the server answered with an HTTP error shows (#383). */
    private fun serverRefused(httpStatus: Int): UiText =
        UiText.StringResource(DownloadsR.string.ce_download_error_server, httpStatus)

    private fun notifyFailure(item: Item) {
        val nm = context.getSystemService<NotificationManager>() ?: return
        if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                nm.getNotificationChannel(FAILURE_CHANNEL_ID) == null
        ) {
            nm.createNotificationChannel(
                NotificationChannel(
                    FAILURE_CHANNEL_ID,
                    context.getString(DownloadsR.string.download_failures_channel_name),
                    NotificationManager.IMPORTANCE_DEFAULT,
                )
            )
        }
        val title =
            if (item is Episode) {
                "${item.seriesName} · S%02dE%02d".format(item.parentIndexNumber, item.indexNumber)
            } else {
                item.name
            }
        val notification =
            NotificationCompat.Builder(context, FAILURE_CHANNEL_ID)
                .setSmallIcon(texts.failedNotificationIcon)
                .setContentTitle(context.getString(texts.failedNotificationTitle))
                .setContentText(title)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .build()
        // Use item hashCode as id so each failed item gets its own notification.
        nm.notify(item.id.hashCode(), notification)
    }

    /** For a queue built by hand, as the tests do: connectivity is not part of what they test. */
    private object AlwaysOnline : NetworkConnectivity {
        override fun isOnline() = true

        override fun isMetered() = false

        override fun isRoaming() = false
    }

    companion object {
        private fun DownloadQueue.Entry.toDownloadEntry(): DownloadEntry =
            DownloadEntry(
                id = id,
                item = item,
                state =
                    when (val s = state) {
                        is DownloadQueue.EntryState.Pending -> DownloadEntryState.Pending
                        is DownloadQueue.EntryState.Downloading -> DownloadEntryState.Downloading
                        is DownloadQueue.EntryState.Paused -> DownloadEntryState.Paused
                        is DownloadQueue.EntryState.Completed -> DownloadEntryState.Completed
                        is DownloadQueue.EntryState.Failed ->
                            DownloadEntryState.Failed(s.error?.toDownloadText())
                    },
                downloadId = downloadId,
                progress = progress,
                bytesDownloaded = bytesDownloaded,
                totalBytes = totalBytes,
                totalBytesEstimated = totalBytesEstimated,
                isTranscode = isTranscode,
                bytesPerSecond = bytesPerSecond,
                waitingForNetwork = waitingForNetwork,
            )

        private fun UiText.toDownloadText(): DownloadText =
            when (this) {
                is UiText.DynamicString -> DownloadText.Dynamic(value)
                is UiText.StringResource -> DownloadText.Resource(resId, *args)
            }

        private const val FAILURE_CHANNEL_ID = "download_failures"

        /** Minimum gap between checks for failed external subtitle/media-stream downloads. */
        private const val MEDIA_STREAM_RETRY_INTERVAL_MS = 30_000L

        /** What the engine reports for a download it has no task for (row 15). */
        private val NO_TASK = Downloader.Progress(DownloadStatus.FAILED, 0, -1L, -1L)

        /** A 4xx the machine takes as permanent, and a 5xx it does not (#383). */
        private const val PERMANENT_STATUS = 404
        private const val TRANSIENT_STATUS = 503

        /**
         * CE (#560, #912), rows 19 to 21: what a download the engine [failed] becomes, as the
         * machine decides it: with retries left it waits for the next, else it stays failed, and
         * goes on when the server is back if it had no reason. [permanent] (#383) stands for a 4xx,
         * a failure with a text for another status. Kept for the tests; the pump asks the machine.
         */
        internal fun afterFailure(failed: Entry, permanent: Boolean, now: Long): Entry {
            val httpStatus =
                when {
                    permanent -> PERMANENT_STATUS
                    (failed.state as? EntryState.Failed)?.error != null -> TRANSIENT_STATUS
                    else -> null
                }
            val running = failed.copy(state = EntryState.Downloading).toStage()
            val transfer = (running as DownloadStage.Running).transfer
            val event =
                DownloadEvent.EngineFailed(transfer.downloadId, httpStatus, transfer.progress)
            return when (val next = running.on(event, now).stage) {
                is DownloadStage.Failed ->
                    failed.copy(retryWhenServerReturns = next.resumesWhenServerReturns)
                else -> next!!.toEntry(failed.item, previous = failed)
            }
        }
    }
}
