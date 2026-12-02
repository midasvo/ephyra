package dev.jdtech.jellyfin.core.presentation.downloader

import android.app.Application
import dev.jdtech.jellyfin.application.downloads.port.DownloadStart
import dev.jdtech.jellyfin.database.RoomDownloadStore
import dev.jdtech.jellyfin.database.ServerDatabaseDao
import dev.jdtech.jellyfin.models.Episode
import dev.jdtech.jellyfin.models.ItemImages
import dev.jdtech.jellyfin.models.UiText
import dev.jdtech.jellyfin.models.toItemId
import dev.jdtech.jellyfin.testing.FakeDownloader
import dev.jdtech.jellyfin.testing.fakeProxy
import dev.jdtech.jellyfin.testing.kotlinName
import dev.jdtech.jellyfin.utils.NetworkConnectivity
import dev.jdtech.jellyfin.utils.download.TestDownloadSettings
import dev.jdtech.jellyfin.utils.download.TestDownloadTexts
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * CE (#530): a download queued or started without a network waits for it ("Waiting for network")
 * and starts by itself when it returns, instead of failing with "Unknown error".
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class DownloadQueueNetworkTest {
    private val item = episode()
    private val connectivity = FakeConnectivity()
    private val downloader = FakeDownloader()

    @Test
    fun `a download queued offline waits for the network and starts when it returns`() = runTest {
        connectivity.online = false
        val queue = queue()
        queue.enqueue(item)

        awaitEntry(queue) { it.waitingForNetwork }
        letQueueRun(500)
        val waiting = entry(queue)
        assertTrue(waiting.state is DownloadQueue.EntryState.Pending)
        assertEquals(0, downloader.starts.size)

        downloader.startResult = DownloadStart.Started(DOWNLOAD_ID)
        connectivity.online = true

        awaitEntry(queue) { it.state is DownloadQueue.EntryState.Downloading }
        assertFalse(entry(queue).waitingForNetwork)
        assertEquals(1, downloader.starts.size)
    }

    @Test
    fun `a start that fails because the network went away waits instead of failing`() = runTest {
        downloader.onStart = {
            connectivity.online = false
            START_FAILED
        }
        val queue = queue()
        queue.enqueue(item)

        awaitEntry(queue) { it.waitingForNetwork }
        val waiting = entry(queue)
        assertTrue(waiting.state is DownloadQueue.EntryState.Pending)
        assertEquals(0, waiting.retryCount)

        downloader.onStart = null
        downloader.startResult = DownloadStart.Started(DOWNLOAD_ID)
        connectivity.online = true

        awaitEntry(queue) { it.state is DownloadQueue.EntryState.Downloading }
        assertEquals(2, downloader.starts.size)
    }

    @Test
    fun `a start that fails while online still fails with its reason`() = runTest {
        downloader.startResult = START_FAILED
        val queue = queue()
        queue.enqueue(item)

        awaitEntry(queue) { it.state is DownloadQueue.EntryState.Failed }
        // The queue makes the words from the downloader's reason.
        val error = (entry(queue).state as DownloadQueue.EntryState.Failed).error
        assertEquals(TestDownloadTexts.START_ERROR, (error as UiText.StringResource).resId)
        assertFalse(entry(queue).waitingForNetwork)
    }

    private fun entry(queue: DownloadQueue) = queue.entries.value.first { it.id == item.id }

    private fun TestScope.awaitEntry(
        queue: DownloadQueue,
        matches: (DownloadQueue.Entry) -> Boolean,
    ) {
        runQueueUntil({ "Entry never reached the state: ${queue.entries.value}" }, TIMEOUT_MS) {
            queue.entries.value.firstOrNull { it.id == item.id }?.let(matches) == true
        }
    }

    private fun TestScope.queue(): DownloadQueue =
        queueInVirtualTime(
            downloader = downloader,
            settings = TestDownloadSettings(maxConcurrentDownloads = 1),
            downloadSources = RoomDownloadStore(database()),
            connectivity = connectivity,
        )

    private fun database() =
        fakeProxy(
            ServerDatabaseDao::class.java.classLoader,
            arrayOf(ServerDatabaseDao::class.java),
        ) { _, method, _ ->
            throw NotImplementedError("ServerDatabaseDao.${method.kotlinName}")
        }
            as ServerDatabaseDao

    private class FakeConnectivity : NetworkConnectivity {
        @Volatile var online = true

        override fun isOnline() = online

        override fun isMetered() = false

        override fun isRoaming() = false
    }

    private fun episode() =
        Episode(
            id = UUID.randomUUID().toString().toItemId(),
            name = "Episode 1",
            originalTitle = null,
            overview = "",
            indexNumber = 1,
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

    private companion object {
        const val DOWNLOAD_ID = 7L
        const val TIMEOUT_MS = 8_000L
    }
}
