package dev.jdtech.jellyfin.setup.data

import android.app.Application
import android.content.Context
import dev.jdtech.jellyfin.application.downloads.port.ServerDownloads
import dev.jdtech.jellyfin.application.playback.service.LastReports
import dev.jdtech.jellyfin.application.profiles.port.UserLocks
import dev.jdtech.jellyfin.application.profiles.service.ProfileLock
import dev.jdtech.jellyfin.application.server.port.ServerAddresses
import dev.jdtech.jellyfin.application.server.port.StoredServers
import dev.jdtech.jellyfin.application.server.port.StoredUsers
import dev.jdtech.jellyfin.core.server.ServerConnectors
import dev.jdtech.jellyfin.domain.common.model.ServerAddressId
import dev.jdtech.jellyfin.domain.common.model.ServerId
import dev.jdtech.jellyfin.domain.common.model.UserId
import dev.jdtech.jellyfin.domain.common.model.toServerId
import dev.jdtech.jellyfin.domain.common.model.toUserId
import dev.jdtech.jellyfin.domain.server.model.Server
import dev.jdtech.jellyfin.domain.server.model.ServerAddress
import dev.jdtech.jellyfin.domain.server.model.ServerType
import dev.jdtech.jellyfin.domain.server.model.ServerWithAddressAndUser
import dev.jdtech.jellyfin.domain.server.model.User
import dev.jdtech.jellyfin.domain.server.port.AuthenticatedUser
import dev.jdtech.jellyfin.settings.domain.AppPreferences
import dev.jdtech.jellyfin.testing.FakeRoles
import dev.jdtech.jellyfin.testing.asServerId
import dev.jdtech.jellyfin.testing.asUserId
import dev.jdtech.jellyfin.testing.kotlinName
import java.util.UUID
import javax.inject.Provider
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.junit.jupiter.RobolectricExtension

/**
 * #1384: leaving a locked profile locks it, whichever way the real [SetupRepositoryImpl] puts
 * another user on or signs the user out. Alice has a PIN and her profile is open.
 */
@ExtendWith(RobolectricExtension::class)
@Config(sdk = [34], application = Application::class)
class LeavingLocksProfileTest {
    private val serverA = "a".toServerId()
    private val serverB = "b".toServerId()
    private val alice = user("alice", serverA)
    private val bob = user("bob", serverA)
    private val carol = user("carol", serverB)

    private val users = mutableMapOf(alice.id to alice, carol.id to carol)
    private val servers =
        mutableMapOf(
            serverA to Server(serverA, "Server a", null, alice.id),
            serverB to Server(serverB, "Server b", null, carol.id),
        )

    private val database =
        FakeRoles(
            StoredServers::class,
            ServerAddresses::class,
            StoredUsers::class,
            UserLocks::class,
        ) { _, method, args ->
            when (method.kotlinName) {
                "server" -> servers[args[0].asServerId()]
                "serverWithAddressAndUser" -> {
                    val server = servers.getValue(args[0].asServerId())
                    ServerWithAddressAndUser(
                        server,
                        ServerAddress(ServerAddressId.random(), server.id, "https://example"),
                        server.currentUserId?.let { users[it] },
                    )
                }
                "deleteServer" -> {
                    val id = args[0].asServerId()
                    servers.remove(id)
                    users.values.removeAll { it.serverId == id }
                    Unit
                }
                "user" -> users[args[0].asUserId()]
                "users" -> users.values.filter { it.serverId == args[0].asServerId() }
                "insertUser" -> {
                    val user = args[0] as User
                    users[user.id] = user
                    Unit
                }
                "deleteUser" -> {
                    users.remove(args[0].asUserId())
                    Unit
                }
                "setCurrentUser" -> setCurrentInRoom(args[0].asServerId(), args[1].asUserId())
                "clearCurrentUser" -> setCurrentInRoom(args[0].asServerId(), null)
                "setUserPin" -> {
                    users.computeIfPresent(args[0].asUserId()) { _, user ->
                        user.copy(pinHash = args[1] as String?, pinSalt = args[2] as String?)
                    }
                    Unit
                }
                "toString" -> "FakeServerStore"
                else -> throw UnsupportedOperationException(method.kotlinName)
            }
        }

    private fun setCurrentInRoom(serverId: ServerId, userId: UserId?) {
        servers.computeIfPresent(serverId) { _, server -> server.copy(currentUserId = userId) }
    }

    private val connector = FakeServerConnector().apply { onEndSession = { true } }
    private val session =
        RecordingServerSession("https://example", alice.accessToken, alice.id, serverA)
    private val lock by lazy { ProfileLock(database.role(), database.role(), session.active) }
    private val preferences by lazy {
        val context: Context = RuntimeEnvironment.getApplication()
        AppPreferences(context.getSharedPreferences("leaving", Context.MODE_PRIVATE)).also {
            it.setCurrentServerId(serverA)
        }
    }
    private val repository by lazy {
        SetupRepositoryImpl(
            ServerConnectors(mapOf(ServerType.JELLYFIN to connector)),
            database.role(),
            database.role(),
            database.role(),
            preferences,
            session.active,
            Provider { ServerDownloads.None },
            LastReports(),
        )
    }

