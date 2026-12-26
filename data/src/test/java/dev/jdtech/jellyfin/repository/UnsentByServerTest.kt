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
        RoomDownloadStore(database).storeUserDataOfDownload(onB, FROM_B)

        // The download of B shows what B sent, and nothing of A goes there.
        assertEquals(emptyList(), pendingItems(onB))
        assertEquals(FROM_B_POSITION, row()!!.playbackPositionTicks)
        assertFalse(row()!!.toBeSynced)
        assertChangeOfA(store.pending(onA))
    }

    @Test
    fun `a new download keeps the change that waits for its own server`() = runBlocking {
        changeOnA()

        RoomDownloadStore(database).storeUserDataOfDownload(onA, FROM_B)

        assertChangeOfA(store.pending(onA))
    }

    @Test
    fun `changes of one item on two servers each go to their own`() = runBlocking {
        changeOnA()

        server.serverId = onB.serverId
        repository.markAsUnplayed(movieId)

        val onlyB = store.pending(onB).single()
        assertEquals(UnsentPart.PROGRESS, onlyB.part)
        assertEquals(0L, onlyB.state.positionTicks)
        assertEquals(1, store.storeSynced(onB, onlyB, onlyB.state))
        store.deleteIfOrphaned(onB, movieId)
        assertEquals(emptyList(), pendingItems(onB))
        assertChangeOfA(store.pending(onA))
    }

    @Test
    fun `a later change on the first server is added to what waits for it`() = runBlocking {
        changeOnA()
        server.serverId = onB.serverId
        repository.unmarkAsFavorite(movieId)

        server.serverId = onA.serverId
        repository.postPlaybackProgress(movieId, POSITION * 2, isPaused = false, transcoded = false)

        val again = store.pending(onA).single()
        assertTrue(again.state.favorite)
        assertEquals(POSITION * 2, again.state.positionTicks)
        val waiting = store.pending(onB).single()
        assertEquals(UnsentPart.FAVORITE, waiting.part)
        assertFalse(waiting.state.favorite)
    }

    @Test
    fun `a refresh from a copy keeps the change that waits for the other`() = runBlocking {
        changeOnA()
        database.deleteMovie(movieId)
        storeMovie(onB)

        assertEquals(listOf(movieId), store.syncedItemIds(onB))
        assertEquals(1, store.refreshFromServer(onB, movieId, STATE_ON_B))

        assertEquals(FROM_B_POSITION, row()!!.playbackPositionTicks)
        assertChangeOfA(store.pending(onA))
        assertEquals(0, store.refreshFromServer(onA, movieId, STATE_ON_B))
        assertChangeOfA(store.pending(onA))
    }

    @Test
    fun `a push of a copy leaves the marked row of the other's download alone`() = runBlocking {
        changeOnA()

        assertEquals(0, store.refreshFromServer(onB, movieId, STATE_ON_B))

        assertEquals(POSITION, row()!!.playbackPositionTicks)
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
    fun `a change counts as waiting once its user is signed in on its server`() = runBlocking {
        saveServer(onA)
        saveServer(onB)
        signIn(onA)
        changeOnA()
        assertTrue(store.hasUserDataToBeSynced())

        signIn(onB)
        assertFalse(store.hasUserDataToBeSynced(), message = "no sync can send it")
        server.serverId = onB.serverId
        repository.markAsUnplayed(movieId)
        assertTrue(store.hasUserDataToBeSynced())

        signIn(onA)
        assertTrue(store.hasUserDataToBeSynced(), message = "kept beside the row of B")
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
        assertFalse(row()!!.toBeSynced)
        assertEquals(emptyList(), pendingItems(onA))

        // The same with the change kept beside the row.
        repository.markAsFavorite(movieId)
        server.serverId = onB.serverId
        repository.markAsUnplayed(movieId)
        database.deleteServerWithUserData(onA.serverId)
        assertEquals(emptyList(), pendingItems(onA))
        assertEquals(listOf(movieId), pendingItems(onB))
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
