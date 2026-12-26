package dev.jdtech.jellyfin.utils

import android.app.Application
import android.content.Context
import android.os.Environment
import androidx.room3.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import dev.jdtech.jellyfin.application.catalog.port.ItemCatalog
import dev.jdtech.jellyfin.application.device.port.NetworkConnectivity
import dev.jdtech.jellyfin.application.downloads.port.DownloadStart
import dev.jdtech.jellyfin.application.downloads.port.EngineStatus
import dev.jdtech.jellyfin.application.playback.port.PlaybackMedia
import dev.jdtech.jellyfin.application.server.port.CurrentAccount
import dev.jdtech.jellyfin.database.RoomDownloadStore
import dev.jdtech.jellyfin.database.ServerDatabase
import dev.jdtech.jellyfin.domain.catalog.model.ItemSource
import dev.jdtech.jellyfin.domain.catalog.model.ItemSourceType
import dev.jdtech.jellyfin.domain.catalog.model.Movie
import dev.jdtech.jellyfin.domain.common.model.MediaSourceId
import dev.jdtech.jellyfin.domain.common.model.toItemId
import dev.jdtech.jellyfin.domain.common.model.toMediaSourceId
import dev.jdtech.jellyfin.domain.common.model.toServerId
import dev.jdtech.jellyfin.domain.common.model.toUserId
import dev.jdtech.jellyfin.domain.common.rule.Ticks
import dev.jdtech.jellyfin.domain.downloads.model.DownloadFailure
import dev.jdtech.jellyfin.models.MovieEntity
import dev.jdtech.jellyfin.models.toMovie
import dev.jdtech.jellyfin.testing.FakeRoles
import dev.jdtech.jellyfin.testing.TestCurrentServerId
import dev.jdtech.jellyfin.testing.TestDownloadSettings
import dev.jdtech.jellyfin.testing.kotlinName
import dev.jdtech.jellyfin.utils.download.MediaDownloadEngine
import java.io.File
import java.io.IOException
import javax.inject.Provider
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.junit.jupiter.RobolectricExtension
import org.robolectric.shadows.ShadowEnvironment
import org.robolectric.shadows.ShadowStatFs

/**
 * CE (#1412): two versions of one item are two files. No screen offers a second version of a
 * downloaded item, but the queue and the downloader accept one.
 */
@ExtendWith(RobolectricExtension::class)
@Config(sdk = [34], application = Application::class)
class TwoVersionsTest {
    private val movieId = "00000000-0000-0000-0000-000000000040".toItemId()
    private val userId = "00000000-0000-0000-0000-0000000000a1".toUserId()
    private val serverId = "server-a".toServerId()
    private val large = "720p".toMediaSourceId()
    private val small = "360p".toMediaSourceId()

    private val context: Context = RuntimeEnvironment.getApplication()
    private val room =
        Room.inMemoryDatabaseBuilder(context, ServerDatabase::class.java)
            .setDriver(AndroidSQLiteDriver())
            .build()
    private val store = RoomDownloadStore(room.getServerDatabaseDao())
    private val engines = mutableListOf<MediaDownloadEngine>()

    @Volatile private var serverAway = false
    @Volatile private var signedIn = true

    /** The versions the server has of the movie, the default one first. */
    @Volatile private var offered = listOf(large, small)

