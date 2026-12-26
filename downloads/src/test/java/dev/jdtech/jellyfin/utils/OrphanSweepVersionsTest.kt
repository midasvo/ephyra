package dev.jdtech.jellyfin.utils

import android.app.Application
import android.content.Context
import android.os.Environment
import androidx.room3.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import dev.jdtech.jellyfin.application.catalog.port.ItemCatalog
import dev.jdtech.jellyfin.application.device.port.NetworkConnectivity
import dev.jdtech.jellyfin.application.downloads.port.DownloadList
import dev.jdtech.jellyfin.application.downloads.port.DownloadSources
import dev.jdtech.jellyfin.application.downloads.port.StoredSource
import dev.jdtech.jellyfin.application.playback.port.PlaybackMedia
import dev.jdtech.jellyfin.application.server.port.CurrentAccount
import dev.jdtech.jellyfin.database.RoomDownloadStore
import dev.jdtech.jellyfin.database.ServerDatabase
import dev.jdtech.jellyfin.database.ServerDatabaseDao
import dev.jdtech.jellyfin.domain.catalog.model.ItemSourceType
import dev.jdtech.jellyfin.domain.common.model.ItemId
import dev.jdtech.jellyfin.domain.common.model.UserId
import dev.jdtech.jellyfin.domain.common.model.asString
import dev.jdtech.jellyfin.domain.common.model.toItemId
import dev.jdtech.jellyfin.domain.common.model.toMediaSourceId
import dev.jdtech.jellyfin.domain.common.model.toServerId
import dev.jdtech.jellyfin.domain.common.model.toUserId
import dev.jdtech.jellyfin.models.EpisodeEntity
import dev.jdtech.jellyfin.models.ItemSourceEntity
import dev.jdtech.jellyfin.models.MovieEntity
import dev.jdtech.jellyfin.models.SeasonEntity
import dev.jdtech.jellyfin.models.ShowEntity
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
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.junit.jupiter.RobolectricExtension
import org.robolectric.shadows.ShadowEnvironment

/**
 * CE (#1405): the sweep took every version of an item when one of them was broken. It removes the
 * broken version, and the item with its last version.
 */
@ExtendWith(RobolectricExtension::class)
@Config(sdk = [34], application = Application::class)
class OrphanSweepVersionsTest {
    private val serverId = "server-a".toServerId()
    private val movieId = "00000000-0000-0000-0000-000000000040".toItemId()
    private val showId = "00000000-0000-0000-0000-000000000020".toItemId()
    private val seasonId = "00000000-0000-0000-0000-000000000021".toItemId()
    private val episodeId = "00000000-0000-0000-0000-000000000022".toItemId()

    private val context: Context = RuntimeEnvironment.getApplication()
    private val room =
        Room.inMemoryDatabaseBuilder(context, ServerDatabase::class.java)
            .setDriver(AndroidSQLiteDriver())
            .build()
    private val database: ServerDatabaseDao = room.getServerDatabaseDao()
    private val root = File(context.getExternalFilesDirs(null).first(), "downloads")

    /** A transfer answers nothing and runs until it is cancelled. */
    private val engine =
        MediaDownloadEngine(
            OkHttpClient.Builder()
                .addInterceptor { chain ->
                    while (!chain.call().isCanceled()) Thread.sleep(5)
                    throw IOException("cancelled")
                }
                .build(),
            Online,
        )

    private val store = RoomDownloadStore(database)
    private val downloader by lazy { newDownloader() }

    private fun newDownloader(
        list: DownloadList = store,
        sources: DownloadSources = store,
    ): DownloaderImpl {
        val repository =
            FakeRoles(ItemCatalog::class, PlaybackMedia::class, CurrentAccount::class) {
                _,
                method,
                _ ->
                when (method.kotlinName) {
                    "getUserId" -> "00000000-0000-0000-0000-0000000000a1".toUserId()
                    else -> throw IllegalStateException(method.kotlinName)
                }
            }
        return DownloaderImpl(
            context,
            list,
            store,
            sources,
            store,
            store,
            store,
            store,
            Provider { repository.role() },
            Provider { repository.role() },
            Provider { repository.role() },
            TestDownloadSettings(),
            TestCurrentServerId(serverId),
            Provider { error("No WorkManager in this test") },
            engine,
        )
    }

