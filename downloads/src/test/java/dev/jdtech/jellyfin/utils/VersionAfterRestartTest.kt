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
import dev.jdtech.jellyfin.application.downloads.port.DownloadFailureNotice
import dev.jdtech.jellyfin.application.downloads.port.DownloadPump
import dev.jdtech.jellyfin.application.downloads.port.DownloadQueueTexts
import dev.jdtech.jellyfin.application.downloads.port.DownloadStart
import dev.jdtech.jellyfin.application.downloads.port.DownloadText
import dev.jdtech.jellyfin.application.downloads.port.Downloader
import dev.jdtech.jellyfin.application.downloads.service.DownloadQueue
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
import dev.jdtech.jellyfin.domain.downloads.model.DownloadStage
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
import kotlin.test.assertIs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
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
 * CE (#1340): Retry after a restart, with the real queue, downloader and rows. A version somebody
 * picked stays the one that is asked for (ADR 0004, decision 6); one the downloader took by itself
 * is chosen again.
 */
@ExtendWith(RobolectricExtension::class)
@Config(sdk = [34], application = Application::class)
class VersionAfterRestartTest {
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
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val engines = mutableListOf<MediaDownloadEngine>()

    @Volatile private var serverAway = false

    /** Runs once, when a start asks the server for the versions. */
    @Volatile private var duringStart: (suspend () -> Unit)? = null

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
        scope.cancel()
        stopApp()
        room.close()
    }

    private fun stopApp() {
        for (engine in engines) engine.liveTaskIds().forEach { engine.cancel(it) }
    }

    /** A downloader of a new process: its engine knows no transfer yet. */
    private fun newDownloader(): DownloaderImpl {
        // A transfer that answers nothing and runs until it is cancelled.
        val engine =
            MediaDownloadEngine(
                OkHttpClient.Builder()
                    .addInterceptor { chain ->
                        while (!chain.call().isCanceled()) Thread.sleep(5)
                        throw IOException("cancelled")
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
                    "getMediaSources" -> {
                        duringStart?.let { action ->
                            duringStart = null
                            runBlocking { action() }
                        }
                        if (serverAway) throw IOException("away") else offered.map(::version)
                    }
                    "getMovie" -> runBlocking { movie() }
                    "getServerSegments" -> emptyList<Any>()
                    "getUserId" -> userId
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
            size = 1_000L,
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

    /**
     * Starts a download of the movie that names [picked], or no version, and stops the app while it
     * runs. The version it took then leaves the server; the queue of the next start finds that out
     * and fails. Returns that queue.
     */
    private suspend fun failedAfterRestart(picked: MediaSourceId?): DownloadQueue {
        assertIs<DownloadStart.Started>(newDownloader().downloadItem(movie(), sourceId = picked))
        stopApp()
        offered = offered - store.sources(movieId).single().id

        val queue = newQueue()
        queue.restoreAll()
        assertEquals(DownloadFailure.VersionGone, queue.awaitFailure().reason)
        return queue
    }

    /** The queue of a new process. */
    private fun newQueue() =
        DownloadQueue(
            downloader = newDownloader(),
            settings = TestDownloadSettings(),
            downloadSources = store,
            pump = DownloadPump {},
            failureNotice = DownloadFailureNotice {},
            texts = DownloadQueueTexts { DownloadText.Dynamic("") },
            currentServerId = TestCurrentServerId(serverId),
            scope = scope,
        )

    private suspend fun DownloadQueue.awaitFailure() =
        withTimeout(TIMEOUT_MS) { entries.first { it.single().stage is DownloadStage.Failed } }
            .single()
            .stage as DownloadStage.Failed

    /** Taps Retry and waits until it failed again or runs. */
    private suspend fun DownloadQueue.retryAndWait(): DownloadStage {
        val failed = entries.value.single().stage
        retry(movieId)
        return withTimeout(TIMEOUT_MS) {
                entries.first {
                    val stage = it.single().stage
                    stage != failed && stage !is DownloadStage.Queued
                }
            }
            .single()
            .stage
    }

    @Test
    fun `a picked version that is gone fails again on Retry, and no other is taken`(): Unit =
        runBlocking {
            val queue = failedAfterRestart(picked = small)

            val stage = queue.retryAndWait()

            assertEquals(DownloadFailure.VersionGone, assertIs<DownloadStage.Failed>(stage).reason)
            assertEquals(emptyList(), store.sources(movieId))
        }

    @Test
    fun `a request for another version stays that when the server is away`(): Unit = runBlocking {
        // A failed 360p with a partial file, and the user asks for 720p instead.
        val movie = movie()
        assertIs<DownloadStart.Started>(newDownloader().downloadItem(movie, sourceId = small))
        stopApp()
        serverAway = true
        val queue = newQueue()
        queue.enqueue(movie, sourceId = large)
        assertIs<DownloadFailure.StartError>(queue.awaitFailure().reason)

        // The item page hands a partial it finds to the queue.
        for (row in store.sources(movieId)) queue.restore(movie, row.downloadId!!)
        assertEquals(large, queue.entries.value.single().stage.facts.sourceId)

        // The app stops, and the server is back at the next start.
        stopApp()
        serverAway = false
        val restarted = newQueue()
        restarted.restoreAll()
        withTimeout(TIMEOUT_MS) {
            restarted.entries.first { it.singleOrNull()?.stage is DownloadStage.Running }
        }
        assertEquals(large, restarted.entries.value.single().stage.facts.sourceId)
        assertEquals(large, store.sources(movieId).single().id)
    }

    @Test
    fun `a version nobody picked is chosen again on Retry`(): Unit = runBlocking {
        val queue = failedAfterRestart(picked = null)

        assertIs<DownloadStage.Running>(queue.retryAndWait())

        assertEquals(small, store.sources(movieId).single().id)
    }

    // #1429: Smart Downloads removes only what it queued itself, and the source row says what.
    @Test
    fun `a failed smart download is the user's once they ask for it again`(): Unit = runBlocking {
        val queue = failedSmartDownload()

        queue.enqueue(movie())
        withTimeout(TIMEOUT_MS) {
            queue.entries.first {
                val stage = it.single().stage
                stage is DownloadStage.Failed && !stage.facts.smartQueued
            }
        }

        assertEquals(false to false, markAfterRestart())
    }

    @Test
    fun `a failed smart download stays one when Smart Downloads asks again or on Retry`(): Unit =
        runBlocking {
            val queue = failedSmartDownload()

            queue.enqueue(movie(), smartQueued = true)
            queue.awaitFailure()
            queue.retryAndWait()

            assertEquals(true to true, markAfterRestart())
        }

    // #1432: the start wrote the row after the claim, with the mark it was started with.
    @Test
    fun `a claim while Smart Downloads' own start runs is not lost`(): Unit = runBlocking {
        val movie = movie()
        for (claim in
            listOf<suspend (DownloadQueue) -> Unit>(
                { it.enqueue(movie) },
                { it.claim(listOf(movieId)) },
            )) {
            val queue = newQueue()
            duringStart = { claim(queue) }
            queue.enqueue(movie, smartQueued = true)

            withTimeout(TIMEOUT_MS) {
                queue.entries.first { it.single().stage is DownloadStage.Running }
                while (store.sources(movieId).single().smartQueued) delay(5)
            }
            assertEquals(false, queue.entries.value.single().stage.facts.smartQueued)
            queue.removeAndWait(movieId)
            assertEquals(emptyList(), store.sources(movieId))
        }
    }

    @Test
    fun `a claim during a start the app did not survive is not lost`(): Unit = runBlocking {
        // The row has the mark, and the pending row, which goes only after the start, the claim.
        val downloader = newDownloader()
        assertIs<DownloadStart.Started>(downloader.downloadItem(movie(), smartQueued = true))
        downloader.savePendingDownload(
            Downloader.PendingDownload(movie(), addedAt = 1L, maxBitrate = null, false),
        )

        assertEquals(false to false, markAfterRestart())
    }

    /** A Smart Download with a partial row, in a queue where it failed as the server is away. */
    private suspend fun failedSmartDownload(): DownloadQueue {
        val started = newDownloader().downloadItem(movie(), smartQueued = true)
        assertIs<DownloadStart.Started>(started)
        stopApp()
        serverAway = true
        val queue = newQueue()
        queue.restoreAll()
        assertEquals(true, queue.awaitFailure().facts.smartQueued)
        return queue
    }

    /** Restarts the app with the server back: the mark of the running entry, and of its row. */
    private suspend fun markAfterRestart(): Pair<Boolean, Boolean> {
        stopApp()
        serverAway = false
        val queue = newQueue()
        queue.restoreAll()
        withTimeout(TIMEOUT_MS) {
            queue.entries.first { it.singleOrNull()?.stage is DownloadStage.Running }
        }
        return queue.entries.value.single().stage.facts.smartQueued to
            store.sources(movieId).single().smartQueued
    }

    @Test
    fun `a start does not touch a partial it leaves alone`(): Unit = runBlocking {
        // A restore brought back two partials. The first one's row went with its version; its
        // entry starts again, by its own id, while the other's transfer runs.
        val downloader = newDownloader()
        val movie = movie()
        val other =
            assertIs<DownloadStart.Started>(downloader.downloadItem(movie, sourceId = large))
        val row = store.sources(movieId).single()
        File(row.path).writeText("part")

        // The same version under a cap would replace the row and the file.
        val same =
            downloader.downloadItem(
                movie,
                maxBitrate = 2_000_000,
                resumeDownloadId = GONE_ID,
                sourceId = large,
            )
        assertEquals(DownloadFailure.FileInUse, assertIs<DownloadStart.Failed>(same).reason)
        assertEquals(listOf(row), store.sources(movieId))
        assertEquals(setOf(other.downloadId), engines.single().liveTaskIds().toSet())

        // Another version has a file of its own (#1412).
        val own = downloader.downloadItem(movie, sourceId = small, resumeDownloadId = GONE_ID)
        assertIs<DownloadStart.Started>(own)
        assertEquals(row, store.sources(movieId).single { it.id == large })
        assertEquals("part", File(row.path).readText())
        assertEquals(
            setOf(other.downloadId, own.downloadId),
            engines.single().liveTaskIds().toSet(),
        )
    }

    private object Online : NetworkConnectivity {
        override fun isOnline() = true

        override fun isMetered() = false

        override fun isRoaming() = false
    }

    private companion object {
        const val TIMEOUT_MS = 20_000L
        const val GONE_ID = 999L
    }
}
