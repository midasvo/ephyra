package dev.jdtech.jellyfin.core.session

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.room3.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import dev.jdtech.jellyfin.application.profiles.service.ProfileLock
import dev.jdtech.jellyfin.core.server.CurrentServerSession
import dev.jdtech.jellyfin.core.server.ServerConnectors
import dev.jdtech.jellyfin.database.RoomServerStore
import dev.jdtech.jellyfin.database.ServerDatabase
import dev.jdtech.jellyfin.database.ServerDatabaseDao
import dev.jdtech.jellyfin.domain.common.model.ServerId
import dev.jdtech.jellyfin.domain.common.model.UserId
import dev.jdtech.jellyfin.domain.common.model.asString
import dev.jdtech.jellyfin.domain.common.model.toServerAddressId
import dev.jdtech.jellyfin.domain.common.model.toServerId
import dev.jdtech.jellyfin.domain.common.model.toUserId
import dev.jdtech.jellyfin.domain.server.model.ServerCapabilities
import dev.jdtech.jellyfin.domain.server.model.ServerException
import dev.jdtech.jellyfin.domain.server.model.ServerType
import dev.jdtech.jellyfin.domain.server.port.ActiveServer
import dev.jdtech.jellyfin.domain.server.port.ServerConnector
import dev.jdtech.jellyfin.domain.server.port.ServerSession
import dev.jdtech.jellyfin.models.ServerAddressEntity
import dev.jdtech.jellyfin.models.ServerEntity
import dev.jdtech.jellyfin.models.UserEntity
import dev.jdtech.jellyfin.settings.domain.AppPreferences
import dev.jdtech.jellyfin.testing.FakeServerConnector
import java.time.Duration
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.junit.jupiter.RobolectricExtension
import org.robolectric.shadows.ShadowSystemClock
import org.robolectric.shadows.ShadowToast
import timber.log.Timber

/**
 * #763: what [ServerSessionKeeper] decides after a 401, now that it asks its [ServerSession]
 * session instead of the SDK client: only a refused token that is still the current one is checked,
 * at most once a minute after it was found valid, and only "not valid" signs the user out, never a
 * failed check; the sign-out only happens while the token is still the current one in Room and on
 * the client.
 */
