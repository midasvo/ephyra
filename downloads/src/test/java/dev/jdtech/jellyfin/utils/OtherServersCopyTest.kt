package dev.jdtech.jellyfin.utils

import android.app.Application
import android.content.Context
import android.os.Environment
import androidx.room3.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import dev.jdtech.jellyfin.application.catalog.port.ItemCatalog
import dev.jdtech.jellyfin.application.device.port.NetworkConnectivity
import dev.jdtech.jellyfin.application.downloads.port.DownloadFailureNotice
import dev.jdtech.jellyfin.application.downloads.port.DownloadPump
import dev.jdtech.jellyfin.application.downloads.port.DownloadQueueTexts
import dev.jdtech.jellyfin.application.downloads.port.DownloadSources
import dev.jdtech.jellyfin.application.downloads.port.DownloadStart
import dev.jdtech.jellyfin.application.downloads.port.DownloadText
import dev.jdtech.jellyfin.application.downloads.port.DownloadedItemRows
import dev.jdtech.jellyfin.application.downloads.port.DownloadsOfServer
import dev.jdtech.jellyfin.application.downloads.port.StoredItemRow
import dev.jdtech.jellyfin.application.downloads.port.StoredSource
import dev.jdtech.jellyfin.application.downloads.service.DownloadQueue
import dev.jdtech.jellyfin.application.downloads.service.ServerDownloadsService
import dev.jdtech.jellyfin.application.playback.port.PlaybackMedia
import dev.jdtech.jellyfin.application.server.port.CurrentAccount
import dev.jdtech.jellyfin.database.RoomDownloadStore
import dev.jdtech.jellyfin.database.ServerDatabase
import dev.jdtech.jellyfin.database.ServerDatabaseDao
import dev.jdtech.jellyfin.domain.catalog.model.ItemSource
import dev.jdtech.jellyfin.domain.catalog.model.ItemSourceType
import dev.jdtech.jellyfin.domain.common.model.ItemId
import dev.jdtech.jellyfin.domain.common.model.MediaSourceId
import dev.jdtech.jellyfin.domain.common.model.ServerId
import dev.jdtech.jellyfin.domain.common.model.UserId
import dev.jdtech.jellyfin.domain.common.model.asString
import dev.jdtech.jellyfin.domain.common.model.toItemId
import dev.jdtech.jellyfin.domain.common.model.toMediaSourceId
import dev.jdtech.jellyfin.domain.common.model.toServerId
import dev.jdtech.jellyfin.domain.common.model.toUserId
import dev.jdtech.jellyfin.domain.downloads.model.DownloadFailure
import dev.jdtech.jellyfin.models.EpisodeEntity
import dev.jdtech.jellyfin.models.ItemSourceEntity
import dev.jdtech.jellyfin.models.MovieEntity
import dev.jdtech.jellyfin.models.SeasonEntity
import dev.jdtech.jellyfin.models.ShowEntity
import dev.jdtech.jellyfin.models.UserDataEntity
import dev.jdtech.jellyfin.models.toEpisode
import dev.jdtech.jellyfin.models.toMovie
import dev.jdtech.jellyfin.testing.FakeRoles
import dev.jdtech.jellyfin.testing.TestCurrentServerId
import dev.jdtech.jellyfin.testing.TestDownloadSettings
import dev.jdtech.jellyfin.testing.kotlinName
import dev.jdtech.jellyfin.utils.download.MediaDownloadEngine
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.inject.Provider
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.junit.jupiter.RobolectricExtension
import org.robolectric.shadows.ShadowEnvironment
import org.robolectric.shadows.ShadowStatFs

/**
 * CE (#718): Room keeps one copy per item id. A download from one server of an id another server
 * stored replaces that copy whole (rows and files), so nothing is left behind under the other
 * server's name; a download of the server's own copy, or of an item nobody stored, touches nothing.
 */
@ExtendWith(RobolectricExtension::class)
@Config(sdk = [34], application = Application::class)
class OtherServersCopyTest {
    private val userA = "00000000-0000-0000-0000-0000000000a1".toUserId()
    private val userB = "00000000-0000-0000-0000-0000000000b1".toUserId()
    private val movieId = "00000000-0000-0000-0000-000000000040".toItemId()
    private val showId = "00000000-0000-0000-0000-000000000020".toItemId()
    private val seasonId = "00000000-0000-0000-0000-000000000021".toItemId()
    private val episodeId = "00000000-0000-0000-0000-000000000022".toItemId()
    private val otherEpisodeId = "00000000-0000-0000-0000-000000000023".toItemId()

