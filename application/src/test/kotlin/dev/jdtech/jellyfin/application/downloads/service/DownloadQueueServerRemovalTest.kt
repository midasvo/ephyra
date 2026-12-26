package dev.jdtech.jellyfin.application.downloads.service

import dev.jdtech.jellyfin.application.downloads.port.DownloadStart
import dev.jdtech.jellyfin.application.downloads.port.Downloader
import dev.jdtech.jellyfin.application.downloads.port.DownloadsOfServer
import dev.jdtech.jellyfin.application.downloads.port.StoredItemRow
import dev.jdtech.jellyfin.domain.catalog.model.Episode
import dev.jdtech.jellyfin.domain.catalog.model.ItemImages
import dev.jdtech.jellyfin.domain.catalog.model.ItemSource
import dev.jdtech.jellyfin.domain.common.model.ItemId
import dev.jdtech.jellyfin.domain.common.model.toItemId
import dev.jdtech.jellyfin.domain.common.model.toServerId
import dev.jdtech.jellyfin.domain.downloads.model.DownloadStage
import dev.jdtech.jellyfin.testing.FakeDownloader
import dev.jdtech.jellyfin.testing.TestCurrentServerId
import dev.jdtech.jellyfin.testing.TestDownloadSettings
import dev.jdtech.jellyfin.testing.fakeRole
import dev.jdtech.jellyfin.testing.kotlinName
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/**
 * CE (#1359): removing a server takes its downloads out of the queue, whatever their stage, and
 * leaves those of other servers.
 */
class DownloadQueueServerRemovalTest {
    private val serverA = "server-a".toServerId()
    private val serverB = "server-b".toServerId()
    private val currentServer = TestCurrentServerId(serverA)
    private val downloader = FakeDownloader()

    private fun TestScope.queue() =
        queueInVirtualTime(
            downloader = downloader,
            settings = TestDownloadSettings(maxConcurrentDownloads = 1),
            downloadSources = queueSources(),
            currentServerId = currentServer,
        )

    /** The removal, with [stored] as the items Room holds for [serverA]. */
    private fun TestScope.serverDownloads(queue: DownloadQueue, stored: Set<ItemId> = emptySet()) =
        ServerDownloadsService(
            queue,
            downloader,
            fakeRole { _, method, args ->
                check(method.kotlinName == "itemsOfServer") { method.kotlinName }
                if (args[0].toString() == serverA.value) stored.map { StoredItemRow(it) }
                else emptyList<StoredItemRow>()
            },
            fakeRole { _, _, _ -> emptyMap<ItemId, List<ItemSource>>() },
            io = StandardTestDispatcher(testScheduler),
        )

    @Test
    fun `a running and a waiting download of the server go, another server's stays`() = runTest {
        val running = episode()
        val waiting = episode()
        val other = episode()
        val queue = queue()
        queue.enqueue(running)
        queue.enqueue(waiting)
        currentServer.id = serverB
        queue.enqueue(other)
        runQueueUntil({ "never ran: ${queue.entries.value}" }) {
            queue.entries.value.any { it.id == running.id && it.stage is DownloadStage.Running }
        }

        val downloads = serverDownloads(queue)
        assertEquals(DownloadsOfServer(2, 0L), downloads.of(serverA))
        downloads.deleteAll(serverA)

        assertEquals(listOf(other.id), queue.entries.value.map { it.id })
        assertEquals(emptyList(), downloader.starts.map { it.item.id } - running.id - other.id)
        assertEquals(listOf(running.id to FakeDownloader.FIRST_DOWNLOAD_ID), downloader.cancelled)
        assertTrue(!downloader.persistedPending.containsKey(waiting.id))
        assertTrue(downloader.persistedPending.containsKey(other.id))
    }

    @Test
    fun `a restored partial download is told by the server its rows name`() = runTest {
        val ofA = episode()
        val ofB = episode()
        downloader.active =
            listOf(ofA, ofB).mapIndexed { index, item ->
                Downloader.ActiveDownload(item, 10L + index, maxBitrate = null, smartQueued = false)
            }
        currentServer.id = serverB
        val queue = queue()
        queue.restoreAll()

        serverDownloads(queue, stored = setOf(ofA.id)).deleteAll(serverA)

        assertEquals(listOf(ofB.id), queue.entries.value.map { it.id })
        assertEquals(listOf(ofA.id), downloader.deletedStored)
    }

    @Test
    fun `a download that was being started is cancelled when its start returns`() = runTest {
        val item = episode()
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        downloader.onStart = {
            entered.complete(Unit)
            release.await()
            DownloadStart.Started(7L)
        }
        val queue = queue()
        queue.enqueue(item)
        entered.await()

        serverDownloads(queue).deleteAll(serverA)
        assertEquals(emptyList(), queue.entries.value)
        release.complete(Unit)

        runQueueUntil({ "never cancelled" }) { downloader.cancelled.isNotEmpty() }
        assertEquals(listOf(item.id to 7L), downloader.cancelled)
        assertEquals(emptyList(), queue.entries.value)
    }

    @Test
    fun `an item asked for again on another server is that server's`() = runTest {
        val alone = episode()
        val inSeries = episode()
        val queue = queue()
        queue.enqueueAll(listOf(alone, inSeries))

        currentServer.id = serverB
        queue.enqueue(alone)
        queue.enqueueAll(listOf(inSeries))
        serverDownloads(queue).deleteAll(serverA)

        assertEquals(setOf(alone.id, inSeries.id), queue.entries.value.map { it.id }.toSet())
        serverDownloads(queue).deleteAll(serverB)
        assertEquals(emptyList(), queue.entries.value)
    }

    @Test
    fun `a transfer that runs stays with the server it came from`() = runTest {
        val item = episode()
        val queue = queue()
        queue.enqueue(item)
        runQueueUntil({ "never ran: ${queue.entries.value}" }) {
            queue.entries.value.single().stage is DownloadStage.Running
        }

        currentServer.id = serverB
        queue.enqueue(item)
        queue.enqueueAll(listOf(item))
        serverDownloads(queue).deleteAll(serverB)

        assertEquals(serverA, queue.entries.value.single().serverId)
        assertEquals(emptyList(), downloader.cancelled.toList())
    }

    @Test
    fun `an item another server took over after it was listed stays in the queue`() = runTest {
        val item = episode()
        val queue = queue()
        queue.enqueue(item)
        val listed = queue.entries.value.single()
        currentServer.id = serverB
        queue.enqueue(item)

        queue.removeAndWait(item.id, listed)

        assertEquals(serverB, queue.entries.value.single().serverId)
        assertTrue(downloader.persistedPending.containsKey(item.id))
    }

    @Test
    fun `without a server in use nothing is queued`() = runTest {
        currentServer.id = null
        val queue = queue()

        queue.enqueue(episode())
        queue.enqueueAll(listOf(episode()))

        assertEquals(emptyList(), queue.entries.value)
        assertTrue(downloader.persistedPending.isEmpty())
    }

    private fun episode() =
        Episode(
            id = UUID.randomUUID().toString().toItemId(),
            name = "Episode",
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
}
