package dev.jdtech.jellyfin.core.presentation.downloader

import android.app.Application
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
import dev.jdtech.jellyfin.testing.asItemId
import dev.jdtech.jellyfin.testing.fakeProxy
import dev.jdtech.jellyfin.testing.kotlinName
import dev.jdtech.jellyfin.utils.Downloader
import dev.jdtech.jellyfin.utils.NetworkConnectivity
import dev.jdtech.jellyfin.utils.download.DownloadStatus
import dev.jdtech.jellyfin.utils.download.TestDownloadSettings
import dev.jdtech.jellyfin.utils.download.TestDownloadTexts
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * #970, ADR 0003, step 3: where the queue first decided differently through the machine than it did
 * before (review of #1102), mostly with two entries for one item, as a restore can leave. Each
 * holds the code before step 3.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class DownloadQueueMachineReviewTest {
    private val first = episode(1)
    private val second = episode(2)
    private val downloader = FakeDownloader()
    private val connectivity = FakeConnectivity()
    private val database = FakeDatabase()
    private val queues = mutableListOf<DownloadQueue>()

    @After
    fun tearDown() {
        // The queue has no shutdown yet (step 4 injects its scope): stop its pump by reflection.
        for (queue in queues) {
            val field = DownloadQueue::class.java.getDeclaredField("scope")
            field.isAccessible = true
            (field.get(queue) as CoroutineScope).cancel()
        }
    }

    @Test
    fun `a user enqueue claims every restored entry of an item, the smart one first`() {
        restoreTwice(firstSmart = true)
    }

    @Test
    fun `a user enqueue claims every restored entry of an item, the smart one last`() {
        restoreTwice(firstSmart = false)
    }

    /**
     * A restore can bring back two partial rows of one item. A user's enqueue makes each live entry
     * theirs, keeps what each one holds, and clears the stored mark once.
     */
    private fun restoreTwice(firstSmart: Boolean) {
        connectivity.online = false
        downloader.active =
            listOf(
                Downloader.ActiveDownload(first, 1L, maxBitrate = 1_000_000, firstSmart),
                Downloader.ActiveDownload(first, 2L, maxBitrate = 2_000_000, !firstSmart),
            )
        val queue = queue()
        runBlocking { queue.restoreAll() }
        assertEquals(2, queue.entries.value.size)

        runBlocking { queue.enqueueAll(listOf(first)) }

        val entries = queue.entries.value
        assertEquals(listOf(false, false), entries.map { it.smartQueued })
        assertEquals(setOf(1_000_000, 2_000_000), entries.map { it.maxBitrate }.toSet())
        assertEquals(
            listOf("clearPendingDownloadSmartQueued", "clearSourceSmartQueued"),
            database.cleared(first.id),
        )
    }

    @Test
    fun `an auto-retry waits its backoff from after the finalize of the same poll`() {
        downloader.finalize = {
            delay(FINALIZE_MS)
            downloader.finalizedAt = System.currentTimeMillis()
            true
        }
        val queue = queue()
        runBlocking { queue.enqueueAll(listOf(first, second)) }
        await(queue) { entries ->
            entries.size == 2 && entries.all { it.state is DownloadQueue.EntryState.Downloading }
        }

        // One poll sees the first fail with a 503 and the second finish.
        downloader.progress =
            mapOf(
                downloader.idOf.getValue(first.id) to
                    Downloader.Progress(DownloadStatus.FAILED, -1, 0L, -1L, httpStatus = 503),
                downloader.idOf.getValue(second.id) to
                    Downloader.Progress(DownloadStatus.SUCCESSFUL, 100, 10L, 10L),
            )
        await(queue) { entries -> entries.any { it.id == first.id && it.retryAt != null } }

        val retryAt = queue.entries.value.first { it.id == first.id }.retryAt!!
        assertTrue(
            retryAt >= downloader.finalizedAt + 30_000L,
            "The retry at $retryAt counts from before the finalize ended at " +
                "${downloader.finalizedAt}",
        )
    }

    @Test
    fun `a user enqueue clears the mark on an ended entry of an item it claims`() {
        connectivity.online = false
        val queue = queue()
        val failedSmart = entry(DownloadQueue.EntryState.Failed(null), smart = true)
        val queued = entry(DownloadQueue.EntryState.Pending, smart = false)
        seed(queue, failedSmart, queued)

        runBlocking { queue.enqueueAll(listOf(first)) }

        assertEquals(2, queue.entries.value.size)
        assertEquals(listOf(false, false), queue.entries.value.map { it.smartQueued })
        assertEquals(
            listOf("clearPendingDownloadSmartQueued", "clearSourceSmartQueued"),
            database.cleared(first.id),
        )
    }

    @Test
    fun `a user enqueue of an item takes over its live entry, not an ended one before it`() {
        connectivity.online = false
        val queue = queue()
        val failed = entry(DownloadQueue.EntryState.Failed(null), smart = false)
        val queued = entry(DownloadQueue.EntryState.Pending, smart = true)
        seed(queue, failed, queued)

        runBlocking { queue.enqueue(first) }

        // Not the whole entry: the pump may mark the queued one as waiting for the network
        // meanwhile, which this test is not about.
        val entries = queue.entries.value
        assertEquals(failed, entries[0])
        assertEquals(listOf(failed.state, queued.state), entries.map { it.state })
        assertEquals(listOf(failed.addedAt, queued.addedAt), entries.map { it.addedAt })
        assertEquals(listOf(false, false), entries.map { it.smartQueued })
        assertEquals(
            listOf("clearPendingDownloadSmartQueued", "clearSourceSmartQueued"),
            database.cleared(first.id),
        )
    }

    @Test
    fun `two restored entries of one item both start, each with its own download`() {
        downloader.active =
            listOf(
                Downloader.ActiveDownload(first, 1L, maxBitrate = null, smartQueued = false),
                Downloader.ActiveDownload(first, 2L, maxBitrate = null, smartQueued = false),
            )
        val queue = queue()
        runBlocking { queue.restoreAll() }

        // The entries as they were when both had started: a later poll still applies its
        // updates by item ID (#1106), which this test is not about.
        val started =
            await(queue) { entries ->
                entries.size == 2 &&
                    entries.all { it.state is DownloadQueue.EntryState.Downloading }
            }
        assertEquals(downloader.starts.toSet(), started.mapNotNull { it.downloadId }.toSet())
        assertEquals(2, downloader.starts.size)
        assertEquals(emptyList(), downloader.cancelled.toList())
    }

    private fun entry(state: DownloadQueue.EntryState, smart: Boolean) =
        DownloadQueue.Entry(
            id = first.id,
            item = first,
            addedAt = 0L,
            state = state,
            smartQueued = smart,
        )

    /** Puts [entries] in the queue's list as they are, in this order, as a restore can leave it. */
    @Suppress("UNCHECKED_CAST")
    private fun seed(queue: DownloadQueue, vararg entries: DownloadQueue.Entry) {
        val field = DownloadQueue::class.java.getDeclaredField("_entries")
        field.isAccessible = true
        (field.get(queue) as MutableStateFlow<List<DownloadQueue.Entry>>).value = entries.toList()
    }

    /** Waits until the entries match, and returns them as they were then. */
    private fun await(
        queue: DownloadQueue,
        matches: (List<DownloadQueue.Entry>) -> Boolean,
    ): List<DownloadQueue.Entry> {
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            val entries = queue.entries.value
            if (matches(entries)) return entries
            Thread.sleep(10)
        }
        fail("The queue never reached the state: ${queue.entries.value}")
    }

    private fun queue(): DownloadQueue =
        DownloadQueue(
                downloader = downloader,
                settings = TestDownloadSettings(maxConcurrentDownloads = 2),
                downloadSources = RoomDownloadStore(database.dao),
                context = RuntimeEnvironment.getApplication(),
                texts = TestDownloadTexts,
                connectivity = connectivity,
            )
            .also(queues::add)

    /** The DAO behind the download store: a record of the cleared Smart Downloads marks. */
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

    /**
     * Every start gets an id of its own, also a second start of one item ([idOf] keeps the last).
     * [progress] is swapped as a whole, so one poll sees every change at once; an id it does not
     * name is running.
     */
    private class FakeDownloader : Downloader {
        @Volatile var progress = emptyMap<Long, Downloader.Progress>()
        @Volatile var finalize: suspend () -> Boolean = { true }
        @Volatile var finalizedAt = 0L
        @Volatile var active = emptyList<Downloader.ActiveDownload>()
        val idOf = ConcurrentHashMap<ItemId, Long>()
        val starts = CopyOnWriteArrayList<Long>()
        val cancelled = CopyOnWriteArrayList<Long>()
        private val nextId = AtomicLong(100L)

        private fun start(item: Item): Pair<Long, UiText?> {
            val id = nextId.incrementAndGet()
            idOf[item.id] = id
            starts.add(id)
            return id to null
        }

        override suspend fun downloadItem(
            item: Item,
            sourceId: MediaSourceId,
            storageIndex: Int,
            maxBitrate: Int?,
            smartQueued: Boolean,
        ) = start(item)

        override suspend fun downloadItem(
            item: Item,
            storageIndex: Int,
            maxBitrate: Int?,
            smartQueued: Boolean,
        ) = start(item)

        override suspend fun cancelDownload(item: Item, downloadId: Long) {
            cancelled.add(downloadId)
        }

        override suspend fun retryFailedMediaStreams(item: Item) = Unit

        override suspend fun deleteItem(item: Item, source: ItemSource) = Unit

        override suspend fun getProgress(downloadId: Long?) = error("Not used by the queue")

        override suspend fun getProgress(downloadIds: List<Long>): Map<Long, Downloader.Progress> {
            val now = progress
            return downloadIds.associateWith {
                now[it] ?: Downloader.Progress(DownloadStatus.RUNNING, 0, 0L, -1L)
            }
        }

        override suspend fun getActiveDownloads() = active

        override suspend fun savePendingDownload(
            item: Item,
            maxBitrate: Int?,
            smartQueued: Boolean,
        ) = Unit

        override suspend fun removePendingDownload(itemId: ItemId) = Unit

        override suspend fun getPendingDownloads() = emptyList<Downloader.PendingDownload>()

        override suspend fun sweepOrphans() = Unit

        override suspend fun finalizeFinishedMediaStreams() = Unit

        override suspend fun finalizeDownload(downloadId: Long): Boolean = finalize()
    }

    private companion object {
        const val TIMEOUT_MS = 8_000L
        const val FINALIZE_MS = 1_500L

        fun episode(number: Int) =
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
                runtimeTicks = 0L,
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
