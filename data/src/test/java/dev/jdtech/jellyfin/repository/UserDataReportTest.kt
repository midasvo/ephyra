package dev.jdtech.jellyfin.repository

import android.app.Application
import android.content.Context
import androidx.room3.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import dev.jdtech.jellyfin.application.downloads.port.DownloadUserData
import dev.jdtech.jellyfin.application.userdata.port.UserDataSyncRequester
import dev.jdtech.jellyfin.application.userdata.service.writeAndReport
import dev.jdtech.jellyfin.database.RoomDownloadStore
import dev.jdtech.jellyfin.database.ServerDatabase
import dev.jdtech.jellyfin.database.ServerDatabaseDao
import dev.jdtech.jellyfin.domain.common.model.ItemId
import dev.jdtech.jellyfin.domain.common.model.toItemId
import dev.jdtech.jellyfin.domain.common.model.toServerId
import dev.jdtech.jellyfin.domain.common.model.toUserId
import dev.jdtech.jellyfin.domain.server.model.AccountKey
import dev.jdtech.jellyfin.domain.userdata.model.PlayState
import dev.jdtech.jellyfin.domain.userdata.model.UnsentPart
import dev.jdtech.jellyfin.models.MovieEntity
import dev.jdtech.jellyfin.models.ServerEntity
import dev.jdtech.jellyfin.models.UserDataEntity
import java.io.IOException
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.junit.jupiter.RobolectricExtension

/**
 * CE (#281): a change to a download's user data is written and marked to be synced before the
 * server is asked, and the mark only comes off when the server got exactly that change.
 */
@ExtendWith(RobolectricExtension::class)
@Config(sdk = [34], application = Application::class)
class UserDataReportTest {
    private val userId = "00000000-0000-0000-0000-000000000001".toUserId()
    private val account = AccountKey(SERVER.toServerId(), userId)
    private val movieId = "00000000-0000-0000-0000-000000000040".toItemId()
    private val notStoredId = "00000000-0000-0000-0000-000000000099".toItemId()

    private val context: Context = RuntimeEnvironment.getApplication()
    private val room =
        Room.inMemoryDatabaseBuilder(context, ServerDatabase::class.java)
            .setDriver(AndroidSQLiteDriver())
            .build()
    private val database: ServerDatabaseDao = room.getServerDatabaseDao()

    private var syncRequests = 0
    private val syncRequester = UserDataSyncRequester { syncRequests++ }

    @AfterEach fun close() = room.close()

