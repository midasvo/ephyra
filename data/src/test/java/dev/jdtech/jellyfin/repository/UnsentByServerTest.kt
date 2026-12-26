package dev.jdtech.jellyfin.repository

import android.app.Application
import android.content.Context
import androidx.room3.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import dev.jdtech.jellyfin.application.catalog.service.MediaRepositoryImpl
import dev.jdtech.jellyfin.application.userdata.port.PendingUserData
import dev.jdtech.jellyfin.database.RoomDownloadStore
import dev.jdtech.jellyfin.database.RoomPendingUserDataStore
import dev.jdtech.jellyfin.database.ServerDatabase
import dev.jdtech.jellyfin.database.ServerDatabaseDao
import dev.jdtech.jellyfin.domain.common.model.toItemId
import dev.jdtech.jellyfin.domain.common.model.toServerId
import dev.jdtech.jellyfin.domain.common.model.toUserId
import dev.jdtech.jellyfin.domain.server.model.AccountKey
import dev.jdtech.jellyfin.domain.userdata.model.PlayState
import dev.jdtech.jellyfin.domain.userdata.model.UnsentPart
import dev.jdtech.jellyfin.models.MovieEntity
import dev.jdtech.jellyfin.models.ServerEntity
import dev.jdtech.jellyfin.models.UserDataEntity
import dev.jdtech.jellyfin.models.UserEntity
import dev.jdtech.jellyfin.testing.FakeContractLibrary
import dev.jdtech.jellyfin.testing.FakeResumeThresholdsStore
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.junit.jupiter.RobolectricExtension

/**
 * CE (#1418): two copies of one Jellyfin server share their user and item ids. A change made
 * offline on one goes to that one only.
 */
@ExtendWith(RobolectricExtension::class)
@Config(sdk = [34], application = Application::class)
class UnsentByServerTest {
    private val userId = "00000000-0000-0000-0000-000000000001".toUserId()
    private val movieId = "00000000-0000-0000-0000-000000000040".toItemId()
    private val onA = AccountKey("server".toServerId(), userId)
    private val onB = AccountKey("server-b".toServerId(), userId)

    private val context: Context = RuntimeEnvironment.getApplication()
    private val room =
        Room.inMemoryDatabaseBuilder(context, ServerDatabase::class.java)
            .setDriver(AndroidSQLiteDriver())
            .build()
    private val database: ServerDatabaseDao = room.getServerDatabaseDao()
    private val store = RoomPendingUserDataStore(database)

    private val server = UnansweredServer(userId, onA.serverId)

    private val repository: MediaRepositoryImpl by lazy {
        roomMediaRepository(
            context,
            server,
            database,
            currentServer = { onA.serverId },
            nextUpMaxDays = { 0 },
            resumeThresholds = FakeResumeThresholdsStore(),
        )
    }

    @AfterEach fun close() = room.close()