    private val context: Context = RuntimeEnvironment.getApplication()
    private val room =
        Room.inMemoryDatabaseBuilder(context, ServerDatabase::class.java)
            .setDriver(AndroidSQLiteDriver())
            .build()
    private val database: ServerDatabaseDao = room.getServerDatabaseDao()
    private val currentServer = TestCurrentServerId()
    private val dir = File(context.cacheDir, "other-servers-copy").apply { mkdirs() }

    /** What the server answers; anything else fails, as with the server gone. */
    private var server: (String) -> Any? = { name -> throw IllegalStateException(name) }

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

    private val downloader by lazy { newDownloader() }

    private fun newDownloader(sources: DownloadSources? = null): DownloaderImpl {
        val repository =
            FakeRoles(ItemCatalog::class, PlaybackMedia::class, CurrentAccount::class) {
                _,
                method,
                _ ->
                server("${method.declaringClass.simpleName}.${method.kotlinName}")
            }
        val store = RoomDownloadStore(database)
        return DownloaderImpl(
            context,
            store,
            store,
            sources ?: store,
            store,
            store,
            store,
            store,
            Provider { repository.role() },
            Provider { repository.role() },
            Provider { repository.role() },
            TestDownloadSettings(),
            currentServer,
            Provider { error("No WorkManager in this test") },
            engine,
        )
    }

    @AfterEach
    fun close() {
        engine.liveTaskIds().forEach { engine.cancel(it) }
        room.close()
        dir.deleteRecursively()
    }

    private fun current(serverId: String) {
        currentServer.id = serverId.toServerId()
    }

    private fun file(itemId: ItemId) =
        File(dir, "${itemId.asString()}.mkv").apply { writeText("video") }

    private suspend fun storeSource(itemId: ItemId): File {
        val file = file(itemId)
        database.insertSource(
            ItemSourceEntity(
                id = "source-${itemId.asString()}".toMediaSourceId(),
                itemId = itemId,
                name = "Original",
                type = ItemSourceType.LOCAL,
                path = file.absolutePath,
            ),
        )
        return file
    }

    private suspend fun storeMovie(serverId: String): File {
        storeMovieRow(serverId)
        return storeSource(movieId)
    }

