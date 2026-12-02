package dev.jdtech.jellyfin.core.presentation.downloader

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import dev.jdtech.jellyfin.database.RoomDownloadStore
import dev.jdtech.jellyfin.database.ServerDatabaseDao
import dev.jdtech.jellyfin.models.Episode
import dev.jdtech.jellyfin.models.Item
import dev.jdtech.jellyfin.models.ItemId
import dev.jdtech.jellyfin.models.ItemImages
import dev.jdtech.jellyfin.models.ItemSource
import dev.jdtech.jellyfin.models.MediaSourceId
import dev.jdtech.jellyfin.models.UiText
import dev.jdtech.jellyfin.models.toItemId
import dev.jdtech.jellyfin.repository.ServerAvailability
import dev.jdtech.jellyfin.testing.asItemId
import dev.jdtech.jellyfin.testing.fakeProxy
import dev.jdtech.jellyfin.testing.kotlinName
import dev.jdtech.jellyfin.utils.Downloader
import dev.jdtech.jellyfin.utils.NetworkConnectivity
import dev.jdtech.jellyfin.utils.download.DownloadStatus
import dev.jdtech.jellyfin.utils.download.TestDownloadSettings
import dev.jdtech.jellyfin.utils.download.TestDownloadTexts
import dev.jdtech.jellyfin.utils.download.estimateCappedDownloadSize
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * #970, ADR 0003, PR 1: the rows of the download state machine's table that no test pinned, each
 * checked against the queue as it is today. The machine of PR 2 has to reproduce every one of them;
 * a test here that has to change is a change of behaviour, which is a `fix` PR of its own and never
 * part of the move. The row numbers are those of the table in
 * `docs/architecture/adr/0003-playback-and-download-use-cases.md`.
 *
 * PR 4 injected the queue's clocks, dispatcher and scope, so these tests run in virtual time
 * (`QueueVirtualTime.kt`). Rows 21 and 22 need a download with its retries used up: [lastAttempt]
 * runs the 12.5 minutes of backoff that takes in no real time.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class DownloadQueueCharacterisationTest {
    private val first = episode(1)
    private val second = episode(2)
    private val downloader = FakeDownloader()
    private val connectivity = FakeConnectivity()
    private val availability = FakeAvailability()
    private val database = FakeDatabase()
    private val observer = CoroutineScope(Dispatchers.Unconfined)

    @After
    fun tearDown() {
        observer.cancel()
        // The queue needs no cleanup: it runs on the test's backgroundScope, which runTest cancels.
    }

    // Row 1: an enqueue saves the pending row; enqueueAll adds one entry per item, in order.

    @Test
    fun `row 1, an enqueue saves the pending row with the quality and who queued it`() = runTest {
        connectivity.online = false
        val queue = queue()
        queue.enqueue(first, maxBitrate = 2_000_000, smartQueued = true)

        val entry = awaitEntry(queue, first) { it.waitingForNetwork }
        assertEquals(DownloadQueue.EntryState.Pending, entry.state)
        assertEquals(2_000_000, entry.maxBitrate)
        assertTrue(entry.smartQueued)
        assertEquals(listOf(Saved(first.id, 2_000_000, true)), downloader.saved.toList())
        assertEquals(emptyList(), downloader.removed.toList())
    }

    @Test
    fun `row 1, enqueueAll adds one entry per item in the given order and saves a row for each`() =
        runTest {
            connectivity.online = false
            val queue = queue()
            queue.enqueueAll(listOf(second, first), maxBitrate = 1_000_000)

            await(queue) { entries -> entries.size == 2 && entries.all { it.waitingForNetwork } }
            val entries = queue.entries.value
            assertEquals(listOf(second.id, first.id), entries.map { it.id })
            assertTrue(entries[0].addedAt < entries[1].addedAt)
            assertTrue(entries.all { it.maxBitrate == 1_000_000 && !it.smartQueued })
            assertEquals(
                listOf(Saved(second.id, 1_000_000, false), Saved(first.id, 1_000_000, false)),
                downloader.saved.toList(),
            )
        }

    // Row 2: an enqueue of a failed or finished download starts it afresh.

    @Test
    fun `row 2, an enqueue of a failed download queues it afresh with the new quality`() = runTest {
        downloader.startResult = { -1L to UiText.StringResource(TestDownloadTexts.START_ERROR) }
        val queue = queue()
        queue.enqueue(first, maxBitrate = 1_000_000)
        val failed = awaitEntry(queue, first) { it.state is DownloadQueue.EntryState.Failed }
        assertTrue(failed.retryWhenServerReturns)

        connectivity.online = false
        queue.enqueue(first, maxBitrate = 3_000_000)

        val fresh = awaitEntry(queue, first) { it.state is DownloadQueue.EntryState.Pending }
        assertEquals(3_000_000, fresh.maxBitrate)
        assertEquals(0, fresh.retryCount)
        assertNull(fresh.retryAt)
        assertFalse(fresh.retryWhenServerReturns)
        assertNull(fresh.downloadId)
        assertTrue(fresh.addedAt >= failed.addedAt)
        assertEquals(1, queue.entries.value.size)
        assertEquals(Saved(first.id, 3_000_000, false), downloader.saved.last())
    }

    @Test
    fun `row 2, an enqueue of a finished download queues it afresh`() = runTest {
        val queue = queue()
        queue.enqueue(first)
        val running = awaitEntry(queue, first) { it.state is DownloadQueue.EntryState.Downloading }
        downloader.progressOf[running.downloadId!!] = SUCCEEDED
        awaitEntry(queue, first) { it.state == DownloadQueue.EntryState.Completed }

        connectivity.online = false
        queue.enqueue(first, maxBitrate = 4_000_000)

        val fresh = awaitEntry(queue, first) { it.state is DownloadQueue.EntryState.Pending }
        assertEquals(4_000_000, fresh.maxBitrate)
        assertEquals(0, fresh.progress)
        assertNull(fresh.downloadId)
        assertNull(fresh.startedAt)
        assertEquals(1, queue.entries.value.size)
        assertEquals(Saved(first.id, 4_000_000, false), downloader.saved.last())
    }

    // Row 3: the user asking for a download Smart Downloads queued makes it theirs.

    @Test
    fun `row 3, a user enqueue of a queued smart download makes it the user's, rows too`() =
        runTest {
            connectivity.online = false
            val queue = queue()
            queue.enqueue(first, maxBitrate = 1_000_000, smartQueued = true)
            awaitEntry(queue, first) { it.waitingForNetwork }

            queue.enqueue(first, maxBitrate = 5_000_000)

            val entry = queue.entries.value.single()
            assertFalse(entry.smartQueued)
            // Only the mark changes: the quality stays and no row is saved again.
            assertEquals(1_000_000, entry.maxBitrate)
            assertEquals(1, downloader.saved.size)
            assertEquals(
                listOf("clearPendingDownloadSmartQueued", "clearSourceSmartQueued"),
                database.cleared(first.id),
            )
        }

    @Test
    fun `row 3, a user enqueue of a running smart download makes it the user's`() = runTest {
        val queue = queue()
        queue.enqueue(first, smartQueued = true)
        awaitEntry(queue, first) { it.state is DownloadQueue.EntryState.Downloading }

        queue.enqueueAll(listOf(first))

        val entry = queue.entries.value.single()
        assertEquals(DownloadQueue.EntryState.Downloading, entry.state)
        assertFalse(entry.smartQueued)
        assertEquals(
            listOf("clearPendingDownloadSmartQueued", "clearSourceSmartQueued"),
            database.cleared(first.id),
        )
        assertEquals(1, downloader.starts.get())
    }

    // Row 4: any other enqueue of a live download changes nothing.

    @Test
    fun `row 4, another enqueue of a live download changes nothing`() = runTest {
        connectivity.online = false
        val queue = queue()
        queue.enqueue(first, maxBitrate = 1_000_000)
        val before = awaitEntry(queue, first) { it.waitingForNetwork }

        queue.enqueue(first, maxBitrate = 2_000_000)
        queue.enqueue(first, maxBitrate = 3_000_000, smartQueued = true)
        queue.enqueueAll(listOf(first), maxBitrate = 4_000_000)

        assertEquals(listOf(before), queue.entries.value)
        assertEquals(1, downloader.saved.size)
        assertEquals(emptyList(), database.cleared(first.id))
    }

    // Row 7: a start that lands after the download was removed cancels its engine task.

    @Test
    fun `row 7, a start that succeeds after a remove cancels its download and adds nothing`() =
        runTest {
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            downloader.startResult = {
                entered.complete(Unit)
                release.await()
                START_ID to null
            }
            val queue = queue()
            queue.enqueue(first)
            withTimeout(TIMEOUT_MS) { entered.await() }
            queue.remove(first.id)
            awaitAbsent(queue, first)
            release.complete(Unit)

            awaitCondition("the orphaned start was never cancelled") {
                downloader.cancelled.isNotEmpty()
            }
            assertEquals(listOf(first.id to START_ID), downloader.cancelled.toList())
            letQueueRun(SETTLE_MS)
            assertEquals(emptyList(), queue.entries.value)
        }

    // Rows 12 and 13: the engine pauses and goes on; a paused download keeps its slot.

    @Test
    fun `rows 12 and 13, a paused download keeps its slot and runs again when the engine does`() =
        runTest {
            val queue = queue(maxConcurrent = 1)
            queue.enqueueAll(listOf(first, second))
            val running =
                awaitEntry(queue, first) { it.state is DownloadQueue.EntryState.Downloading }
            val id = running.downloadId!!

            downloader.progressOf[id] = Downloader.Progress(DownloadStatus.PAUSED, 10, 100L, 1_000L)
            awaitEntry(queue, first) { it.state == DownloadQueue.EntryState.Paused }
            letQueueRun(SETTLE_MS)
            assertEquals(DownloadQueue.EntryState.Pending, entry(queue, second).state)
            assertEquals(1, downloader.starts.get())

            // The engine's pending counts as running too.
            downloader.progressOf[id] =
                Downloader.Progress(DownloadStatus.PENDING, 10, 100L, 1_000L)
            awaitEntry(queue, first) { it.state == DownloadQueue.EntryState.Downloading }

            downloader.progressOf[id] = Downloader.Progress(DownloadStatus.PAUSED, 10, 100L, 1_000L)
            awaitEntry(queue, first) { it.state == DownloadQueue.EntryState.Paused }
            downloader.progressOf[id] =
                Downloader.Progress(DownloadStatus.RUNNING, 20, 200L, 1_000L)
            awaitEntry(queue, first) { it.state == DownloadQueue.EntryState.Downloading }
            assertEquals(DownloadQueue.EntryState.Pending, entry(queue, second).state)
        }

    // Row 14: progress, bytes and the estimated size of a transcode.

    @Test
    fun `row 14, progress and bytes are published as the engine reports them`() = runTest {
        val queue = queue()
        queue.enqueue(first)
        val id = awaitEntry(queue, first) { it.downloadId != null }.downloadId!!

        downloader.progressOf[id] = Downloader.Progress(DownloadStatus.RUNNING, 40, 400L, 1_000L)

        val entry = awaitEntry(queue, first) { it.progress == 40 }
        assertEquals(400L, entry.bytesDownloaded)
        assertEquals(1_000L, entry.totalBytes)
        assertFalse(entry.totalBytesEstimated)
    }

    @Test
    fun `row 14, a transcode of unknown length is estimated from its quality cap`() = runTest {
        // Ten minutes at 8 Mbit/s: 600 MB.
        val capped = episode(3, runtimeTicks = 600L * 10_000_000L)
        val queue = queue()
        queue.enqueue(capped, maxBitrate = 8_000_000)
        val running = awaitEntry(queue, capped) { it.downloadId != null }
        assertTrue(running.isTranscode)

        downloader.progressOf[running.downloadId!!] =
            Downloader.Progress(DownloadStatus.RUNNING, -1, 150_000_000L, -1L)

        val entry = awaitEntry(queue, capped) { it.totalBytesEstimated }
        val estimate = estimateCappedDownloadSize(capped.runtimeTicks, 8_000_000)
        assertEquals(600_000_000L, estimate)
        assertEquals(estimate, entry.totalBytes)
        assertEquals(25, entry.progress)
    }

    // Rows 15 and 33: a download the engine does not know, as after restore(item, downloadId).

    @Test
    fun `rows 15 and 33, a restored download without an engine task waits for its first retry`() =
        runTest {
            downloader.knownIds.clear()
            val queue = queue()
            val before = wallClock()
            queue.restore(first, RESTORED_ID)

            val waiting =
                awaitEntry(queue, first) {
                    it.state == DownloadQueue.EntryState.Pending && it.retryCount == 1
                }
            assertNull(waiting.downloadId)
            assertTrue(waiting.retryAt!! >= before + 30_000L && waiting.retryAt <= before + 40_000L)
            assertEquals(Saved(first.id, null, false), downloader.saved.single())
            assertEquals(0, downloader.starts.get())
            assertEquals(0, notifications().size)
        }

    @Test
    fun `row 33, restore replaces a failed entry and leaves a live one alone`() = runTest {
        downloader.startResult = { -1L to UiText.StringResource(TestDownloadTexts.START_ERROR) }
        val queue = queue()
        queue.enqueue(first)
        awaitEntry(queue, first) { it.state is DownloadQueue.EntryState.Failed }

        downloader.knownIds.add(RESTORED_ID)
        queue.restore(first, RESTORED_ID)
        val restored = entry(queue, first)
        assertEquals(DownloadQueue.EntryState.Downloading, restored.state)
        assertEquals(RESTORED_ID, restored.downloadId)

        queue.restore(first, RESTORED_ID + 1)
        assertEquals(RESTORED_ID, entry(queue, first).downloadId)
    }

    // Row 18: a failed finalize ends with the failure notice.

    @Test
    fun `row 18, a failed finalize posts the failure notice`() = runTest {
        downloader.finalize = { false }
        val queue = queue()
        queue.enqueue(first)
        val running = awaitEntry(queue, first) { it.state is DownloadQueue.EntryState.Downloading }
        downloader.progressOf[running.downloadId!!] = SUCCEEDED

        val failed = awaitEntry(queue, first) { it.state is DownloadQueue.EntryState.Failed }
        assertFalse(failed.retryWhenServerReturns)
        assertEquals(listOf("Show · S01E01"), awaitNotifications(1))
    }

    // Row 21: retries used up. Flagged only without a status; the notice either way.

    @Test
    fun `row 21, an engine failure without a status after the last retry fails flagged, with the notice`() =
        runTest {
            val queue = queue()
            lastAttempt(queue, Downloader.Progress(DownloadStatus.FAILED, -1, 0L, -1L))
            val saved = downloader.saved.toList()

            val failed = awaitEntry(queue, first) { it.state is DownloadQueue.EntryState.Failed }
            assertNull((failed.state as DownloadQueue.EntryState.Failed).error)
            assertTrue(failed.retryWhenServerReturns)
            assertEquals(3, failed.retryCount)
            assertEquals(listOf("Show · S01E01"), awaitNotifications(1))
            // A failure that stays failed keeps no pending row of its own making.
            assertEquals(saved, downloader.saved.toList())
        }

    @Test
    fun `row 21, a server error after the last retry fails with its status, not flagged`() =
        runTest {
            val queue = queue()
            lastAttempt(
                queue,
                Downloader.Progress(DownloadStatus.FAILED, -1, 0L, -1L, httpStatus = 503),
            )

            val failed = awaitEntry(queue, first) { it.state is DownloadQueue.EntryState.Failed }
            val error = (failed.state as DownloadQueue.EntryState.Failed).error
            assertEquals(listOf<Any>(503), (error as UiText.StringResource).args.toList())
            assertFalse(failed.retryWhenServerReturns)
            assertEquals(listOf("Show · S01E01"), awaitNotifications(1))
        }

    @Test
    fun `row 21, afterFailure flags a used-up failure only when it has no status`() {
        val refused =
            usedUp(first)
                .copy(state = DownloadQueue.EntryState.Failed(UiText.StringResource(1, 503)))
        assertFalse(
            DownloadQueue.afterFailure(refused, permanent = false, now = 0L).retryWhenServerReturns
        )
        val unanswered = usedUp(first).copy(state = DownloadQueue.EntryState.Failed(null))
        assertTrue(
            DownloadQueue.afterFailure(unanswered, permanent = false, now = 0L)
                .retryWhenServerReturns
        )
    }

    // Row 22: the server confirmed while the poll that fails the download was deciding.

    @Test
    fun `row 22, a confirmation during the failing poll queues the flagged failure again`() =
        runTest {
            val queue = queue()
            lastAttempt(queue, Downloader.Progress(DownloadStatus.FAILED, -1, 0L, -1L))
            val starts = downloader.starts.get()
            downloader.startResult = { START_ID to null }
            val confirmedOnce = AtomicInteger()
            downloader.onPoll = {
                // After the poll took its time and before it publishes the failure.
                if (confirmedOnce.getAndIncrement() == 0) {
                    availability.confirm()
                    delay(SETTLE_MS)
                }
            }

            // Queued again as by Retry, so it starts at once with its counters at 0.
            val again =
                awaitEntry(queue, first) {
                    it.state == DownloadQueue.EntryState.Downloading && it.downloadId == START_ID
                }
            assertEquals(0, again.retryCount)
            assertFalse(again.retryWhenServerReturns)
            assertEquals(starts + 1, downloader.starts.get())
            // It was failed for good first, so the notice went out.
            assertEquals(listOf("Show · S01E01"), awaitNotifications(1))
        }

    // PR 4: what took minutes of real time, in virtual time.

    @Test
    fun `row 19, each auto-retry waits for its backoff of 30 s, 2 min and 10 min`() = runTest {
        val startedAt = CopyOnWriteArrayList<Long>()
        downloader.startResult = {
            startedAt.add(wallClock())
            SEEDED_ID to null
        }
        downloader.progressOf[SEEDED_ID] = Downloader.Progress(DownloadStatus.FAILED, -1, 0L, -1L)
        val queue = queue()
        queue.enqueue(first)

        runQueueUntil({ "Never failed: ${queue.entries.value}" }, 20 * 60_000L, 100L) {
            entry(queue, first).state is DownloadQueue.EntryState.Failed
        }
        assertEquals(4, startedAt.size)
        // Each attempt fails at the poll after its start (1 s), then waits for its backoff; the
        // pump looks again every second.
        val waits = startedAt.zipWithNext { earlier, later -> later - earlier }
        for ((wait, backoff) in waits.zip(listOf(30_000L, 120_000L, 600_000L))) {
            assertTrue(wait in backoff..backoff + 2_000L, "Waited $wait ms for $backoff: $waits")
        }
    }

    @Test
    fun `row 22, a confirmation from before the failing poll leaves the failure failed`() =
        runTest {
            val queue = queue()
            lastAttempt(queue, Downloader.Progress(DownloadStatus.FAILED, -1, 0L, -1L))
            val starts = downloader.starts.get()
            // The server answers while the last attempt runs, before the poll that fails it.
            availability.confirm()
            letQueueRun(1)

            val failed = awaitEntry(queue, first) { it.state is DownloadQueue.EntryState.Failed }
            assertTrue(failed.retryWhenServerReturns)
            letQueueRun(SETTLE_MS)
            assertTrue(entry(queue, first).state is DownloadQueue.EntryState.Failed)
            assertEquals(starts, downloader.starts.get())
        }

    @Test
    fun `row 24, a download whose retries ran out unanswered goes on when the server returns`() =
        runTest {
            val queue = queue()
            lastAttempt(queue, Downloader.Progress(DownloadStatus.FAILED, -1, 0L, -1L))
            awaitEntry(queue, first) { it.state is DownloadQueue.EntryState.Failed }
            val starts = downloader.starts.get()
            downloader.startResult = { START_ID to null }

            availability.confirm()

            val again =
                awaitEntry(queue, first) {
                    it.state == DownloadQueue.EntryState.Downloading && it.downloadId == START_ID
                }
            assertEquals(0, again.retryCount)
            assertEquals(starts + 1, downloader.starts.get())
        }

    // Row 27: a remove while the download finalizes.

    @Test
    fun `row 27, a remove during the finalize cancels the download and drops the late result`() =
        runTest {
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            downloader.finalize = {
                entered.complete(Unit)
                release.await()
                true
            }
            val queue = queue()
            val published = CopyOnWriteArrayList<List<DownloadQueue.Entry>>()
            queue.enqueue(first)
            val running =
                awaitEntry(queue, first) { it.state is DownloadQueue.EntryState.Downloading }
            downloader.progressOf[running.downloadId!!] = SUCCEEDED

            withTimeout(TIMEOUT_MS) { entered.await() }
            queue.remove(first.id)
            awaitAbsent(queue, first)
            queue.entries.onEach { published.add(it) }.launchIn(observer)
            awaitCondition("the finalizing download was never cancelled") {
                downloader.cancelled.isNotEmpty()
            }
            release.complete(Unit)
            awaitIdle(queue)

            assertEquals(listOf(first.id to START_ID), downloader.cancelled.toList())
            assertTrue(published.all { entries -> entries.isEmpty() }, "Came back: $published")
            assertEquals(0, notifications().size)
        }

    // Row 28: a finished download leaves the list; its files stay.

    @Test
    fun `row 28, a remove of a finished download only drops it from the list`() = runTest {
        val queue = queue()
        queue.enqueue(first)
        val running = awaitEntry(queue, first) { it.state is DownloadQueue.EntryState.Downloading }
        downloader.progressOf[running.downloadId!!] = SUCCEEDED
        awaitEntry(queue, first) { it.state == DownloadQueue.EntryState.Completed }

        queue.remove(first.id)

        awaitAbsent(queue, first)
        letQueueRun(SETTLE_MS)
        assertEquals(emptyList(), downloader.cancelled.toList())
    }

    @Test
    fun `row 28, clearCompleted drops only the finished downloads`() = runTest {
        val queue = queue(maxConcurrent = 1)
        queue.enqueue(first)
        val running = awaitEntry(queue, first) { it.state is DownloadQueue.EntryState.Downloading }
        downloader.progressOf[running.downloadId!!] = SUCCEEDED
        awaitEntry(queue, first) { it.state == DownloadQueue.EntryState.Completed }
        connectivity.online = false
        queue.enqueue(second)
        awaitEntry(queue, second) { it.waitingForNetwork }

        queue.clearCompleted()

        awaitAbsent(queue, first)
        assertEquals(listOf(second.id), queue.entries.value.map { it.id })
        assertEquals(emptyList(), downloader.cancelled.toList())
    }

    // Row 30, with row 29 next to it: what restoreAll puts back, and in what order.

    @Test
    fun `row 30, a pending row comes back queued with the time it was added`() = runTest {
        connectivity.online = false
        val queued = wallClock() - 60_000L
        downloader.pending =
            listOf(Downloader.PendingDownload(second, queued, maxBitrate = 2_000_000, true))
        downloader.active =
            listOf(Downloader.ActiveDownload(first, OLD_ID, maxBitrate = null, smartQueued = false))
        val queue = queue()

        queue.restoreAll()

        await(queue) { entries -> entries.size == 2 && entries.all { it.waitingForNetwork } }
        val restored = entry(queue, second)
        assertEquals(DownloadQueue.EntryState.Pending, restored.state)
        assertEquals(queued, restored.addedAt)
        assertEquals(2_000_000, restored.maxBitrate)
        assertTrue(restored.smartQueued)
        // Today a pending row added before the restart sorts ahead of a restored partial download,
        // whose addedAt is the restart's time less 1 ms: the order is by addedAt alone.
        assertEquals(listOf(second.id, first.id), queue.entries.value.map { it.id })
        // Nothing is saved or removed: the rows are already there.
        assertEquals(emptyList(), downloader.saved.toList())
        assertEquals(emptyList(), downloader.removed.toList())
    }

    private fun usedUp(item: Item) =
        DownloadQueue.Entry(
            id = item.id,
            item = item,
            addedAt = 0L,
            state = DownloadQueue.EntryState.Downloading,
            downloadId = SEEDED_ID,
            startedAt = 0L,
            retryCount = 3,
        )

    /**
     * Brings [first] to its last attempt: every start gets [SEEDED_ID], which the engine fails with
     * [failure], until the three retries are used up (30 s, 2 min and 10 min of backoff, in virtual
     * time). Returns while that attempt runs; the next poll reports [failure] for it.
     */
    private suspend fun TestScope.lastAttempt(queue: DownloadQueue, failure: Downloader.Progress) {
        downloader.startResult = { SEEDED_ID to null }
        downloader.progressOf[SEEDED_ID] = failure
        queue.enqueue(first)
        runQueueUntil(
            { "Never reached the last attempt: ${queue.entries.value}" },
            20 * 60_000L,
            100L,
        ) {
            queue.entries.value.any {
                it.retryCount == 3 && it.state == DownloadQueue.EntryState.Downloading
            }
        }
    }

    private fun notificationManager() =
        RuntimeEnvironment.getApplication().getSystemService(NotificationManager::class.java)

    private fun notifications(): List<String> =
        shadowOf(notificationManager()).allNotifications.map {
            it.extras.getCharSequence(Notification.EXTRA_TEXT).toString()
        }

    private fun TestScope.awaitNotifications(count: Int): List<String> {
        awaitCondition("Expected $count notices: ${notifications()}") {
            notifications().size >= count
        }
        letQueueRun(SETTLE_MS)
        return notifications()
    }

    private fun entry(queue: DownloadQueue, item: Item) =
        queue.entries.value.first { it.id == item.id }

    private fun TestScope.awaitEntry(
        queue: DownloadQueue,
        item: Item,
        matches: (DownloadQueue.Entry) -> Boolean,
    ): DownloadQueue.Entry {
        fun found() = queue.entries.value.firstOrNull { it.id == item.id }?.takeIf(matches)
        runQueueUntil({ "${item.name} never reached the state: ${queue.entries.value}" }) {
            found() != null
        }
        return found()!!
    }

    private fun TestScope.await(
        queue: DownloadQueue,
        matches: (List<DownloadQueue.Entry>) -> Boolean,
    ) {
        awaitCondition("The queue never reached the state: ${queue.entries.value}") {
            matches(queue.entries.value)
        }
    }

    private fun TestScope.awaitAbsent(queue: DownloadQueue, item: Item) {
        awaitCondition("${item.name} was never removed: ${queue.entries.value}") {
            queue.entries.value.none { it.id == item.id }
        }
    }

    private fun TestScope.awaitIdle(queue: DownloadQueue) {
        awaitCondition("The pump never went idle: ${queue.entries.value}") {
            !queue.pumpActive.value
        }
    }

    private fun TestScope.awaitCondition(message: String, condition: () -> Boolean) {
        runQueueUntil({ message }, condition = condition)
    }

    private fun TestScope.queue(maxConcurrent: Int = 2): DownloadQueue =
        queueInVirtualTime(
            downloader = downloader,
            settings = TestDownloadSettings(maxConcurrentDownloads = maxConcurrent),
            downloadSources = RoomDownloadStore(database.dao),
            connectivity = connectivity,
            serverAvailability = availability,
        )

    private data class Saved(val itemId: ItemId, val maxBitrate: Int?, val smartQueued: Boolean)

    /** The DAO behind the download store: no source rows, and a record of the cleared marks. */
    private class FakeDatabase {
        private val calls = CopyOnWriteArrayList<Pair<String, ItemId>>()

        fun cleared(itemId: ItemId) = calls.filter { it.second == itemId }.map { it.first }

        val dao =
            fakeProxy(
                ServerDatabaseDao::class.java.classLoader,
                arrayOf(ServerDatabaseDao::class.java),
            ) { _, method, args ->
                when (val name = method.kotlinName) {
                    "getSources" -> emptyList<Any>()
                    "clearPendingDownloadSmartQueued",
                    "clearSourceSmartQueued" -> calls.add(name to args!![0].asItemId()).let {}
                    else -> throw NotImplementedError("ServerDatabaseDao.$name")
                }
            }
                as ServerDatabaseDao
    }

    private class FakeConnectivity : NetworkConnectivity {
        @Volatile var online = true

        override fun isOnline() = online

        override fun isMetered() = false

        override fun isRoaming() = false
    }

    private class FakeAvailability : ServerAvailability {
        private val confirmed = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        override val serverConfirmed = confirmed

        /** Waits for the queue to listen, as the app's server watcher starts before it does. */
        suspend fun confirm() {
            confirmed.subscriptionCount.first { it > 0 }
            confirmed.emit(Unit)
        }
    }

    /**
     * Every start succeeds with [START_ID] unless [startResult] says otherwise; the engine reports
     * [progressOf] for the ids it knows ([knownIds], every started one) and has no task for others.
     */
    private class FakeDownloader : Downloader {
        @Volatile var startResult: suspend () -> Pair<Long, UiText?> = { START_ID to null }
        @Volatile var finalize: suspend () -> Boolean = { true }
        @Volatile var onPoll: suspend () -> Unit = {}
        @Volatile var active = emptyList<Downloader.ActiveDownload>()
        @Volatile var pending = emptyList<Downloader.PendingDownload>()
        val starts = AtomicInteger()
        val knownIds: MutableSet<Long> = ConcurrentHashMap.newKeySet()
        val progressOf = ConcurrentHashMap<Long, Downloader.Progress>()
        val saved = CopyOnWriteArrayList<Saved>()
        val removed = CopyOnWriteArrayList<ItemId>()
        val cancelled = CopyOnWriteArrayList<Pair<ItemId, Long>>()

        private suspend fun start(): Pair<Long, UiText?> {
            starts.incrementAndGet()
            val result = startResult()
            if (result.first != -1L) knownIds.add(result.first)
            return result
        }

        override suspend fun downloadItem(
            item: Item,
            sourceId: MediaSourceId,
            storageIndex: Int,
            maxBitrate: Int?,
            smartQueued: Boolean,
        ) = start()

        override suspend fun downloadItem(
            item: Item,
            storageIndex: Int,
            maxBitrate: Int?,
            smartQueued: Boolean,
        ) = start()

        override suspend fun cancelDownload(item: Item, downloadId: Long) {
            cancelled.add(item.id to downloadId)
        }

        override suspend fun retryFailedMediaStreams(item: Item) = Unit

        override suspend fun deleteItem(item: Item, source: ItemSource) = Unit

        override suspend fun getProgress(downloadId: Long?) = error("Not used by the queue")

        override suspend fun getProgress(downloadIds: List<Long>): Map<Long, Downloader.Progress> {
            onPoll()
            return downloadIds
                .filter { it in knownIds }
                .associateWith { progressOf[it] ?: Downloader.Progress(RUNNING, 0, 0L, -1L) }
        }

        override suspend fun getActiveDownloads() = active

        override suspend fun savePendingDownload(
            item: Item,
            maxBitrate: Int?,
            smartQueued: Boolean,
        ) {
            saved.add(Saved(item.id, maxBitrate, smartQueued))
        }

        override suspend fun removePendingDownload(itemId: ItemId) {
            removed.add(itemId)
        }

        override suspend fun getPendingDownloads() = pending

        override suspend fun sweepOrphans() = Unit

        override suspend fun finalizeFinishedMediaStreams() = Unit

        override suspend fun finalizeDownload(downloadId: Long): Boolean = finalize()
    }

    private companion object {
        const val TIMEOUT_MS = QUEUE_TIMEOUT_MS

        /** Long enough for a few rounds of the queue's work, short of a second poll (1 s). */
        const val SETTLE_MS = 300L
        const val START_ID = 11L
        const val RESTORED_ID = 21L
        const val SEEDED_ID = 31L
        const val OLD_ID = 41L
        const val RUNNING = DownloadStatus.RUNNING
        val SUCCEEDED = Downloader.Progress(DownloadStatus.SUCCESSFUL, 100, 10L, 10L)

        fun episode(number: Int, runtimeTicks: Long = 0L) =
            Episode(
                id = UUID.randomUUID().toString().toItemId(),
                name = "Episode $number",
                originalTitle = null,
                overview = "",
                indexNumber = number,
                indexNumberEnd = null,
                parentIndexNumber = 1,
                sources = emptyList(),
                played = false,
                favorite = false,
                canPlay = true,
                canDownload = true,
                runtimeTicks = runtimeTicks,
                playbackPositionTicks = 0L,
                premiereDate = null,
                seriesId = UUID.randomUUID().toString().toItemId(),
                seriesName = "Show",
                seasonId = UUID.randomUUID().toString().toItemId(),
                seasonName = "Season 1",
                communityRating = null,
                people = emptyList(),
                missing = false,
                images = ItemImages(),
                chapters = emptyList(),
                trickplayInfo = null,
            )
    }
}