    private suspend fun storeMovie(account: AccountKey = onA) {
        database.insertMovie(
            MovieEntity(
                id = movieId,
                serverId = account.serverId,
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
    }

    private suspend fun storeSyncedRow() =
        database.insertUserData(
            UserDataEntity(
                userId = userId,
                itemId = movieId,
                played = false,
                favorite = false,
                playbackPositionTicks = 0L,
            ),
        )

    private suspend fun saveServer(account: AccountKey) =
        database.insertServer(
            ServerEntity(
                id = account.serverId,
                name = "Server",
                currentServerAddressId = null,
                currentUserId = account.userId,
            ),
        )

    /** Signs the user in on [account]'s server: there is one row per user id, so it moves there. */
    private suspend fun signIn(account: AccountKey) =
        database.insertUser(UserEntity(id = userId, name = "User", serverId = account.serverId))

    private suspend fun pendingItems(account: AccountKey) = store.pending(account).map { it.itemId }

    private suspend fun row() = database.getUserData(movieId, userId)

    /** Half watched and favourite on A, offline. */
    private suspend fun changeOnA() {
        storeMovie()
        storeSyncedRow()
        repository.markAsFavorite(movieId)
        repository.postPlaybackProgress(movieId, POSITION, isPaused = false, transcoded = false)
    }

    private fun assertChangeOfA(pending: List<PendingUserData>) {
        val row = pending.single()
        assertEquals(movieId, row.itemId)
        assertTrue(row.state.favorite)
        assertEquals(POSITION, row.state.positionTicks)
        assertEquals(UnsentPart.EVERYTHING, row.part)
    }

    @Test
    fun `a change made offline is pending for its own server only`() = runBlocking {
        changeOnA()

        assertEquals(emptyList(), pendingItems(onB))
        assertChangeOfA(store.pending(onA))
    }

    @Test
    fun `the change of a deleted download still goes to its own server only`() = runBlocking {
        changeOnA()
        database.deleteMovie(movieId)
        database.deleteSyncedUserData(movieId)

        assertEquals(emptyList(), pendingItems(onB))
        assertChangeOfA(store.pending(onA))
    }

    @Test
    fun `a change waits for its server when a copy takes the download over`() = runBlocking {
        changeOnA()
        database.deleteMovie(movieId)
        storeMovie(onB)
        RoomDownloadStore(database).storeUserDataOfDownload(userId, FROM_B)

        assertEquals(emptyList(), pendingItems(onB))
        assertChangeOfA(store.pending(onA))
    }

    @Test
    fun `a change on a copy takes over the one that waited, which its server never gets`() =
        runBlocking {
            // The known limit of one row per user and item.
            changeOnA()

            server.serverId = onB.serverId
            repository.markAsUnplayed(movieId)

            assertEquals(emptyList(), pendingItems(onA))
            val forB = store.pending(onB).single()
            assertEquals(UnsentPart.EVERYTHING, forB.part)
            assertTrue(forB.state.favorite)
            assertEquals(0L, forB.state.positionTicks)
            assertEquals(1, store.storeSynced(onB, forB, forB.state))
            assertEquals(emptyList(), pendingItems(onB))
        }

    @Test
    fun `a refresh or a push of a copy leaves a row that waits for the other alone`() =
        runBlocking {
            changeOnA()
            database.deleteMovie(movieId)
            storeMovie(onB)

            assertEquals(emptyList(), store.syncedItemIds(onB))
            assertEquals(0, store.refreshFromServer(onB, movieId, STATE_ON_B))

            assertChangeOfA(store.pending(onA))
        }

    @Test
    fun `an answer of a copy takes no mark of another server off`() = runBlocking {
        changeOnA()
        val sent = store.pending(onA).single()

        assertEquals(0, store.storeSynced(onB, sent, sent.state))
        store.dropToBeSynced(onB, movieId)
        val held = row()!!
        database.clearUserDataToBeSynced(
            userId,
            movieId,
            held.played,
            held.favorite,
            held.playbackPositionTicks,
            held.lastPlayedDate,
            held.unsentPart,
            onB.serverId,
        )

        assertChangeOfA(store.pending(onA))
    }

    @Test
    fun `a row marked before the server was kept goes to any server, as before`() = runBlocking {
        storeMovie()
        storeSyncedRow()
        database.markUserDataToBeSynced(userId, movieId)

        assertEquals(listOf(movieId), pendingItems(onB))
        assertEquals(listOf(movieId), pendingItems(onA))

        repository.markAsFavorite(movieId)

        assertEquals(emptyList(), pendingItems(onB))
        assertEquals(UnsentPart.EVERYTHING, store.pending(onA).single().part)
    }

    @Test
    fun `a change counts as waiting only while its user is signed in on its server`() =
        runBlocking {
            saveServer(onA)
            saveServer(onB)
            signIn(onA)
            changeOnA()
            assertTrue(store.hasUserDataToBeSynced())

            signIn(onB)
            assertFalse(store.hasUserDataToBeSynced(), message = "no sync can send it")

            signIn(onA)
            assertTrue(store.hasUserDataToBeSynced())
            assertChangeOfA(store.pending(onA))
        }

    @Test
    fun `removing a copy keeps what waits for the server that stays`() = runBlocking {
        saveServer(onA)
        saveServer(onB)
        signIn(onB)
        changeOnA()

        database.deleteServerWithUserData(onB.serverId)

        assertChangeOfA(store.pending(onA))
    }

    @Test
    fun `removing a server removes what waited for it`() = runBlocking {
        saveServer(onA)
        saveServer(onB)
        signIn(onB)
        changeOnA()

        database.deleteServerWithUserData(onA.serverId)

        assertNull(row())
    }

    @Test
    fun `removing a server keeps the row of the download of a copy, without the mark`() =
        runBlocking {
            saveServer(onA)
            saveServer(onB)
            signIn(onB)
            changeOnA()
            database.deleteMovie(movieId)
            storeMovie(onB)

            database.deleteServerWithUserData(onA.serverId)

            val kept = row()!!
            assertFalse(kept.toBeSynced)
            assertNull(kept.markedOn)
            assertEquals(UnsentPart.EVERYTHING, kept.unsentPart)
            assertEquals(POSITION, kept.playbackPositionTicks)
            assertEquals(emptyList(), pendingItems(onB))
            assertEquals(1, store.refreshFromServer(onB, movieId, STATE_ON_B))
            assertEquals(FROM_B_POSITION, row()?.playbackPositionTicks)
        }

    private companion object {
        const val POSITION = 600_000_000L
        const val FROM_B_POSITION = 42L
        val STATE_ON_B = PlayState(false, false, FROM_B_POSITION, null)
        val FROM_B =
            FakeContractLibrary.movieWithResume.copy(
                id = "00000000-0000-0000-0000-000000000040".toItemId(),
                playbackPositionTicks = FROM_B_POSITION,
            )
    }
}