    private fun user(name: String, serverId: ServerId) =
        User(UUID.randomUUID().toString().toUserId(), name, serverId, accessToken = "token-$name")

    private fun User.authenticated() =
        AuthenticatedUser(id, name, serverId, accessToken!!, primaryImageTag = null)

    @BeforeEach
    fun setUp() = runBlocking {
        lock.setPin(alice.id, "1234")
        assertFalse(lock.needsPinToSwitch(alice.id))
    }

    private suspend fun assertBobIsOnAndAliceLocked() {
        assertEquals(bob.id, session.userId)
        assertTrue(lock.needsPinToSwitch(alice.id))
        assertFalse(lock.needsPinToSwitch(bob.id))
        assertFalse(lock.isLocked(users[bob.id]))
    }

    @Test
    fun `a password login as a new user`() = runBlocking {
        connector.onLogin = { _, _ -> bob.authenticated() }

        assertTrue(repository.login("bob", "secret"))

        assertBobIsOnAndAliceLocked()
    }

    @Test
    fun `a Quick Connect login as a new user`() = runBlocking {
        connector.onLoginWithQuickConnect = { bob.authenticated() }

        assertTrue(repository.loginWithSecret("secret"))

        assertBobIsOnAndAliceLocked()
    }

    @Test
    fun `the new user can set a PIN and stays in`() = runBlocking {
        connector.onLogin = { _, _ -> bob.authenticated() }
        repository.login("bob", "secret")

        lock.setPin(bob.id, "4321")

        assertBobIsOnAndAliceLocked()
    }

    @Test
    fun `a login that lost leaves the lock as it was`() = runBlocking {
        connector.onLoginWithQuickConnect = { alice.authenticated() }
        connector.onLogin = { _, _ ->
            // Alice is picked again while the server answers: she stays, in the same turn.
            repository.setCurrentUser(alice.id)
            bob.authenticated()
        }

        assertFalse(repository.login("bob", "secret"))

        assertEquals(alice.id, session.userId)
        assertFalse(lock.needsPinToSwitch(alice.id))
        assertFalse(lock.isLocked(users[alice.id]))
    }

    @Test
    fun `a login that fails leaves the lock as it was`() = runBlocking {
        connector.onLogin = { _, _ -> throw IllegalStateException("wrong password") }

        assertTrue(runCatching { repository.login("bob", "wrong") }.isFailure)

        assertFalse(lock.needsPinToSwitch(alice.id))
        assertFalse(lock.isLocked(users[alice.id]))
    }

    @Test
    fun `an ordinary switch there and back`() = runBlocking {
        users[bob.id] = bob
        lock.unlock(bob.id)
        repository.setCurrentUser(bob.id)

        assertBobIsOnAndAliceLocked()

        lock.unlock(alice.id)
        repository.setCurrentUser(alice.id)
        assertFalse(lock.isLocked(users[alice.id]))
        assertFalse(lock.needsPinToSwitch(alice.id))
    }

    @Test
    fun `cancelling the start lock keeps the profile closed and its login on the client`() =
        runBlocking {
            val restarted = ProfileLock(database.role(), database.role(), session.active)
            assertTrue(restarted.isLocked(users[alice.id]))

            repository.clearCurrentUser()

            assertNull(servers.getValue(serverA).currentUserId)
            assertEquals(alice.accessToken, session.accessToken)
            assertTrue(restarted.needsPinToSwitch(alice.id))
        }

    @Test
    fun `removing the current user leaves nobody unlocked`() = runBlocking {
        val locked = users.getValue(alice.id)

        repository.deleteUser(alice.id)

        assertNull(session.userId)
        // Her row is gone; with it put back, only the turn that ended can lock her.
        users[alice.id] = locked
        assertTrue(lock.needsPinToSwitch(alice.id))
    }

    @Test
    fun `another server and back`() = runBlocking {
        repository.setCurrentServer(serverB)
        assertTrue(lock.needsPinToSwitch(alice.id))
        assertFalse(lock.isLocked(users[carol.id]))

        repository.setCurrentServer(serverA)

        assertTrue(lock.isLocked(users[alice.id]))
        // Picking the server that is already on is not leaving.
        lock.unlock(alice.id)
        repository.setCurrentServer(serverA)
        assertFalse(lock.isLocked(users[alice.id]))
    }

    @Test
    fun `removing the server`() = runBlocking {
        lock.setPin(carol.id, "4321")
        lock.unlock(alice.id)

        repository.deleteServer(serverA)

        assertNull(session.userId)
        assertTrue(lock.needsPinToSwitch(carol.id))
        repository.setCurrentServer(serverB)
        assertTrue(lock.isLocked(users[carol.id]))
    }
}
