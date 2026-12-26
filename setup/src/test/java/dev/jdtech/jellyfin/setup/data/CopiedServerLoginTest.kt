package dev.jdtech.jellyfin.setup.data

import android.app.Application
import android.content.Context
import androidx.room3.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import dev.jdtech.jellyfin.application.downloads.port.ServerDownloads
import dev.jdtech.jellyfin.application.playback.service.LastReports
import dev.jdtech.jellyfin.application.profiles.service.ProfileLock
import dev.jdtech.jellyfin.core.server.ServerConnectors
import dev.jdtech.jellyfin.database.RoomServerStore
import dev.jdtech.jellyfin.database.ServerDatabase
import dev.jdtech.jellyfin.domain.common.model.ServerId
import dev.jdtech.jellyfin.domain.common.model.toServerId
import dev.jdtech.jellyfin.domain.common.model.toUserId
import dev.jdtech.jellyfin.domain.server.model.ServerInfo
import dev.jdtech.jellyfin.domain.server.model.ServerType
import dev.jdtech.jellyfin.domain.server.port.ActiveServer
import dev.jdtech.jellyfin.domain.server.port.ActiveServerHolder
import dev.jdtech.jellyfin.domain.server.port.AuthenticatedUser
import dev.jdtech.jellyfin.domain.server.port.ResolvedServer
import dev.jdtech.jellyfin.settings.domain.AppPreferences
import dev.jdtech.jellyfin.setup.presentation.users.UsersAction
import dev.jdtech.jellyfin.setup.presentation.users.UsersEvent
import dev.jdtech.jellyfin.setup.presentation.users.UsersViewModel
import java.util.Collections
import javax.inject.Provider
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.junit.jupiter.RobolectricExtension

/**
 * #1427: two copies of one server share their user ids, and Room has one row per user id. The same
 * user signs in on [A], then on its copy [B]. Every value that is ever put on the client is
 * recorded: none has the address of one server with the login of the other.
 */