    @BeforeEach
    fun mountStorage() {
        ShadowEnvironment.setExternalStorageState(Environment.MEDIA_MOUNTED)
        for (external in context.getExternalFilesDirs(null)) {
            ShadowEnvironment.setExternalStorageState(external, Environment.MEDIA_MOUNTED)
        }
        root.deleteRecursively()
    }

    @AfterEach
    fun close() {
        engine.liveTaskIds().forEach { engine.cancel(it) }
        room.close()
        root.deleteRecursively()
        File(context.filesDir, "trickplay").deleteRecursively()
    }

    /** A stored version of [itemId] at [path], with its trickplay; its video is not written. */
    private suspend fun version(
        name: String,
        path: String = File(root, "Movie/$name").absolutePath,
        itemId: ItemId = movieId,
        downloadId: Long? = null,
        smartQueued: Boolean = false,
    ): File {
        database.insertSource(
            ItemSourceEntity(
                id = name.toMediaSourceId(),
                itemId = itemId,
                name = name,
                type = ItemSourceType.LOCAL,
                path = path,
                downloadId = downloadId,
                smartQueued = smartQueued,
            ),
        )
        trickplay(name, itemId).apply { parentFile!!.mkdirs() }.writeText("sheet")
        return File(path)
    }

    private fun File.onDisk() = apply {
        parentFile!!.mkdirs()
        writeText("video")
    }

    private fun trickplay(name: String, itemId: ItemId = movieId) =
        File(context.filesDir, "trickplay/${itemId.asString()}/$name/0")