    @BeforeEach
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
        ShadowEnvironment.setExternalStorageState(Environment.MEDIA_MOUNTED)
        for (external in context.getExternalFilesDirs(null)) {
            ShadowEnvironment.setExternalStorageState(external, Environment.MEDIA_MOUNTED)
            ShadowStatFs.registerStats(external.path, 1024, 1024, 1024)
        }
    }

    @AfterEach
    fun close() {
        for (engine in engines) engine.liveTaskIds().forEach { engine.cancel(it) }
        room.close()
    }

    /** A downloader of a new process: its engine knows no transfer yet. */
    private fun newDownloader(): DownloaderImpl {
        val engine =
            MediaDownloadEngine(
                OkHttpClient.Builder()
                    .addInterceptor { chain ->
                        while (HANGS in chain.request().url.pathSegments) {
                            if (chain.call().isCanceled()) throw IOException("cancelled")
                            Thread.sleep(5)
                        }
                        Response.Builder()
                            .request(chain.request())
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body(chain.request().url.pathSegments[1].toResponseBody())
                            .build()
                    }
                    .build(),
                Online,
            )
        engines.add(engine)
        val repository =
            FakeRoles(ItemCatalog::class, PlaybackMedia::class, CurrentAccount::class) {
                _,
                method,
                _ ->
                when (method.kotlinName) {
                    "getMediaSources" ->
                        if (serverAway) {
                            throw IOException("away")
                        } else {
                            // As the repository answers: the server's, then the rows.
                            offered.map(::version) +
                                runBlocking { store.sources(movieId) }
                                    .map {
                                        version(it.id)
                                            .copy(type = ItemSourceType.LOCAL, path = it.path)
                                    }
                        }
                    "getServerSegments" -> emptyList<Any>()
                    "getUserId" -> if (signedIn) userId else error("no user")
                    else -> throw IllegalStateException(method.kotlinName)
                }
            }
        return DownloaderImpl(
            context,
            store,
            store,
            store,
            store,
            store,
            store,
            store,
            Provider { repository.role() },
            Provider { repository.role() },
            Provider { repository.role() },
            TestDownloadSettings(),
            TestCurrentServerId(serverId),
            Provider { WorkManager.getInstance(context) },
            engine,
        )
    }

    private fun version(id: MediaSourceId) =
        ItemSource(
            id = id,
            name = id.value,
            type = ItemSourceType.REMOTE,
            path = "http://server.invalid/Videos/${id.value}/stream",
            size = 4L,
            mediaStreams = emptyList(),
            // Under a cap between the two versions only the small one fits.
            transcoded = false,
            bitrate = if (id == small) 1_900_000 else 3_900_000,
            runtimeTicks = 10 * Ticks.PER_MINUTE,
        )

    private suspend fun movie(): Movie {
        val dao = room.getServerDatabaseDao()
        dao.insertMovie(
            MovieEntity(
                id = movieId,
                serverId = serverId,
                name = "Movie",
                originalTitle = null,
                overview = "",
                runtimeTicks = 0L,
                premiereDate = null,
                communityRating = null,
                officialRating = null,
                status = "",
                productionYear = null,
                endDate = null,
                chapters = null,
            ),
        )
        return dao.getMovie(movieId).toMovie(dao, userId)
    }

    /** Downloads the version [id] of the movie to its end. */
    private suspend fun DownloaderImpl.download(movie: Movie, id: MediaSourceId) {
        val start = assertIs<DownloadStart.Started>(downloadItem(movie, sourceId = id))
        awaitEnd(start.downloadId)
        assertTrue(finalizeDownload(start.downloadId))
    }

    private suspend fun DownloaderImpl.awaitEnd(downloadId: Long) =
        withTimeout(TIMEOUT_MS) {
            while (getProgress(downloadId).status != EngineStatus.SUCCEEDED) delay(5)
        }

    private suspend fun row(id: MediaSourceId) = store.sources(movieId).single { it.id == id }

    /** A row at the path builds before #1412 gave every version of the movie. */
    private suspend fun storeAtOldPath(id: MediaSourceId, downloadId: Long, partial: Boolean) {
        val path = oldFile.absolutePath + if (partial) ".download" else ""
        store.insertSource(movieId, version(id), path, downloadId, null, false)
    }

    private val oldFile
        get() =
            File(
                context.getExternalFilesDirs(null).first(),
                "downloads/Movie [${movieId.value}]/Movie.mkv",
            )

    /**
     * A finished 720p and a 360p without bytes that share one path, as an older build left them.
     */
    private suspend fun sharedPath() {
        movie()
        oldFile.parentFile!!.mkdirs()
        oldFile.writeText("720p")
        storeAtOldPath(large, 1L, partial = false)
        storeAtOldPath(small, 2L, partial = true)
    }

    @Test
    fun `two versions of one item are two files`(): Unit = runBlocking {
        val downloader = newDownloader()
        val movie = movie()

        downloader.download(movie, large)
        downloader.download(movie, small)

        assertEquals("720p", File(row(large).path).readText())
        assertEquals("360p", File(row(small).path).readText())
    }

    @Test
    fun `a version without bytes does not take another version's file after a restart`(): Unit =
        runBlocking {
            sharedPath()

            val restored = newDownloader().getActiveDownloads()

            assertEquals(listOf(2L), restored.map { it.downloadId })
            assertEquals("${oldFile.absolutePath}.download", row(small).path)
        }

    @Test
    fun `the sweep leaves the file of the other version alone`(): Unit = runBlocking {
        sharedPath()

        newDownloader().sweepOrphans()

        // The version without bytes had nothing to keep.
        assertEquals(listOf(large), store.sources(movieId).map { it.id })
        assertEquals("720p", oldFile.readText())
    }

    @Test
    fun `a version that shares an old path is downloaded afresh to a file of its own`(): Unit =
        runBlocking {
            sharedPath()
            val downloader = newDownloader()
            val restored = downloader.getActiveDownloads().single()

            // What the queue does with it; nobody picked the version, and it stays the same one.
            val start = downloader.downloadItem(restored.item, resumeDownloadId = 2L)
            val id = assertIs<DownloadStart.Started>(start).downloadId
            downloader.awaitEnd(id)
            assertTrue(downloader.finalizeDownload(id))

            assertEquals("360p", File(row(small).path).readText())
            assertEquals(oldFile.absolutePath, row(large).path)
            assertEquals("720p", oldFile.readText())
        }

    @Test
    fun `a start that fails on the server keeps the partial, and the finished version`(): Unit =
        runBlocking {
            sharedPath()
            val downloader = newDownloader()
            val item = downloader.getActiveDownloads().single().item
            serverAway = true

            val failed = downloader.downloadItem(item, resumeDownloadId = 2L)

            val reason = assertIs<DownloadStart.Failed>(failed).reason
            assertIs<DownloadFailure.StartError>(reason)
            // It is still there for the next start, also one of a new process.
            assertEquals(listOf(2L), newDownloader().getActiveDownloads().map { it.downloadId })

            serverAway = false
            val start = downloader.downloadItem(item, resumeDownloadId = 2L)
            downloader.awaitEnd(assertIs<DownloadStart.Started>(start).downloadId)
            assertTrue(downloader.finalizeDownload(start.downloadId))

            assertEquals("360p", File(row(small).path).readText())
            assertEquals(oldFile.absolutePath, row(large).path)
            assertEquals("720p", oldFile.readText())
        }

    @Test
    fun `a new request lets the partial go also when it fails on the server`(): Unit = runBlocking {
        val movie = movie()
        oldFile.parentFile!!.mkdirs()
        storeAtOldPath(small, 2L, partial = true)
        val partial = File(row(small).path).apply { writeText("36") }
        serverAway = true

        val start = newDownloader().downloadItem(movie, sourceId = large)

        assertIs<DownloadStart.Failed>(start)
        // It would come back at the next start, in place of what was asked for since.
        assertEquals(emptyList(), store.sources(movieId))
        assertFalse(partial.exists())
    }

    @Test
    fun `a new request without a user keeps the partial it would replace, 1418`(): Unit =
        runBlocking {
            val movie = movie()
            oldFile.parentFile!!.mkdirs()
            storeAtOldPath(small, 2L, partial = true)
            val partial = File(row(small).path).apply { writeText("36") }
            signedIn = false

            val start = newDownloader().downloadItem(movie, sourceId = large)

            assertIs<DownloadFailure.StartError>(assertIs<DownloadStart.Failed>(start).reason)
            assertEquals(listOf(small), store.sources(movieId).map { it.id })
            assertEquals("36", partial.readText())
        }

    @Test
    fun `a recovery that starts afresh without a user keeps its partial, 1418`(): Unit =
        runBlocking {
            sharedPath()
            val partial = File(row(small).path).apply { writeText("36") }
            val downloader = newDownloader()
            val item = downloader.getActiveDownloads().single().item
            signedIn = false

            val start = downloader.downloadItem(item, resumeDownloadId = 2L)

            assertIs<DownloadFailure.StartError>(assertIs<DownloadStart.Failed>(start).reason)
            assertEquals(2L, row(small).downloadId)
            assertEquals("36", partial.readText())
            assertEquals("720p", oldFile.readText())
        }

    @Test
    fun `a partial goes on without a user, 1418`(): Unit = runBlocking {
        val movie = movie()
        oldFile.parentFile!!.mkdirs()
        storeAtOldPath(small, 2L, partial = true)
        signedIn = false

        val start = newDownloader().downloadItem(movie, resumeDownloadId = 2L)

        assertEquals(2L, assertIs<DownloadStart.Started>(start).downloadId)
    }

    @Test
    fun `a start whose row the sweep took does not replace a finished version`(): Unit =
        runBlocking {
            sharedPath()
            val downloader = newDownloader()
            val item = downloader.getActiveDownloads().single().item
            serverAway = true
            assertIs<DownloadStart.Failed>(downloader.downloadItem(item, resumeDownloadId = 2L))
            downloader.sweepOrphans()
            assertEquals(listOf(large), store.sources(movieId).map { it.id })
            val finished = row(large)
            serverAway = false

            // Nobody picked a version, and the default is the finished one.
            val start = downloader.downloadItem(item, resumeDownloadId = 2L)

            assertEquals(DownloadFailure.FileInUse, assertIs<DownloadStart.Failed>(start).reason)
            assertEquals(finished, row(large))
            assertEquals("720p", oldFile.readText())
        }

    @Test
    fun `a version that is gone takes its partial along, not the finished file`(): Unit =
        runBlocking {
            sharedPath()
            val downloader = newDownloader()
            val item = downloader.getActiveDownloads().single().item
            offered = listOf(large)

            val start = downloader.downloadItem(item, resumeDownloadId = 2L)

            assertEquals(DownloadFailure.VersionGone, assertIs<DownloadStart.Failed>(start).reason)
            assertEquals(listOf(large), store.sources(movieId).map { it.id })
            assertEquals("720p", oldFile.readText())
        }

    @Test
    fun `two partials next to a finished version each start afresh in a file of their own`(): Unit =
        runBlocking {
            sharedPath()
            val third = "1080p".toMediaSourceId()
            offered = offered + third
            storeAtOldPath(third, 3L, partial = true)
            val shared = File(row(third).path).apply { writeText("??") }
            val downloader = newDownloader()
            val entries = downloader.getActiveDownloads()
            assertEquals(setOf(2L, 3L), entries.map { it.downloadId }.toSet())
            // The transfer of the one writes to the file that goes with the other.
            val engine = engines.last()
            engine.start(
                MediaDownloadEngine.Request(
                    id = 3L,
                    url = "http://server.invalid/$HANGS/x",
                    destFile = shared,
                    allowMetered = true,
                    allowRoaming = true,
                    resumable = true,
                ),
            )

            val first = downloader.downloadItem(entries.first().item, resumeDownloadId = 2L)

            assertIs<DownloadStart.Started>(first)
            assertFalse(shared.exists())
            assertNull(engine.snapshot(3L))
            // The other is not gone: its entry finds its row, and starts from zero.
            assertEquals(3L, row(third).downloadId)
            val second = downloader.downloadItem(entries.first().item, resumeDownloadId = 3L)
            assertIs<DownloadStart.Started>(second)
            for (start in listOf(first, second)) {
                downloader.awaitEnd(start.downloadId)
                assertTrue(downloader.finalizeDownload(start.downloadId))
            }

            assertEquals("720p", File(row(large).path).readText())
            assertEquals("360p", File(row(small).path).readText())
            assertEquals("1080p", File(row(third).path).readText())
            assertEquals(3, store.sources(movieId).map { it.path }.toSet().size)
        }

    @Test
    fun `a new request replaces every partial in one old file`(): Unit = runBlocking {
        val downloader = newDownloader()
        // The version of the second row under a cap, and a version neither row has.
        val third = "1080p".toMediaSourceId()
        offered = offered + third
        for ((id, cap) in listOf(small to 2_000_000, third to null)) {
            // Removing the last download removes the movie's row too.
            val movie = movie()
            storeAtOldPath(large, 1L, partial = true)
            storeAtOldPath(small, 2L, partial = true)

            val start = downloader.downloadItem(movie, maxBitrate = cap, sourceId = id)

            assertIs<DownloadStart.Started>(start)
            assertEquals(listOf(id), store.sources(movieId).map { it.id })
            downloader.cancelDownload(movie, start.downloadId)
        }
    }

    @Test
    fun `a start whose path another download has is refused`(): Unit = runBlocking {
        val downloader = newDownloader()
        val movie = movie()
        downloader.download(movie, large)
        val before = store.sources(movieId)
        // Two ids that differ in case only: one file on the storage of a phone.
        val sameFile = "720P".toMediaSourceId()
        offered = offered + sameFile

        val start = downloader.downloadItem(movie, sourceId = sameFile)

        assertEquals(DownloadFailure.FileInUse, assertIs<DownloadStart.Failed>(start).reason)
        assertEquals(before, store.sources(movieId))
        assertEquals("720p", File(row(large).path).readText())
    }

    private object Online : NetworkConnectivity {
        override fun isOnline() = true

        override fun isMetered() = false

        override fun isRoaming() = false
    }

    private companion object {
        const val TIMEOUT_MS = 20_000L
        const val HANGS = "hangs"
    }
}