    private suspend fun storeMovieRow(serverId: String) =
        database.insertMovie(
            MovieEntity(
                id = movieId,
                serverId = serverId.toServerId(),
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

    private suspend fun storeEpisode(serverId: String, id: ItemId, index: Int): File {
        database.insertShow(
            ShowEntity(
                id = showId,
                serverId = serverId.toServerId(),
                name = "Bluey",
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
                seriesName = "Bluey",
                overview = "",
                indexNumber = 1,
            ),
        )
        database.insertEpisode(
            EpisodeEntity(
                id = id,
                serverId = serverId.toServerId(),
                seasonId = seasonId,
                seriesId = showId,
                name = "Episode $index",
                seriesName = "Bluey",
                overview = "",
                indexNumber = index,
                indexNumberEnd = null,
                parentIndexNumber = 1,
                runtimeTicks = 0L,
                premiereDate = null,
                communityRating = null,
                chapters = null,
            ),
        )
        return storeSource(id)
    }

    private suspend fun userData(userId: UserId, itemId: ItemId, toBeSynced: Boolean) =
        database.insertUserData(
            UserDataEntity(
                userId = userId,
                itemId = itemId,
                played = false,
                favorite = false,
                playbackPositionTicks = 1_200_000_000L,
                toBeSynced = toBeSynced,
            ),
        )

    @Test
    fun `a download of a movie another server stored replaces that server's copy`(): Unit =
        runBlocking {
            val file = storeMovie(SERVER_A)
            userData(userA, movieId, toBeSynced = true)
            val movie = database.getMovie(movieId).toMovie(database, userB)

            current(SERVER_B)
            downloader.releaseOtherServersCopy(movie, SERVER_B.toServerId())

            assertNull(database.getMovieOrNull(movieId), "A's movie row")
            assertEquals(emptyList(), database.getSources(movieId), "A's source rows")
            assertFalse(file.exists(), "A's file")
            // A's user watched it offline: that still goes to A.
            assertNotNull(database.getUserDataToBeSynced(userA, movieId), "A's progress to send")
        }

    @Test
    fun `the current server's own copy is left alone`(): Unit = runBlocking {
        val file = storeMovie(SERVER_A)
        val movie = database.getMovie(movieId).toMovie(database, userA)

        current(SERVER_A)
        downloader.releaseOtherServersCopy(movie, SERVER_A.toServerId())

        assertEquals(SERVER_A, database.getMovieOrNull(movieId)?.serverId?.asString())
        assertEquals(1, database.getSources(movieId).size)
        assertTrue(file.exists(), "A's file")
    }

    @Test
    fun `an episode another server stored gives way, its other episodes stay`(): Unit =
        runBlocking {
            val taken = storeEpisode(SERVER_A, episodeId, index = 1)
            val kept = storeEpisode(SERVER_A, otherEpisodeId, index = 2)
            val episode = database.getEpisode(episodeId).toEpisode(database, userB)

            current(SERVER_B)
            downloader.releaseOtherServersCopy(episode, SERVER_B.toServerId())

            assertNull(database.getEpisodeOrNull(episodeId), "the episode B downloads")
            assertFalse(taken.exists(), "its file")
            assertEquals(SERVER_A, database.getEpisodeOrNull(otherEpisodeId)?.serverId?.asString())
            assertTrue(kept.exists(), "A's other episode's file")
            assertEquals(listOf(seasonId), database.getSeasonsByShowId(showId).map { it.id })
            assertEquals(1, database.getSources(otherEpisodeId).size)
        }

    /** The server's source of the movie, [size] bytes. */
    private fun serverSource(size: Long) =
        ItemSource(
            id = "source-${movieId.asString()}".toMediaSourceId(),
            name = "Original",
            type = ItemSourceType.REMOTE,
            path = "http://server.invalid/Videos/${movieId.asString()}/stream",
            size = size,
            mediaStreams = emptyList(),
        )

    private fun assertMovieKept(file: File) = runBlocking {
        assertEquals(
            SERVER_A,
            database.getMovieOrNull(movieId)?.serverId?.asString(),
            "A's movie row",
        )
        assertEquals(listOf(file.absolutePath), database.getSources(movieId).map { it.path })
        assertTrue(file.exists(), "A's file")
    }

    @Test
    fun `a download refused for want of space leaves the other server's copy`(): Unit =
        runBlocking {
            ShadowEnvironment.setExternalStorageState(Environment.MEDIA_MOUNTED)
            for (external in context.getExternalFilesDirs(null)) {
                ShadowEnvironment.setExternalStorageState(external, Environment.MEDIA_MOUNTED)
            }
            val file = storeMovie(SERVER_A)
            val movie = database.getMovie(movieId).toMovie(database, userB)
            server = { name ->
                when (name) {
                    "PlaybackMedia.getMediaSources" -> listOf(serverSource(Long.MAX_VALUE / 4))
                    "PlaybackMedia.getServerSegments" -> emptyList<Any>()
                    "CurrentAccount.getUserId" -> userB
                    else -> throw IllegalStateException(name)
                }
            }

            current(SERVER_B)
            val start =
                downloader.downloadItem(
                    movie,
                    sourceId = "source-${movieId.asString()}".toMediaSourceId(),
                )

            val reason = assertIs<DownloadStart.Failed>(start, "the refusal").reason
            assertIs<DownloadFailure.NotEnoughStorage>(reason)
            assertMovieKept(file)
        }

    @Test
    fun `a download that fails at the server leaves the other server's copy`(): Unit = runBlocking {
        val file = storeMovie(SERVER_A)
        val movie = database.getMovie(movieId).toMovie(database, userB)
        // The source comes, then the server stops answering.
        server = { name ->
            when (name) {
                "PlaybackMedia.getMediaSources" -> listOf(serverSource(1L))
                "CurrentAccount.getUserId" -> userB
                else -> throw IllegalStateException(name)
            }
        }

        current(SERVER_B)
        val start =
            downloader.downloadItem(
                movie,
                sourceId = "source-${movieId.asString()}".toMediaSourceId(),
            )

        assertIs<DownloadStart.Failed>(start)
        assertMovieKept(file)
    }

    @Test
    fun `a download without a user leaves the other server's copy, 1418`(): Unit = runBlocking {
        ShadowEnvironment.setExternalStorageState(Environment.MEDIA_MOUNTED)
        for (external in context.getExternalFilesDirs(null)) {
            ShadowEnvironment.setExternalStorageState(external, Environment.MEDIA_MOUNTED)
            ShadowStatFs.registerStats(external.path, 1024, 1024, 1024)
        }
        val file = storeMovie(SERVER_A)
        val movie = database.getMovie(movieId).toMovie(database, userB)
        // Everything but the user is answered.
        server = { name ->
            when (name) {
                "PlaybackMedia.getMediaSources" -> listOf(serverSource(1L))
                "PlaybackMedia.getServerSegments" -> emptyList<Any>()
                else -> throw IllegalStateException(name)
            }
        }

        current(SERVER_B)
        val start = downloader.downloadItem(movie)

        assertIs<DownloadFailure.StartError>(assertIs<DownloadStart.Failed>(start).reason)
        assertMovieKept(file)
    }

    /** CE (#1359): what removing a server deletes, over the real store and files. */
    private fun serverDownloads(rows: DownloadedItemRows? = null): ServerDownloadsService {
        val store = RoomDownloadStore(database)
        return ServerDownloadsService(newQueue(), downloader, rows ?: store, store)
    }

    private fun newQueue() =
        DownloadQueue(
            downloader = downloader,
            settings = TestDownloadSettings(),
            downloadSources = RoomDownloadStore(database),
            pump = DownloadPump {},
            failureNotice = DownloadFailureNotice {},
            texts = DownloadQueueTexts { DownloadText.Dynamic("") },
            currentServerId = currentServer,
        )

    @Test
    fun `the downloads of a removed server go, another server's stay`(): Unit = runBlocking {
        val movie = storeMovie(SERVER_A)
        val episode = storeEpisode(SERVER_A, episodeId, index = 1)
        // The same show and season, downloaded from the other server.
        val kept = storeEpisode(SERVER_B, otherEpisodeId, index = 2)
        userData(userA, movieId, toBeSynced = false)
        userData(userB, otherEpisodeId, toBeSynced = false)
        val downloads = serverDownloads()

        assertEquals(DownloadsOfServer(2, 10L), downloads.of(SERVER_A.toServerId()))
        downloads.deleteAll(SERVER_A.toServerId())

        assertFalse(movie.exists(), "A's movie file")
        assertFalse(episode.exists(), "A's episode file")
        assertNull(database.getMovieOrNull(movieId))
        assertNull(database.getEpisodeOrNull(episodeId))
        assertEquals(emptyList(), database.getSources(movieId))
        assertEquals(emptyList(), database.getSources(episodeId))
        assertNull(database.getUserData(movieId, userA))
        assertEquals(DownloadsOfServer(), downloads.of(SERVER_A.toServerId()))

        assertTrue(kept.exists(), "B's episode file")
        assertEquals(SERVER_B, database.getEpisodeOrNull(otherEpisodeId)?.serverId?.asString())
        assertEquals(1, database.getSources(otherEpisodeId).size)
        assertEquals(listOf(seasonId), database.getSeasonsByShowId(showId).map { it.id })
        assertNotNull(database.getUserData(otherEpisodeId, userB))
        assertEquals(DownloadsOfServer(1, 5L), downloads.of(SERVER_B.toServerId()))
    }

    @Test
    fun `removing a server leaves an item with an id of its own that another server stored`():
        Unit = runBlocking {
        val file = storeMovie(SERVER_B)
        userData(userA, movieId, toBeSynced = true)

        serverDownloads().deleteAll(SERVER_A.toServerId())

        assertEquals(SERVER_B, database.getMovieOrNull(movieId)?.serverId?.asString())
        assertEquals(1, database.getSources(movieId).size)
        assertTrue(file.exists(), "B's file")
    }

    @Test
    fun `an item left without its source by a cut-off removal goes with the next one`(): Unit =
        runBlocking {
            storeEpisode(SERVER_A, episodeId, index = 1)
            database.deleteSource("source-${episodeId.asString()}".toMediaSourceId())

            serverDownloads().deleteAll(SERVER_A.toServerId())

            assertEquals(emptyList(), database.getAllItemIds())
        }

    /** A second version of the item, next to the one stored with it. */
    private suspend fun storeSecondSource(
        itemId: ItemId = movieId,
        downloadId: Long? = null,
        fileName: String = "second.mkv",
    ): File {
        val file = File(dir, fileName).apply { writeText("video") }
        database.insertSource(
            ItemSourceEntity(
                id = "second".toMediaSourceId(),
                itemId = itemId,
                name = "Second",
                type = ItemSourceType.LOCAL,
                path = file.absolutePath,
                downloadId = downloadId,
            ),
        )
        return file
    }

    @Test
    fun `an item with two sources is found again after a removal cut off between them`(): Unit =
        runBlocking {
            val files = listOf(storeMovie(SERVER_A), storeSecondSource())
            val store = RoomDownloadStore(database)
            // The app is killed after the first source: the next one is never read.
            val killed =
                object : DownloadSources by store {
                    var read = 0

                    override suspend fun itemSource(source: StoredSource) =
                        if (read++ == 0) store.itemSource(source) else error("killed")
                }

            assertFailsWith<IllegalStateException> {
                newDownloader(sources = killed)
                    .deleteStoredItem(StoredItemRow(movieId), SERVER_A.toServerId())
            }
            assertEquals(1, files.count { it.exists() }, "the file left")
            assertEquals(1, serverDownloads().of(SERVER_A.toServerId()).count, "still found")

            serverDownloads().deleteAll(SERVER_A.toServerId())
            assertTrue(files.none { it.exists() }, "both files")
            assertEquals(emptyList(), database.getSources(movieId))
            assertNull(database.getMovieOrNull(movieId))
        }

    @Test
    fun `cancelling a second version keeps the movie with the first`(): Unit = runBlocking {
        val first = storeMovie(SERVER_A)
        val second = storeSecondSource(movieId, downloadId = 7L)
        val movie = database.getMovie(movieId).toMovie(database, userA)

        downloader.cancelDownload(movie, 7L)

        assertMovieKept(first)
        assertFalse(second.exists(), "the cancelled version")
    }

    @Test
    fun `deleting a movie with two versions deletes both`(): Unit = runBlocking {
        val files = listOf(storeMovie(SERVER_A), storeSecondSource())

        downloader.deleteItem(database.getMovie(movieId).toMovie(database, userA))

        assertNull(database.getMovieOrNull(movieId))
        assertEquals(emptyList(), database.getSources(movieId))
        assertTrue(files.none { it.exists() }, "both files")
    }

    @Test
    fun `a version stored while the movie is deleted goes too`(): Unit = runBlocking {
        val first = storeMovie(SERVER_A)
        var second: File? = null
        val store = RoomDownloadStore(database)
        val racing =
            object : DownloadSources by store {
                // The queue starts another version right after the sources were read.
                override suspend fun sources(itemId: ItemId) =
                    store.sources(itemId).also {
                        if (second == null) second = storeSecondSource(downloadId = 7L)
                    }
            }

        newDownloader(sources = racing)
            .deleteItem(database.getMovie(movieId).toMovie(database, userA))

        assertNull(database.getMovieOrNull(movieId))
        assertEquals(emptyList(), database.getSources(movieId))
        assertTrue(listOfNotNull(first, second).none { it.exists() }, "both files")
    }

    @Test
    fun `a removal leaves the download another server starts of the same id meanwhile`(): Unit =
        runBlocking {
            val ofA = storeMovie(SERVER_A)
            var ofB: File? = null
            val store = RoomDownloadStore(database)
            val racing =
                object : DownloadSources by store {
                    // B takes the item over right after A's source is gone.
                    override suspend fun deleteSource(id: MediaSourceId) {
                        store.deleteSource(id)
                        if (ofB != null) return
                        store.deleteMovie(movieId)
                        storeMovieRow(SERVER_B)
                        val partial =
                            storeSecondSource(downloadId = 7L, fileName = "second.mkv.download")
                        engine.start(
                            MediaDownloadEngine.Request(
                                7L,
                                "http://localhost/",
                                partial,
                                true,
                                true,
                            ),
                        )
                        ofB = partial
                    }
                }

            newDownloader(sources = racing)
                .deleteStoredItem(StoredItemRow(movieId), SERVER_A.toServerId())

            assertFalse(ofA.exists(), "A's file")
            assertEquals(SERVER_B.toServerId(), database.getMovie(movieId).serverId)
            assertEquals(listOf(7L), database.getSources(movieId).map { it.downloadId })
            assertTrue(assertNotNull(ofB).exists(), "B's partial file")
            assertEquals(setOf(7L), engine.liveTaskIds())
        }

    @Test
    fun `deleting a movie stops the version that is still downloading`(): Unit = runBlocking {
        current(SERVER_A)
        val first = storeMovie(SERVER_A)
        val partial = storeSecondSource(downloadId = 7L, fileName = "second.mkv.download")
        val movie = database.getMovie(movieId).toMovie(database, userA)
        engine.start(MediaDownloadEngine.Request(7L, "http://localhost/", partial, true, true))
        // The start the queue makes does not get past the server.
        val release = CountDownLatch(1)
        server = { name ->
            release.await(20, TimeUnit.SECONDS)
            throw IllegalStateException(name)
        }
        try {
            val store = RoomDownloadStore(database)
            val queue = newQueue()
            queue.enqueue(movie)
            assertEquals(listOf(movieId), store.pendingDownloads().map { it.itemId })
            assertEquals(setOf(7L), engine.liveTaskIds())

            // As the screens do it: the removal from the queue is not waited for.
            queue.remove(movieId)
            downloader.deleteItem(movie)

            withTimeout(10_000) {
                while (queue.entries.value.isNotEmpty() || store.pendingDownloads().isNotEmpty()) {
                    delay(5)
                }
            }
            assertEquals(emptySet(), engine.liveTaskIds())
            assertTrue(listOf(first, partial).none { it.exists() }, "the file and the partial")
            assertEquals(emptyList(), database.getSources(movieId))
            assertNull(database.getMovieOrNull(movieId))
        } finally {
            release.countDown()
        }
    }

    @Test
    fun `a file that cannot be deleted does not keep the movie or its other version`(): Unit =
        runBlocking {
            val first = storeMovie(SERVER_A)
            val second = storeSecondSource()
            // A folder that is not empty: File.delete() refuses it, as it does a file on a card
            // that went read-only.
            first.delete()
            File(first, "held").apply { parentFile!!.mkdirs() }.writeText("x")

            downloader.deleteItem(database.getMovie(movieId).toMovie(database, userA))

            assertTrue(first.exists(), "the one that cannot be deleted")
            assertFalse(second.exists())
            assertEquals(emptyList(), database.getSources(movieId))
            assertNull(database.getMovieOrNull(movieId))
        }

    @Test
    fun `deleting an episode with two versions deletes both, the season keeps the others`(): Unit =
        runBlocking {
            val files =
                listOf(storeEpisode(SERVER_A, episodeId, index = 1), storeSecondSource(episodeId))
            val kept = storeEpisode(SERVER_A, otherEpisodeId, index = 2)

            downloader.deleteItem(database.getEpisode(episodeId).toEpisode(database, userA))

            assertNull(database.getEpisodeOrNull(episodeId))
            assertEquals(emptyList(), database.getSources(episodeId))
            assertTrue(files.none { it.exists() }, "both files")
            assertTrue(kept.exists(), "the other episode's file")
            assertNotNull(database.getEpisodeOrNull(otherEpisodeId))
        }

    @Test
    fun `a copy another server replaced while the removal ran stays`(): Unit = runBlocking {
        val file = storeMovie(SERVER_A)
        val store = RoomDownloadStore(database)
        val rows =
            object : DownloadedItemRows by store {
                private var reads = 0

                // B's download takes the item over right after A's removal listed it to delete it:
                // the second read, the first one is for the queue.
                override suspend fun itemsOfServer(serverId: ServerId) =
                    store.itemsOfServer(serverId).also {
                        if (++reads != 2) return@also
                        val movie = database.getMovie(movieId).toMovie(database, userB)
                        downloader.releaseOtherServersCopy(movie, SERVER_B.toServerId())
                        dir.mkdirs() // Deleted with its last file.
                        storeMovie(SERVER_B)
                    }
            }

        serverDownloads(rows).deleteAll(SERVER_A.toServerId())

        assertEquals(SERVER_B, database.getMovieOrNull(movieId)?.serverId?.asString())
        assertEquals(1, database.getSources(movieId).size)
        assertTrue(file.exists(), "B's file")
    }

    @Test
    fun `without a server in use no download starts`(): Unit = runBlocking {
        val file = storeMovie(SERVER_A)
        val movie = database.getMovie(movieId).toMovie(database, userA)
        currentServer.id = null

        assertIs<DownloadStart.Failed>(downloader.downloadItem(movie))
        assertMovieKept(file)
    }

    private object Online : NetworkConnectivity {
        override fun isOnline() = true

        override fun isMetered() = false

        override fun isRoaming() = false
    }

    private companion object {
        const val SERVER_A = "server-a"
        const val SERVER_B = "server-b"
    }
}