    private suspend fun storeMovie() =
        database.insertMovie(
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

    private suspend fun storeEpisode() {
        database.insertShow(
            ShowEntity(
                id = showId,
                serverId = serverId,
                name = "Show",
                originalTitle = null,
                overview = "",
                runtimeTicks = 0L,
                communityRating = null,
                officialRating = null,
                status = "Continuing",
                productionYear = 2018,
                endDate = null,
            ),
        )
        database.insertSeason(
            SeasonEntity(
                id = seasonId,
                seriesId = showId,
                name = "Season 1",
                seriesName = "Show",
                overview = "",
                indexNumber = 1,
            ),
        )
        database.insertEpisode(
            EpisodeEntity(
                id = episodeId,
                serverId = serverId,
                seasonId = seasonId,
                seriesId = showId,
                name = "Episode 1",
                seriesName = "Show",
                overview = "",
                indexNumber = 1,
                indexNumberEnd = null,
                parentIndexNumber = 1,
                runtimeTicks = 0L,
                premiereDate = null,
                communityRating = null,
                chapters = null,
            ),
        )
    }

    @Test
    fun `a version whose file is gone leaves the healthy one`(): Unit = runBlocking {
        storeMovie()
        val healthy = version("healthy.mkv", smartQueued = true).onDisk()
        val row = database.getSources(movieId).single()
        version("gone.mp4")

        downloader.sweepOrphans()

        assertTrue(healthy.exists(), "the healthy version's file")
        assertEquals(listOf(row), database.getSources(movieId))
        assertNotNull(database.getMovieOrNull(movieId))
        assertTrue(trickplay("healthy.mkv").exists())
        assertFalse(trickplay("gone.mp4").exists())
    }

    @Test
    fun `a version whose transfer died leaves the healthy one`(): Unit = runBlocking {
        storeMovie()
        val healthy = version("healthy.mkv").onDisk()
        val row = database.getSources(movieId).single()
        version("dead.mp4.download", downloadId = 7L)

        downloader.sweepOrphans()

        assertTrue(healthy.exists(), "the healthy version's file")
        assertEquals(listOf(row), database.getSources(movieId))
        assertNotNull(database.getMovieOrNull(movieId))
    }

    @Test
    fun `a movie goes with its versions when all are broken`(): Unit = runBlocking {
        storeMovie()
        version("gone.mkv")
        version("dead.mp4.download", downloadId = 7L)

        downloader.sweepOrphans()

        assertEquals(emptyList(), database.getSources(movieId))
        assertNull(database.getMovieOrNull(movieId))
        assertFalse(File(context.filesDir, "trickplay/${movieId.asString()}").exists())
    }

    @Test
    fun `a movie goes with its only version`(): Unit = runBlocking {
        storeMovie()
        version("gone.mkv")

        downloader.sweepOrphans()

        assertEquals(emptyList(), database.getSources(movieId))
        assertNull(database.getMovieOrNull(movieId))
    }

    @Test
    fun `a version on a card that is not mounted stays, and keeps the movie`(): Unit = runBlocking {
        storeMovie()
        version("ejected.mkv", path = "/mnt/ejected/downloads/Movie/Movie.mkv")
        val row = database.getSources(movieId).single()

        downloader.sweepOrphans()
        assertEquals(listOf(row), database.getSources(movieId), "on its own")

        version("gone.mkv")
        downloader.sweepOrphans()
        assertEquals(listOf(row), database.getSources(movieId), "next to a broken one")
        assertNotNull(database.getMovieOrNull(movieId))
    }

    @Test
    fun `the season and show go with an episode's last version, not before`(): Unit = runBlocking {
        storeEpisode()
        val healthy = version("healthy.mkv", itemId = episodeId).onDisk()
        version("gone.mp4", itemId = episodeId)

        downloader.sweepOrphans()

        assertEquals(
            listOf("healthy.mkv"),
            database.getSources(episodeId).map { it.id.asString() },
        )
        assertEquals(setOf(episodeId, seasonId, showId), database.getAllItemIds().toSet())

        healthy.delete()
        downloader.sweepOrphans()

        assertEquals(emptyList(), database.getSources(episodeId))
        assertEquals(emptyList(), database.getAllItemIds())
    }

    @Test
    fun `a dead transfer that starts again during the sweep stays`(): Unit = runBlocking {
        storeMovie()
        val partial = version("resumed.mkv.download", downloadId = 7L)
        val row = database.getSources(movieId).single()
        val resuming =
            object : DownloadSources by store {
                // Read by the cleanup, once the sweep has found the transfer dead.
                override suspend fun itemSource(source: StoredSource) =
                    store.itemSource(source).also {
                        partial.onDisk()
                        engine.start(
                            MediaDownloadEngine.Request(
                                7L,
                                "http://localhost/",
                                partial,
                                true,
                                true,
                            ),
                        )
                    }
            }

        newDownloader(sources = resuming).sweepOrphans()

        assertEquals(setOf(7L), engine.liveTaskIds())
        assertEquals(listOf(row), database.getSources(movieId))
        assertTrue(partial.exists(), "the partial file")
        assertNotNull(database.getMovieOrNull(movieId))
    }

    @Test
    fun `item rows that cannot be read delete nothing`(): Unit = runBlocking {
        storeMovie()
        val healthy = version("healthy.mkv").onDisk()
        version("gone.mp4")
        val rows = database.getSources(movieId)
        val unreadable =
            object : DownloadList by store {
                override suspend fun movieOrNull(id: ItemId, userId: UserId) =
                    throw IllegalStateException("unreadable")
            }

        newDownloader(list = unreadable).sweepOrphans()

        assertEquals(rows, database.getSources(movieId))
        assertTrue(healthy.exists(), "the healthy version's file")
        assertTrue(trickplay("gone.mp4").exists())
        assertNotNull(database.getMovieOrNull(movieId))
    }

    @Test
    fun `without an item row only the broken version goes`(): Unit = runBlocking {
        val healthy = version("healthy.mkv").onDisk()
        val row = database.getSources(movieId).single()
        version("gone.mp4")

        downloader.sweepOrphans()

        assertEquals(listOf(row), database.getSources(movieId))
        assertTrue(healthy.exists(), "the healthy version's file")
    }

    private object Online : NetworkConnectivity {
        override fun isOnline() = true

        override fun isMetered() = false

        override fun isRoaming() = false
    }
}