@ExtendWith(RobolectricExtension::class)
@Config(sdk = [34], application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class CopiedServerLoginTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val room =
        Room.inMemoryDatabaseBuilder(context, ServerDatabase::class.java)
            .setDriver(AndroidSQLiteDriver())
            .build()
    private val store = RoomServerStore(room.getServerDatabaseDao())
    private val preferences =
        AppPreferences(context.getSharedPreferences("copied-server", Context.MODE_PRIVATE))
    private val active = ActiveServerHolder()
    private val seen: MutableList<ActiveServer> = Collections.synchronizedList(mutableListOf())
    private val watch = CoroutineScope(Dispatchers.Unconfined)

    private val connector =
        FakeServerConnector(
            onResolve = { address ->
                ResolvedServer(ServerInfo(serverAt(address), "Server", "12.0", null), address)
            },
        )
    private val repository =
        SetupRepositoryImpl(
            ServerConnectors(mapOf(ServerType.JELLYFIN to connector)),
            store,
            store,
            store,
            preferences,
            active,
            Provider { ServerDownloads.None },
            LastReports(),
        )

    private fun serverAt(address: String): ServerId = if (address == ADDRESS_A) A else B

    private fun tokenOf(server: ServerId): String = "token-${server.value}"

    /** Adds the server at [address], as the Add server screen does, and signs in there. */
    private suspend fun addAndSignIn(address: String) {
        preferences.setCurrentServerId(repository.addServer(address).id)
        signIn()
    }

    private suspend fun signIn() {
        val server = checkNotNull(active.value.serverId)
        connector.onLogin = { _, _ ->
            AuthenticatedUser(USER, "Alice", server, tokenOf(server), primaryImageTag = null)
        }
        assertTrue(repository.login("alice", "secret"))
    }

    @BeforeEach
    fun setUp() = runBlocking {
        // Unconfined: each value is recorded in the write that puts it on.
        watch.launch { active.flow.collect { seen += it } }
        addAndSignIn(ADDRESS_A)
        addAndSignIn(ADDRESS_B)
    }

    @AfterEach
    fun tearDown() {
        watch.cancel()
        room.close()
        for (value in seen.toList()) {
            val serverId = value.serverId ?: continue
            assertEquals(serverId, serverAt(checkNotNull(value.baseUrl)))
            if (value.accessToken != null) assertEquals(tokenOf(serverId), value.accessToken)
        }
    }

    private suspend fun assertStillSignedInOnB() {
        assertEquals(tokenOf(B), store.currentUser(B)?.accessToken)
    }

    @Test
    fun `switching to the first server signs nobody in there and keeps the login of the copy`() =
        runBlocking {
            repository.setCurrentServer(A)
            preferences.setCurrentServerId(A)

            assertEquals(ADDRESS_A, active.value.baseUrl)
            assertNull(active.value.accessToken)
            assertNull(active.value.userId)
            assertNull(repository.getCurrentUser())
            assertEquals(emptyList(), repository.getUsers(A))
            assertStillSignedInOnB()

            repository.setCurrentServer(B)
            assertEquals(tokenOf(B), active.value.accessToken)
        }

    @Test
    fun `adding the first server again signs nobody in there`() = runBlocking {
        repository.addServer(ADDRESS_A)

        assertNull(active.value.accessToken)
        assertStillSignedInOnB()
    }

    @Test
    fun `picking the user of the copy halfway a switch leaves the client signed out`() =
        runBlocking {
            // The client is on A already; the preference still names B.
            repository.setCurrentServer(A)

            assertFalse(repository.setCurrentUser(USER))

            assertEquals(A, active.value.serverId)
            assertNull(active.value.accessToken)
            assertStillSignedInOnB()
        }

    @Test
    fun `the user of the copy cannot be picked on the first server`() = runBlocking {
        repository.setCurrentServer(A)
        preferences.setCurrentServerId(A)

        assertFalse(repository.setCurrentUser(USER))

        assertNull(active.value.accessToken)
        assertNull(repository.getCurrentUser())
        assertStillSignedInOnB()
    }

    /** #1437: the Users screen of [A] still lists the user when their row moves to the copy. */
    @Test
    fun `choosing a user whose login moved to the copy opens nothing`() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        try {
            repository.setCurrentServer(A)
            preferences.setCurrentServerId(A)
            signIn()
            val viewModel = UsersViewModel(repository, ProfileLock(store, store, active))
            val events = mutableListOf<UsersEvent>()
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                viewModel.events.toList(events)
            }
            viewModel.loadUsers()
            assertEquals(
                listOf(USER),
                viewModel.state.first { it.users.isNotEmpty() }.users.map { it.id },
            )
            store.insertUser(
                checkNotNull(store.user(USER)).copy(serverId = B, accessToken = tokenOf(B)),
            )

            viewModel.onAction(UsersAction.OnUserClick(USER))

            // The list is read again, without the user.
            viewModel.state.first { it.users.isEmpty() }
            assertEquals(emptyList(), events)
            assertEquals(tokenOf(A), active.value.accessToken)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun `signing in on the first server again moves the login back`() = runBlocking {
        repository.setCurrentServer(A)
        preferences.setCurrentServerId(A)

        signIn()

        // The limit of one row per user id: the two take turns.
        assertEquals(tokenOf(A), active.value.accessToken)
        assertEquals(tokenOf(A), store.currentUser(A)?.accessToken)
        assertNull(store.currentUser(B))
        repository.setCurrentServer(B)
        assertNull(active.value.accessToken)
    }

    private companion object {
        val A = "a".toServerId()
        val B = "b".toServerId()
        const val ADDRESS_A = "http://a:8096"
        const val ADDRESS_B = "http://b:8096"
        val USER = "00000000-0000-0000-0000-00000000000a".toUserId()
    }
}