    private suspend fun storeMovie(positionTicks: Long = 0L, toBeSynced: Boolean = false) {
        database.insertServer(
            ServerEntity(
                id = account.serverId,
                name = "Server",
                currentServerAddressId = null,
                currentUserId = userId,
            ),
        )
        database.insertMovie(
            MovieEntity(
                id = movieId,
                serverId = SERVER.toServerId(),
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
        database.insertUserData(
            UserDataEntity(
                userId = userId,
                itemId = movieId,
                played = false,
                favorite = false,
                playbackPositionTicks = positionTicks,
                toBeSynced = toBeSynced,
            ),
        )
    }

    private suspend fun row() = database.getUserData(movieId, userId)!!

    private suspend fun report(
        positionTicks: Long,
        itemId: ItemId = movieId,
        request: suspend () -> Unit = {},
    ): Boolean =
        writeAndReport(
            RoomDownloadStore(database),
            syncRequester,
            account,
            itemId,
            change = { it.copy(positionTicks = positionTicks) },
            report = request,
        )

    @Test
    fun `the change is written and marked before the server is asked`() = runBlocking {
        storeMovie()
        var seen: UserDataEntity? = null

        report(600_000_000L) { seen = row() }

        assertEquals(600_000_000L, seen?.playbackPositionTicks, message = "written before asking")
        assertTrue(seen?.toBeSynced == true, message = "marked before asking")
    }

    @Test
    fun `the mark comes off when the server got the change`() = runBlocking {
        storeMovie()

        val reached = report(600_000_000L)

        assertTrue(reached, message = "the request succeeded")
        assertFalse(row().toBeSynced, message = "the server has it, nothing to sync")
        assertEquals(600_000_000L, row().playbackPositionTicks)
        assertEquals(0, syncRequests, message = "no sync for a change the server has")
    }

    @Test
    fun `the mark stays when the server was not reached, and a sync is asked for`() = runBlocking {
        storeMovie()

        val reached = report(600_000_000L) { throw IOException("no server") }

        assertFalse(reached, message = "the request failed")
        assertTrue(row().toBeSynced, message = "the change waits for the sync")
        assertEquals(1, syncRequests)
    }

    @Test
    fun `a run of failures asks for one sync`() = runBlocking {
        storeMovie()

        report(600_000_000L) { throw IOException("no server") }
        report(700_000_000L) { throw IOException("no server") }

        assertTrue(row().toBeSynced)
        assertEquals(700_000_000L, row().playbackPositionTicks)
        assertEquals(1, syncRequests, message = "asked once for the run")
    }

    @Test
    fun `a newer change made while the request waits keeps its mark`() = runBlocking {
        storeMovie()

        report(600_000_000L) {
            // A later progress report lands while this one is under way, and fails.
            report(700_000_000L) { throw IOException("no server") }
        }

        assertEquals(700_000_000L, row().playbackPositionTicks)
        assertTrue(row().toBeSynced, message = "the newer change still has to reach the server")
    }

    @Test
    fun `a change that fails beside one that succeeds gets a sync, 1355`() = runBlocking {
        storeMovie()

        writeAndReport(
            RoomDownloadStore(database),
            syncRequester,
            account,
            movieId,
            change = { it.withFavorite(true) },
            part = UnsentPart.FAVORITE,
        ) {
            // The played mark finds the row marked, fails, and asks for nothing itself.
            writeAndReport(
                RoomDownloadStore(database),
                syncRequester,
                account,
                movieId,
                change = { it.markedPlayed(at = 1_000L) },
                part = UnsentPart.PROGRESS,
            ) {
                throw IOException("no server")
            }
            assertEquals(0, syncRequests)
        }

        assertTrue(row().toBeSynced)
        assertEquals(UnsentPart.EVERYTHING, row().unsentPart)
        assertEquals(1, syncRequests)
    }

    @Test
    fun `a cancelled report asks for a sync, and the cancellation goes through, 1355`() =
        runBlocking {
            storeMovie()
            val asked = CompletableDeferred<Unit>()
            var cancelled = false

            val call = launch {
                try {
                    report(600_000_000L) {
                        asked.complete(Unit)
                        awaitCancellation()
                    }
                } catch (e: CancellationException) {
                    cancelled = true
                    throw e
                }
            }
            asked.await()
            call.cancelAndJoin()

            assertTrue(cancelled, message = "the caller sees the cancellation")
            assertTrue(row().toBeSynced, message = "the change waits for the sync")
            assertEquals(1, syncRequests)
        }

    /**
     * Reports over [userData] in a coroutine of its own and waits for its end. Returns whether the
     * code that called [writeAndReport] saw a cancellation.
     */
    private suspend fun cancelledWhileReporting(
        userData: DownloadUserData,
        request: suspend () -> Unit,
    ): Boolean = coroutineScope {
        var cancelled = false
        launch {
            try {
                writeAndReport(
                    userData,
                    syncRequester,
                    account,
                    movieId,
                    change = { it.copy(positionTicks = 600_000_000L) },
                    report = request,
                )
            } catch (e: CancellationException) {
                cancelled = true
                throw e
            }
        }
            .join()
        cancelled
    }

    /** The page is left at this moment: the next suspension point throws, unless shielded. */
    private suspend fun leavePage(page: Job) {
        page.cancel()
        yield()
    }

    @Test
    fun `a failed report asks for a sync when the page is left during the mark, 1355`() =
        runBlocking {
            storeMovie()
            val store = RoomDownloadStore(database)
            lateinit var page: Job
            val userData =
                object : DownloadUserData by store {
                    override suspend fun markToBeSynced(
                        account: AccountKey,
                        itemId: ItemId,
                        part: UnsentPart,
                    ): Boolean {
                        leavePage(page)
                        return store.markToBeSynced(account, itemId, part)
                    }
                }

            val cancelled =
                cancelledWhileReporting(userData) {
                    page = currentCoroutineContext().job
                    throw IOException("no server")
                }

            assertTrue(cancelled, message = "the caller sees the cancellation")
            assertTrue(row().toBeSynced, message = "the change waits for the sync")
            assertEquals(1, syncRequests)
        }

    @Test
    fun `the mark comes off when the page is left during the clear, 1355`() = runBlocking {
        storeMovie()
        val store = RoomDownloadStore(database)
        lateinit var page: Job
        val userData =
            object : DownloadUserData by store {
                override suspend fun clearToBeSynced(
                    account: AccountKey,
                    itemId: ItemId,
                    written: PlayState,
                    part: UnsentPart,
                ): Boolean {
                    leavePage(page)
                    return store.clearToBeSynced(account, itemId, written, part)
                }
            }

        val cancelled = cancelledWhileReporting(userData) { page = currentCoroutineContext().job }

        assertTrue(cancelled, message = "the caller sees the cancellation")
        assertFalse(row().toBeSynced, message = "the server has the change")
        assertEquals(0, syncRequests)
    }

    @Test
    fun `a change that fails after another marked the row again is sent too, 1355`() = runBlocking {
        storeMovie()

        writeAndReport(
            RoomDownloadStore(database),
            syncRequester,
            account,
            movieId,
            change = { it.withFavorite(true) },
            part = UnsentPart.FAVORITE,
        ) {
            // A sync takes the mark off, and a progress report puts one on for its own part.
            database.setUserDataToBeSynced(userId, movieId, false, account.serverId)
            database.writeAndMarkToBeSynced(userId, movieId, UnsentPart.PROGRESS) {}
            throw IOException("no server")
        }

        assertTrue(row().toBeSynced)
        assertEquals(UnsentPart.EVERYTHING, row().unsentPart, message = "both changes are sent")
        assertEquals(1, syncRequests)
    }

    /** A change made on a copy of the server, which has the same user and item ids (#1418). */
    private suspend fun changeOnCopy(part: UnsentPart, change: (PlayState) -> PlayState) =
        RoomDownloadStore(database)
            .writeAndMarkToBeSynced(AccountKey(COPY.toServerId(), userId), movieId, part, change)

    private suspend fun progressHere(request: suspend () -> Unit) =
        writeAndReport(
            RoomDownloadStore(database),
            syncRequester,
            account,
            movieId,
            change = { it.copy(positionTicks = 600_000_000L) },
            part = UnsentPart.PROGRESS,
            report = request,
        )

    @Test
    fun `what a change took over from a copy is still sent when its report succeeds, 1418`() =
        runBlocking {
            storeMovie()
            changeOnCopy(UnsentPart.FAVORITE) { it.withFavorite(true) }

            assertTrue(progressHere {})

            assertTrue(row().toBeSynced, message = "the server did not get the favourite")
            assertTrue(row().favorite)
            assertEquals(account.serverId, row().markedOn)
            assertEquals(UnsentPart.EVERYTHING, row().unsentPart)
            assertEquals(1, syncRequests)
        }

    @Test
    fun `a played mark taken over with progress is still sent, 1418`() = runBlocking {
        storeMovie()
        changeOnCopy(UnsentPart.PROGRESS) { it.copy(played = true) }

        assertTrue(progressHere {})

        assertTrue(row().toBeSynced, message = "the report held the position alone")
        assertEquals(account.serverId, row().markedOn)
        assertEquals(1, syncRequests)
    }

    @Test
    fun `a change that took over a row and fails asks for a sync, 1418`() = runBlocking {
        storeMovie()
        changeOnCopy(UnsentPart.FAVORITE) { it.withFavorite(true) }

        assertFalse(progressHere { throw IOException("no server") })

        assertEquals(account.serverId, row().markedOn)
        assertEquals(1, syncRequests)
    }

    @Test
    fun `a late failure or cancellation leaves a row that a copy took over alone, 1418`() =
        runBlocking {
            for (end in listOf(IOException("no server"), CancellationException("page left"))) {
                storeMovie()

                runCatching {
                    progressHere {
                        changeOnCopy(UnsentPart.FAVORITE) { it.withFavorite(true) }
                        throw end
                    }
                }

                assertTrue(row().toBeSynced)
                assertEquals(COPY.toServerId(), row().markedOn, message = "$end")
                assertTrue(row().favorite)
            }
        }

    @Test
    fun `a late failure marks nothing for a server that was removed, 1418`() = runBlocking {
        storeMovie()

        progressHere {
            // The item is a download of a copy, so its row stays when this server goes.
            val movie = database.getMovie(movieId)
            database.deleteMovie(movieId)
            database.insertMovie(movie.copy(serverId = COPY.toServerId()))
            database.deleteServerWithUserData(account.serverId)
            throw IOException("no server")
        }

        assertFalse(row().toBeSynced)
        assertEquals(null, row().markedOn)
    }

    @Test
    fun `reports that overlap ask for one sync for each mark, 1355`() = runBlocking {
        storeMovie()

        report(100L) {
            // Each of these is under way while the first is, and reaches the server.
            for (position in 200L..210L) report(position)
        }
        // The row is still marked: later reports leave the sync that was asked for to it.
        for (position in 300L..310L) report(position)

        assertTrue(row().toBeSynced)
        assertEquals(1, syncRequests)
    }

    @Test
    fun `a row marked before keeps its mark when a later request succeeds`() = runBlocking {
        // An earlier change (say a favourite) is still waiting for the sync.
        storeMovie(toBeSynced = true)

        report(600_000_000L)

        assertTrue(row().toBeSynced, message = "the earlier change was not sent by this request")
    }

    @Test
    fun `a refresh from the server while the request waits leaves the change alone`() =
        runBlocking {
            storeMovie()

            report(600_000_000L) {
                val changed =
                    database.refreshUserDataFromServer(
                        userId = userId,
                        itemId = movieId,
                        played = true,
                        favorite = false,
                        playbackPositionTicks = 0L,
                        lastPlayedDate = 1_000L,
                    )
                assertEquals(0, changed, message = "the marked row is not refreshed")
                throw IOException("no server")
            }

            assertEquals(600_000_000L, row().playbackPositionTicks)
            assertFalse(row().played)
            assertTrue(row().toBeSynced)
        }

    @Test
    fun `an item that is not stored is only reported`() = runBlocking {
        val reached = report(600_000_000L, itemId = notStoredId) { throw IOException("no server") }

        assertFalse(reached)
        assertEquals(0, syncRequests, message = "nothing stored, nothing to sync")
        assertEquals(null, database.getUserData(notStoredId, userId))
    }

    private companion object {
        const val SERVER = "server"
        const val COPY = "server-b"
    }
}
