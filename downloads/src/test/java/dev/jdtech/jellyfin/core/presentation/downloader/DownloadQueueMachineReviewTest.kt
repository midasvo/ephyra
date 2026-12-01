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
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * #970, ADR 0003, step 3: two places where the queue first decided differently through the machine
 * than it did before (review of #1102). Both hold the code before step 3.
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

    private fun await(queue: DownloadQueue, matches: (List<DownloadQueue.Entry>) -> Boolean) {
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            if (matches(queue.entries.value)) return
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
     * Each item starts with an id of its own. [progress] is swapped as a whole, so one poll sees
     * every change at once; an id it does not name is running.
     */
    private class FakeDownloader : Downloader {
        @Volatile var progress = emptyMap<Long, Downloader.Progress>()
        @Volatile var finalize: suspend () -> Boolean = { true }
        @Volatile var finalizedAt = 0L
        @Volatile var active = emptyList<Downloader.ActiveDownload>()
        val idOf = ConcurrentHashMap<ItemId, Long>()

        private fun start(item: Item): Pair<Long, UiText?> =
            idOf.getOrPut(item.id) { 100L + idOf.size } to null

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

        override suspend fun cancelDownload(item: Item, downloadId: Long) = Unit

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
