package dev.jdtech.jellyfin.viewmodels

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.lifecycle.viewModelScope
import androidx.room3.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import dev.jdtech.jellyfin.application.profiles.service.ProfileLock
import dev.jdtech.jellyfin.application.server.service.AddressFallback
import dev.jdtech.jellyfin.core.reachability.ServerReachability
import dev.jdtech.jellyfin.core.session.FakeServerSession
import dev.jdtech.jellyfin.database.RoomServerStore
import dev.jdtech.jellyfin.database.ServerDatabase
import dev.jdtech.jellyfin.di.AppPreferencesCurrentServerId
import dev.jdtech.jellyfin.di.AppPreferencesInterfaceSettings
import dev.jdtech.jellyfin.di.AppPreferencesSignedInUser
import dev.jdtech.jellyfin.domain.common.model.toServerId
import dev.jdtech.jellyfin.domain.common.model.toUserId
import dev.jdtech.jellyfin.domain.server.model.User
import dev.jdtech.jellyfin.models.ServerEntity
import dev.jdtech.jellyfin.settings.domain.AppPreferences
import dev.jdtech.jellyfin.testing.FakeNetworkSignals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.junit.jupiter.RobolectricExtension

/**
 * #1408: [MainState.currentUserId] is the current user in the database. The client keeps Alice's
 * login after her PIN is cancelled, and that must not count.
 */
@ExtendWith(RobolectricExtension::class)
@Config(sdk = [34], application = Application::class)
class MainStateCurrentUserTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val serverId = "server".toServerId()
    private val alice = user("11111111-1111-1111-1111-111111111111", "Alice")
    private val kid = user("22222222-2222-2222-2222-222222222222", "Kid")

    private val room =
        Room.inMemoryDatabaseBuilder(context, ServerDatabase::class.java)
            .setDriver(AndroidSQLiteDriver())
            .build()
    private val store = RoomServerStore(room.getServerDatabaseDao())
    private val preferences =
        AppPreferences(context.getSharedPreferences("main-state", Context.MODE_PRIVATE))
    private val session =
        FakeServerSession("http://127.0.0.1:8096", alice.accessToken, userId = alice.id)
    private val viewModel by lazy {
        val fallback =
            AddressFallback(
                active = session.active,
                serverWithAddresses = { error("not asked") },
                selection = { _, _ -> false },
                answersAs = { _, _ -> false },
                checkTimeoutMs = { 60_000 },
            )
        MainViewModel(
            currentServer = AppPreferencesCurrentServerId(preferences),
            interfaceSettings = AppPreferencesInterfaceSettings(preferences),
            signedInUser = AppPreferencesSignedInUser(preferences),
            storedServers = store,
            storedUsers = store,
            profileLock = ProfileLock(store, store, session.active),
            serverReachability =
                ServerReachability(FakeNetworkSignals(), session, preferences, fallback),
        )
    }

    private fun user(id: String, name: String) =
        User(id.toUserId(), name, serverId, accessToken = "token-$name")

    @AfterEach
    fun close() {
        viewModel.viewModelScope.cancel()
        room.close()
    }

    private fun waitFor(condition: () -> Boolean) {
        val until = System.currentTimeMillis() + 5_000
        while (!condition()) {
            check(System.currentTimeMillis() < until) { "Timed out at ${viewModel.state.value}" }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
    }

    @Test
    fun `the current user is the one in the database, not the one on the client`() {
        runBlocking {
            room
                .getServerDatabaseDao()
                .insertServer(
                    ServerEntity(serverId, "Server", null, currentUserId = alice.id),
                )
            store.insertUser(alice)
            store.insertUser(kid)
        }
        preferences.setCurrentServerId(serverId)
        waitFor { viewModel.state.value.currentUserId == alice.id }

        runBlocking { store.clearCurrentUser(serverId) }
        waitFor { viewModel.state.value.currentUserId == null }
        assertFalse(viewModel.state.value.hasCurrentUser)

        runBlocking { store.setCurrentUser(serverId, kid.id) }
        waitFor { viewModel.state.value.currentUserId == kid.id }
        assertEquals(alice.id, session.userId)
    }

    @Test
    fun `a server whose user signed in on a copy of it has no current user`() {
        // #1427: the setup screens show then, with the way to sign in.
        val copy = "copy".toServerId()
        runBlocking {
            val dao = room.getServerDatabaseDao()
            dao.insertServer(ServerEntity(serverId, "Server", null, currentUserId = alice.id))
            dao.insertServer(ServerEntity(copy, "Copy", null, currentUserId = alice.id))
            store.insertUser(alice)
        }
        preferences.setCurrentServerId(serverId)
        waitFor { viewModel.state.value.hasCurrentUser }

        runBlocking { store.insertUser(alice.copy(serverId = copy)) }
        waitFor { !viewModel.state.value.hasCurrentUser }

        preferences.setCurrentServerId(copy)
        waitFor { viewModel.state.value.currentUserId == alice.id }
    }
}