@ExtendWith(RobolectricExtension::class)
@Config(sdk = [34], application = Application::class)
class ServerSessionKeeperTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val room =
        Room.inMemoryDatabaseBuilder(context, ServerDatabase::class.java)
            .setDriver(AndroidSQLiteDriver())
            .build()
    private val database: ServerDatabaseDao = room.getServerDatabaseDao()
    private val preferences =
        AppPreferences(context.getSharedPreferences("session-keeper", Context.MODE_PRIVATE))
    private val session = FakeServerSession(ADDRESS, TOKEN, USER_ID)
    private var capabilities = ServerCapabilities.ALL
    private var readCapabilities: () -> ServerCapabilities = { capabilities }

    /**
     * Whether the saved server answers at the address asked (#1349), null for not known (#1360),
     * and what was asked.
     */
    private var savedServerAnswers: suspend () -> Boolean? = { true }
    private val idChecks = mutableListOf<Pair<String, String>>()
    private val connector =
        object : ServerConnector by FakeServerConnector() {
            override suspend fun answersAt(
                address: String,
                serverId: ServerId,
            ): Boolean? {
                idChecks += address to serverId.asString()
                return savedServerAnswers()
            }
        }
    private val keeper = keeperOver(session)

    private fun keeperOver(serverSession: ServerSession) =
        ServerSessionKeeper(
            context,
            serverSession,
            preferences,
            RoomServerStore(database),
            RoomServerStore(database),
            { readCapabilities() },
            session.active,
            ServerConnectors(mapOf(ServerType.JELLYFIN to connector)),
        )

    /**
     * Runs [ServerSessionKeeper.onUnauthorized] off the main thread, as the keeper's scope does,
     * while the main looper runs the toast. Returns what it threw.
     */
    private fun unauthorized(token: String): Throwable? {
        val run = CoroutineScope(Dispatchers.IO).async { keeper.onUnauthorized(token) }
        val until = System.currentTimeMillis() + 5_000
        while (!run.isCompleted) {
            check(System.currentTimeMillis() < until) { "onUnauthorized did not end" }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
        shadowOf(Looper.getMainLooper()).idle()
        return run.getCompletionExceptionOrNull()
    }

    @BeforeEach
    fun setUp() = runBlocking {
        // The clock of a device that has been on for a while: the first check is not held back.
        ShadowSystemClock.advanceBy(Duration.ofMinutes(5))
        preferences.setValue(preferences.currentServer, SERVER)
        database.insertServer(
            ServerEntity(
                id = SERVER.toServerId(),
                name = "Home",
                currentServerAddressId = ADDRESS_ID,
                currentUserId = USER_ID,
            ),
        )
        database.insertServerAddress(ServerAddressEntity(ADDRESS_ID, SERVER.toServerId(), ADDRESS))
        database.insertUser(
            UserEntity(
                id = USER_ID,
                name = "User",
                serverId = SERVER.toServerId(),
                accessToken = TOKEN,
            ),
        )
    }

    @AfterEach fun tearDown() = room.close()

    private suspend fun assertSignedIn() {
        assertNotNull(database.getServerCurrentUser(SERVER.toServerId()))
        assertTrue(session.uses.isEmpty())
        assertEquals(TOKEN, session.accessToken)
        shadowOf(Looper.getMainLooper()).idle()
        assertNull(ShadowToast.getLatestToast())
    }

    @Test
    fun `a revoked current token signs the user out, keeping the address`() = runBlocking {
        session.tokenCheck = { false }

        unauthorized(TOKEN)

        assertEquals(1, session.tokenChecks)
        assertNull(database.getServerCurrentUser(SERVER.toServerId()))
        assertNull(database.getUser(USER_ID))
        assertEquals(listOf(FakeServerSession.Use(ADDRESS, null, null)), session.uses)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(
            "Home signed you out. Sign in again to continue.",
            ShadowToast.getTextOfLatestToast(),
        )
    }

    @Test
    fun `a 401 keeps the login of the same user on a copy of the server`() = runBlocking {
        // #1427: the user signed in on the copy, which took the one row their id has. The client
        // still has that login, as it did when a server's user was read by the id alone.
        val copy = "copy".toServerId()
        database.insertServer(
            ServerEntity(
                id = copy,
                name = "Copy",
                currentServerAddressId = null,
                currentUserId = USER_ID,
            ),
        )
        val onCopy = UserEntity(id = USER_ID, name = "User", serverId = copy, accessToken = TOKEN)
        database.insertUser(onCopy)
        session.tokenCheck = { false }

        unauthorized(TOKEN)

        assertEquals(onCopy, database.getUser(USER_ID))
        assertEquals(USER_ID, database.getServer(copy)?.currentUserId)
    }

    @Test
    fun `a 401 from another server at the address signs nobody out and sends it no token`() =
        runBlocking {
            // #1349: the same LAN address in another network, a reinstalled server, a proxy.
            session.tokenCheck = { false }
            savedServerAnswers = { false }

            unauthorized(TOKEN)

            assertEquals(listOf(ADDRESS to SERVER), idChecks)
            assertEquals(0, session.tokenChecks, "the token is not sent for a check")
            assertSignedIn()

            // Not counted as confirmed: back on the saved server, the next 401 is checked.
            savedServerAnswers = { true }
            unauthorized(TOKEN)
            assertEquals(1, session.tokenChecks)
            assertNull(database.getServerCurrentUser(SERVER.toServerId()))
        }

    @Test
    fun `a 401 signs nobody out when it is not known who is at the address`() = runBlocking {
        // #1360: a slow server, a redirect or an error status.
        session.tokenCheck = { false }
        savedServerAnswers = { null }

        unauthorized(TOKEN)

        assertEquals(listOf(ADDRESS to SERVER), idChecks)
        assertEquals(0, session.tokenChecks, "the token is not sent for a check")
        assertSignedIn()
    }

    @Test
    fun `an id check that fails signs nobody out`() = runBlocking {
        session.tokenCheck = { false }
        savedServerAnswers = { throw ServerException.Unreachable() }

        unauthorized(TOKEN)

        assertEquals(0, session.tokenChecks)
        assertSignedIn()
    }

    @Test
    fun `no sign-out when the address changed while the server was asked`() = runBlocking {
        session.tokenCheck = {
            session.active.onSameServer { it.copy(baseUrl = "http://elsewhere:8096") }
            false
        }

        unauthorized(TOKEN)

        assertNotNull(database.getServerCurrentUser(SERVER.toServerId()))
        assertEquals(TOKEN, session.accessToken)
    }

    @Test
    fun `a refused token that is no longer the current one is not checked`() = runBlocking {
        session.tokenCheck = { false }

        unauthorized("old-token")

        assertEquals(0, session.tokenChecks)
        assertSignedIn()
    }

    @Test
    fun `a valid token is not checked again within a minute`() = runBlocking {
        unauthorized(TOKEN)
        assertEquals(1, session.tokenChecks)

        ShadowSystemClock.advanceBy(Duration.ofSeconds(59))
        unauthorized(TOKEN)
        assertEquals(1, session.tokenChecks)

        ShadowSystemClock.advanceBy(Duration.ofSeconds(1))
        session.tokenCheck = { false }
        unauthorized(TOKEN)
        assertEquals(2, session.tokenChecks)
        assertNull(database.getServerCurrentUser(SERVER.toServerId()))
    }

    @Test
    fun `a check that cannot say signs nobody out, and counts as confirmed`() = runBlocking {
        // As before: offline or a server error is "not revoked", which holds the next check back.
        session.tokenCheck = { throw ServerException.Unreachable() }

        unauthorized(TOKEN)
        assertEquals(1, session.tokenChecks)
        assertSignedIn()

        session.tokenCheck = { throw ServerException.HttpStatus(500) }
        unauthorized(TOKEN)
        assertEquals(1, session.tokenChecks)

        ShadowSystemClock.advanceBy(Duration.ofMinutes(1))
        unauthorized(TOKEN)
        assertEquals(2, session.tokenChecks)
        assertSignedIn()
    }

    @Test
    fun `any other failure of the check signs nobody out either`() = runBlocking {
        session.tokenCheck = { throw IllegalStateException("Expected BEGIN_OBJECT") }

        unauthorized(TOKEN)

        assertSignedIn()
    }

    @Test
    fun `no sign-out when Room has another current user meanwhile`() = runBlocking {
        val other = "00000000-0000-0000-0000-000000000002".toUserId()
        database.insertUser(
            UserEntity(
                id = other,
                name = "Other",
                serverId = SERVER.toServerId(),
                accessToken = "other-token",
            ),
        )
        database.updateServerCurrentUser(SERVER.toServerId(), other)
        session.tokenCheck = { false }

        unauthorized(TOKEN)

        assertEquals(1, session.tokenChecks)
        assertEquals(other, database.getServerCurrentUser(SERVER.toServerId())?.id)
        assertNotNull(database.getUser(USER_ID))
        assertTrue(session.uses.isEmpty())
    }

    @Test
    fun `no sign-out when the client has another token meanwhile`() = runBlocking {
        session.tokenCheck = {
            // A profile switch while the server was asked.
            session.accessToken = "other-token"
            false
        }

        unauthorized(TOKEN)

        assertEquals(1, session.tokenChecks)
        assertNotNull(database.getServerCurrentUser(SERVER.toServerId()))
        assertTrue(session.uses.isEmpty())
        shadowOf(Looper.getMainLooper()).idle()
        assertNull(ShadowToast.getLatestToast())
    }

    @Test
    fun `no sign-out without a current server`() = runBlocking {
        preferences.setValue(preferences.currentServer, null)
        session.tokenCheck = { false }

        unauthorized(TOKEN)

        assertNotNull(database.getServerCurrentUser(SERVER.toServerId()))
        assertTrue(session.uses.isEmpty())
    }

    @Test
    fun `#1384 a sign-out ends the unlock of the profile`() {
        val store = RoomServerStore(database)
        val lock = ProfileLock(store, store, session.active)
        val locked = runBlocking {
            lock.setPin(USER_ID, "1234")
            assertFalse(lock.needsPinToSwitch(USER_ID))
            database.getUser(USER_ID)!!
        }
        session.tokenCheck = { false }

        assertNull(unauthorized(TOKEN))

        runBlocking {
            assertNull(database.getUser(USER_ID))
            // With the row and its PIN put back, only the turn that ended can lock the profile.
            database.insertUser(locked)
            assertTrue(lock.needsPinToSwitch(USER_ID))
        }
    }

    @Test
    fun `cancellation is not swallowed`() {
        session.tokenCheck = { throw CancellationException("scope gone") }

        assertIs<CancellationException>(unauthorized(TOKEN))
        runBlocking { assertSignedIn() }
    }

    @Test
    fun `start follows the tokens the session reports as refused`() = runBlocking {
        session.tokenCheck = { false }
        keeper.start()

        val until = System.currentTimeMillis() + 5_000
        // Until the sign-out is through: the current user is cleared before the session is told,
        // so an empty current user alone does not mean the session was switched yet.
        while (session.uses.isEmpty()) {
            check(System.currentTimeMillis() < until) { "Not signed out" }
            // Again until the keeper's collector, which starts on its own scope, is there.
            if (database.getServerCurrentUser(SERVER.toServerId()) != null) {
                session.unauthorized.tryEmit(TOKEN)
            }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        assertNull(database.getServerCurrentUser(SERVER.toServerId()))
        assertEquals(listOf(FakeServerSession.Use(ADDRESS, null, null)), session.uses)
    }

    @Test
    fun `the socket is kept open while the app is in the foreground`() {
        val process = ProcessLifecycleOwner.get().lifecycle as LifecycleRegistry
        keeper.start()
        assertEquals(0, session.keepingAlive.get())

        process.currentState = Lifecycle.State.STARTED
        waitFor { session.keepingAlive.get() == 1 }

        process.currentState = Lifecycle.State.CREATED
        waitFor { session.keepingAlive.get() == 0 }
    }

    @Test
    fun `#769 a server without the session socket gets none in the foreground`() {
        capabilities = ServerCapabilities.ALL.copy(sessionSocket = false)
        val process = ProcessLifecycleOwner.get().lifecycle as LifecycleRegistry
        keeper.start()

        process.currentState = Lifecycle.State.STARTED
        // Long enough for a socket to have been opened, as in the test above.
        Thread.sleep(300)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(0, session.keepingAlive.get())

        // The next return to the foreground asks again: a server that has it gets it.
        process.currentState = Lifecycle.State.CREATED
        capabilities = ServerCapabilities.ALL
        process.currentState = Lifecycle.State.STARTED
        waitFor { session.keepingAlive.get() == 1 }

        process.currentState = Lifecycle.State.CREATED
        waitFor { session.keepingAlive.get() == 0 }
    }

    @Test
    fun `#1366 a switch in the foreground opens and closes the socket by what the server has`() {
        capabilities = ServerCapabilities.ALL.copy(sessionSocket = false)
        val process = ProcessLifecycleOwner.get().lifecycle as LifecycleRegistry
        keeper.start()
        process.currentState = Lifecycle.State.STARTED
        Thread.sleep(300)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(0, session.keepAliveCalls.get())

        capabilities = ServerCapabilities.ALL
        session.active.switchTo(ActiveServer(type = "jellyfin", baseUrl = ADDRESS))
        waitFor { session.keepingAlive.get() == 1 }

        capabilities = ServerCapabilities.ALL.copy(sessionSocket = false)
        session.active.switchTo(ActiveServer(type = "emby", baseUrl = ADDRESS))
        waitFor { session.keepingAlive.get() == 0 }

        process.currentState = Lifecycle.State.CREATED
    }

    @Test
    fun `#1366 a change of address, user or server that keeps the socket collects it once`() {
        val process = ProcessLifecycleOwner.get().lifecycle as LifecycleRegistry
        keeper.start()
        process.currentState = Lifecycle.State.STARTED
        waitFor { session.keepingAlive.get() == 1 }

        session.use("http://127.0.0.1:8097", "token-2", null)
        session.active.switchTo(ActiveServer(type = "jellyfin", serverId = "other".toServerId()))
        Thread.sleep(300)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, session.keepingAlive.get())
        assertEquals(1, session.keepAliveCalls.get())

        process.currentState = Lifecycle.State.CREATED
        waitFor { session.keepingAlive.get() == 0 }
    }

    @Test
    fun `#1366 after the socket failed, a switch of server opens the new server's`() {
        val emby = FakeServerSession()
        val sessions = mapOf(ServerType.JELLYFIN to session, ServerType.EMBY to emby)
        session.keepAliveFailure = ServerException.Unreachable()
        val process = ProcessLifecycleOwner.get().lifecycle as LifecycleRegistry
        keeperOver(CurrentServerSession(sessions, session.active)).start()
        process.currentState = Lifecycle.State.STARTED
        waitFor { session.keepAliveCalls.get() == 1 }

        // Another address or token of the same server is no switch: no new try, as before.
        session.use("http://127.0.0.1:8097", "token-2", USER_ID)
        Thread.sleep(300)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, session.keepAliveCalls.get())

        session.active.switchTo(ActiveServer(type = "emby", serverId = "b".toServerId()))
        waitFor { emby.keepingAlive.get() == 1 }
        assertEquals(1, emby.keepAliveCalls.get())
        assertEquals(1, session.keepAliveCalls.get())

        process.currentState = Lifecycle.State.CREATED
        waitFor { emby.keepingAlive.get() == 0 }
    }

    @Test
    fun `#1366 a socket that fails after a switch does not hide the switch back`() {
        val emby = FakeServerSession()
        val sessions = mapOf(ServerType.JELLYFIN to session, ServerType.EMBY to emby)
        val first = ActiveServer(type = "jellyfin", serverId = "a".toServerId())
        session.active.switchTo(first)
        val process = ProcessLifecycleOwner.get().lifecycle as LifecycleRegistry
        keeperOver(CurrentServerSession(sessions, session.active)).start()
        process.currentState = Lifecycle.State.STARTED
        waitFor { session.keepingAlive.get() == 1 }

        // Back on the first server right after the second one's failure, before the keeper goes on:
        // the keeper logs the failure at that moment.
        val switchBack =
            object : Timber.Tree() {
                override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
                    if (message.startsWith("Session socket failed")) session.active.switchTo(first)
                }
            }
        Timber.plant(switchBack)
        try {
            emby.keepAliveFailure = ServerException.Unreachable()
            session.active.switchTo(ActiveServer(type = "emby", serverId = "b".toServerId()))
            waitFor { session.keepAliveCalls.get() == 2 && session.keepingAlive.get() == 1 }
            assertEquals(1, emby.keepAliveCalls.get())
        } finally {
            Timber.uproot(switchBack)
            process.currentState = Lifecycle.State.CREATED
        }
        waitFor { session.keepingAlive.get() == 0 }
    }

    @Test
    fun `#1366 a switch back that comes before the failure is not missed`() {
        val emby = FakeServerSession()
        val sessions = mapOf(ServerType.JELLYFIN to session, ServerType.EMBY to emby)
        val first = ActiveServer(type = "jellyfin", serverId = "a".toServerId())
        session.active.switchTo(first)
        emby.keepAliveFailure = ServerException.Unreachable()
        emby.beforeKeepAliveFails = { session.active.switchTo(first) }
        val process = ProcessLifecycleOwner.get().lifecycle as LifecycleRegistry
        keeperOver(CurrentServerSession(sessions, session.active)).start()
        process.currentState = Lifecycle.State.STARTED
        waitFor { session.keepingAlive.get() == 1 }

        session.active.switchTo(ActiveServer(type = "emby", serverId = "b".toServerId()))

        waitFor { session.keepAliveCalls.get() == 2 && session.keepingAlive.get() == 1 }
        assertEquals(1, emby.keepAliveCalls.get())

        process.currentState = Lifecycle.State.CREATED
        waitFor { session.keepingAlive.get() == 0 }
    }

    @Test
    fun `#1366 switching away and back at once tries the failed server again`() {
        val first = ActiveServer(type = "jellyfin", serverId = "a".toServerId())
        session.active.switchTo(first)
        session.keepAliveFailure = ServerException.Unreachable()
        // Both switches before the keeper sees the failure: it never sees the other server.
        session.beforeKeepAliveFails = {
            session.beforeKeepAliveFails = {}
            session.active.switchTo(ActiveServer(type = "jellyfin", serverId = "b".toServerId()))
            session.active.switchTo(first)
        }
        val process = ProcessLifecycleOwner.get().lifecycle as LifecycleRegistry
        keeper.start()
        process.currentState = Lifecycle.State.STARTED

        waitFor { session.keepAliveCalls.get() == 2 }
        // Failed again, with no switch since: it waits.
        Thread.sleep(300)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(2, session.keepAliveCalls.get())

        process.currentState = Lifecycle.State.CREATED
    }

    @Test
    fun `#1366 a switch away and back during the capability check does not leave the socket off`() {
        val first = ActiveServer(type = "jellyfin", serverId = "a".toServerId())
        session.active.switchTo(first)
        // The first check starts for the first server, reads the other one, which has no socket,
        // and ends with the first one back on.
        readCapabilities = {
            readCapabilities = { capabilities }
            session.active.switchTo(ActiveServer(type = "emby", serverId = "b".toServerId()))
            session.active.switchTo(first)
            ServerCapabilities.ALL.copy(sessionSocket = false)
        }
        val process = ProcessLifecycleOwner.get().lifecycle as LifecycleRegistry
        keeper.start()
        process.currentState = Lifecycle.State.STARTED

        waitFor { session.keepingAlive.get() == 1 }
        assertEquals(1, session.keepAliveCalls.get())

        process.currentState = Lifecycle.State.CREATED
        waitFor { session.keepingAlive.get() == 0 }
    }

    private fun waitFor(condition: () -> Boolean) {
        val until = System.currentTimeMillis() + 5_000
        while (!condition()) {
            check(System.currentTimeMillis() < until) { "Timed out" }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
    }

    private companion object {
        const val SERVER = "server"
        const val ADDRESS = "http://127.0.0.1:8096"
        const val TOKEN = "token"
        val ADDRESS_ID = "00000000-0000-0000-0000-0000000000ad".toServerAddressId()
        val USER_ID: UserId = "00000000-0000-0000-0000-000000000001".toUserId()
    }
}
