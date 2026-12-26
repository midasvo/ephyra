package dev.jdtech.jellyfin.setup.data

import android.app.Application
import android.content.Context
import androidx.lifecycle.viewModelScope
import dev.jdtech.jellyfin.application.downloads.port.ServerDownloads
import dev.jdtech.jellyfin.application.playback.service.LastReports
import dev.jdtech.jellyfin.application.server.port.ServerAddresses
import dev.jdtech.jellyfin.application.server.port.StoredServers
import dev.jdtech.jellyfin.application.server.port.StoredUsers
import dev.jdtech.jellyfin.core.server.ServerConnectors
import dev.jdtech.jellyfin.domain.common.model.ServerAddressId
import dev.jdtech.jellyfin.domain.common.model.ServerId
import dev.jdtech.jellyfin.domain.common.model.UserId
import dev.jdtech.jellyfin.domain.common.model.toServerId
import dev.jdtech.jellyfin.domain.common.model.toUserId
import dev.jdtech.jellyfin.domain.server.model.ProfileLockType
import dev.jdtech.jellyfin.domain.server.model.QuickConnectState
import dev.jdtech.jellyfin.domain.server.model.Server
import dev.jdtech.jellyfin.domain.server.model.ServerType
import dev.jdtech.jellyfin.domain.server.model.User
import dev.jdtech.jellyfin.domain.server.port.ActiveServer
import dev.jdtech.jellyfin.domain.server.port.AuthenticatedUser
import dev.jdtech.jellyfin.settings.domain.AppPreferences
import dev.jdtech.jellyfin.setup.domain.FakeLocalNetworkAccess
import dev.jdtech.jellyfin.setup.domain.ServerLocalNetworkBlock
import dev.jdtech.jellyfin.setup.presentation.login.LoginAction
import dev.jdtech.jellyfin.setup.presentation.login.LoginEvent
import dev.jdtech.jellyfin.setup.presentation.login.LoginViewModel
import dev.jdtech.jellyfin.testing.FakeRoles
import dev.jdtech.jellyfin.testing.asServerId
import dev.jdtech.jellyfin.testing.fakeRole
import dev.jdtech.jellyfin.testing.kotlinName
import java.util.Collections
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Provider
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.junit.jupiter.RobolectricExtension
import timber.log.Timber

/**
 * #1364: a password login and a Quick Connect login can be out at once. The user Room names as
 * current and the user on the client must be the same one afterwards, whatever the order, and also
 * when a login is cancelled halfway its writes.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@ExtendWith(RobolectricExtension::class)
@Config(sdk = [34], application = Application::class)
class OneLoginAtATimeTest {
    private val serverId = "a".toServerId()
    private val address = "https://a.example"
    private val alice = user("alice")
    private val bob = user("bob")
    private val carol = user("carol")

    /** Room: the saved users, and the current one of the server. */
    private val users = ConcurrentHashMap(mapOf(alice.id to alice))
    @Volatile private var currentUserId: UserId? = alice.id

    /** A point where a login waits: [reached] says it is there, [release] lets it go on. */
    private class Gate {
        val reached = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()

        suspend fun pass() {
            reached.complete(Unit)
            release.await()
        }
    }

    /** Where the save of one user waits, by user: after its row, or after it is made current. */
    private val afterInsert = mutableMapOf<UserId, Gate>()
    private val afterSetCurrent = mutableMapOf<UserId, Gate>()

    private val servers =
        FakeRoles(StoredServers::class, ServerAddresses::class) { _, method, args ->
            when (method.kotlinName) {
                "server" ->
                    Server(serverId, "Server a", ServerAddressId.random(), currentUserId).takeIf {
                        it.id == args[0].asServerId()
                    }
                "toString" -> "FakeServerStore"
                else -> throw UnsupportedOperationException(method.kotlinName)
            }
        }

    private val storedUsers =
        object :
            StoredUsers by fakeRole<StoredUsers>({ _, method, _ ->
                throw UnsupportedOperationException(method.kotlinName)
            }) {
            override suspend fun user(id: UserId): User? = users[id]

            override suspend fun insertUser(user: User) {
                users[user.id] = user
                afterInsert[user.id]?.pass()
            }

            override suspend fun setUserToken(id: UserId, token: String) {
                users.computeIfPresent(id) { _, user -> user.copy(accessToken = token) }
            }

            override suspend fun setCurrentUser(serverId: ServerId, userId: UserId) {
                currentUserId = userId
                afterSetCurrent[userId]?.pass()
            }
        }

    private val ended: MutableList<String> = Collections.synchronizedList(mutableListOf())

    /** The tokens the server no longer takes. */
    private val revoked: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val connector =
        FakeServerConnector().apply {
            onEndSession = { token -> ended.add(token) }
            onIsTokenValid = { token -> token !in revoked }
        }
    private val session =
        RecordingServerSession(
            baseUrl = address,
            accessToken = alice.accessToken,
            userId = alice.id,
            serverId = serverId,
        )

    private val repository by lazy {
        val context: Context = RuntimeEnvironment.getApplication()
        val preferences =
            AppPreferences(context.getSharedPreferences("test", Context.MODE_PRIVATE)).also {
                it.setValue(it.currentServer, "a")
            }
        SetupRepositoryImpl(
            ServerConnectors(mapOf(ServerType.JELLYFIN to connector)),
            servers.role(),
            servers.role(),
            storedUsers,
            preferences,
            session.active,
            Provider { ServerDownloads.None },
            LastReports(),
        )
    }

    private fun user(name: String) =
        User(UUID.randomUUID().toString().toUserId(), name, serverId, accessToken = "token-$name")

    private fun User.authenticated(token: String = accessToken!!) =
        AuthenticatedUser(id, name, serverId, token, primaryImageTag = null)

    /** [user] is signed in, in Room and on the client alike, with the same token. */
    private fun assertSignedIn(user: User, token: String = user.accessToken!!) {
        assertEquals(user.id, currentUserId, "the current user in Room")
        assertEquals(user.id, session.userId, "the user on the client")
        assertEquals(token, session.accessToken, "the token on the client")
        assertEquals(token, users[user.id]?.accessToken, "the token in Room")
    }

    private fun runLogins(block: suspend CoroutineScope.() -> Unit) =
        runBlocking(Dispatchers.Default) { withTimeout(30_000L) { block() } }

    @Test
    fun `two logins that save at once leave one user signed in`() = runLogins {
        val saving = Gate().also { afterSetCurrent[bob.id] = it }
        val answer = Gate()
        connector.onLogin = { _, _ -> bob.authenticated() }
        connector.onLoginWithQuickConnect = {
            answer.pass()
            carol.authenticated()
        }

        val quickConnect = launch { repository.loginWithSecret("secret") }
        answer.reached.await()
        val password = launch { repository.login("bob", "secret") }
        saving.reached.await()
        // Bob is current in Room and not yet on the client when Carol's login answers.
        answer.release.complete(Unit)
        withTimeoutOrNull(500L) { quickConnect.join() }
        saving.release.complete(Unit)
        password.join()
        quickConnect.join()

        assertSignedIn(bob)
        // The login that lost leaves nobody behind, here or on the server.
        assertEquals(setOf(alice.id, bob.id), users.keys.toSet())
        assertEquals(listOf("token-carol"), ended.toList())
    }

    @Test
    fun `a login cancelled after its user row is saved still ends whole`() = runLogins {
        val saving = Gate().also { afterInsert[bob.id] = it }
        connector.onLoginWithQuickConnect = { bob.authenticated() }

        val login = launch { repository.loginWithSecret("secret") }
        saving.reached.await()
        login.cancel()
        saving.release.complete(Unit)
        login.join()

        assertSignedIn(bob)
    }

    @Test
    fun `a login cancelled after its user is made current still ends whole`() = runLogins {
        val saving = Gate().also { afterSetCurrent[bob.id] = it }
        connector.onLoginWithQuickConnect = { bob.authenticated() }

        val login = launch { repository.loginWithSecret("secret") }
        saving.reached.await()
        login.cancel()
        saving.release.complete(Unit)
        login.join()

        assertSignedIn(bob)
    }

    /** Runs [meanwhile] while the server has bob's password login and has not answered it. */
    private suspend fun CoroutineScope.passwordLoginWhile(
        token: String = "token-bob",
        meanwhile: suspend (Job) -> Unit,
    ): Boolean? {
        val answer = Gate()
        connector.onLogin = { _, _ ->
            answer.pass()
            bob.authenticated(token)
        }
        var signedIn: Boolean? = null
        val login = launch { signedIn = repository.login("bob", "secret") }
        answer.reached.await()
        meanwhile(login)
        answer.release.complete(Unit)
        login.join()
        return signedIn
    }

    @Test
    fun `a login answered after another one was saved changes nothing`() = runLogins {
        connector.onLoginWithQuickConnect = { carol.authenticated() }

        val signedIn = passwordLoginWhile { assertTrue(repository.loginWithSecret("secret")) }

        assertEquals(false, signedIn)
        assertSignedIn(carol)
        assertEquals(setOf(alice.id, carol.id), users.keys.toSet())
        assertEquals(listOf("token-bob"), ended.toList())
    }

    @Test
    fun `a second login of the same user gives them its token`() = runLogins {
        // The server revoked the first token when it gave out the second one.
        connector.onLoginWithQuickConnect = { bob.authenticated("token-bob-1") }
        revoked += "token-bob-1"

        val signedIn =
            passwordLoginWhile(token = "token-bob-2") { repository.loginWithSecret("secret") }

        assertEquals(false, signedIn)
        assertSignedIn(bob, token = "token-bob-2")
        assertEquals(emptyList(), ended.toList())
    }

    @Test
    fun `a first token whose answer comes last does not replace the working one`() = runLogins {
        connector.onLoginWithQuickConnect = { bob.authenticated("token-bob-2") }
        revoked += "token-bob-1"

        val signedIn =
            passwordLoginWhile(token = "token-bob-1") { repository.loginWithSecret("secret") }

        assertEquals(false, signedIn)
        assertSignedIn(bob, token = "token-bob-2")
        assertEquals(emptyList(), ended.toList())
    }

    @Test
    fun `a token the server cannot be asked about does not replace the saved one`() = runLogins {
        connector.onLoginWithQuickConnect = { bob.authenticated("token-bob-1") }
        connector.onIsTokenValid = { token -> throw IllegalStateException("no answer for $token") }

        val lines = logged {
            passwordLoginWhile(token = "token-bob-2") { repository.loginWithSecret("secret") }
        }

        assertSignedIn(bob, token = "token-bob-1")
        assertEquals(emptyList(), ended.toList())
        assertEquals(emptyList(), lines.filter { "token-" in it })
    }

    @Test
    fun `a login of the user that is saved during the check keeps its token`() = runLogins {
        connector.onLoginWithQuickConnect = { bob.authenticated("token-bob-1") }
        val check = Gate()
        var checks = 0
        connector.onIsTokenValid = { token ->
            // Valid when it is asked first; the third login below then revokes it.
            if (checks++ == 0) {
                check.pass()
                true
            } else {
                token !in revoked
            }
        }
        val third = launch {
            check.reached.await()
            connector.onLoginWithQuickConnect = { bob.authenticated("token-bob-3") }
            revoked += "token-bob-2"
            repository.loginWithSecret("secret")
            check.release.complete(Unit)
        }

        passwordLoginWhile(token = "token-bob-2") { repository.loginWithSecret("secret") }
        third.join()

        assertEquals(2, checks)
        assertSignedIn(bob, token = "token-bob-3")
    }

    /** [bob] as he was saved before, locked with a pattern that is not asked for at the start. */
    private fun lockedBob() =
        bob.copy(
            accessToken = "token-bob-old",
            primaryImageTag = "tag-bob",
            pinHash = "hash",
            pinSalt = "salt",
            pinOnStart = false,
            lockType = ProfileLockType.PATTERN.value,
        )

    @Test
    fun `a login that lost leaves the lock of a saved profile as it was`() = runLogins {
        users[bob.id] = lockedBob()
        connector.onLoginWithQuickConnect = { carol.authenticated() }

        passwordLoginWhile { repository.loginWithSecret("secret") }

        assertEquals(lockedBob().copy(accessToken = "token-bob"), users[bob.id])
    }

    @Test
    fun `a cancelled login leaves the lock of a saved profile as it was`() = runLogins {
        users[bob.id] = lockedBob()

        passwordLoginWhile { it.cancel() }

        assertEquals(lockedBob().copy(accessToken = "token-bob"), users[bob.id])
        assertSignedIn(alice)
    }

    @Test
    fun `a login that lost leaves a user with its id on another server alone`() = runLogins {
        // A copied server can have the same user ids.
        val bobOnB = bob.copy(serverId = "b".toServerId(), accessToken = "token-bob-b")
        users[bob.id] = bobOnB
        connector.onLoginWithQuickConnect = { carol.authenticated() }

        passwordLoginWhile { repository.loginWithSecret("secret") }

        assertEquals(bobOnB, users[bob.id])
        assertEquals(listOf("token-bob"), ended.toList())
        assertSignedIn(carol)
    }

    @Test
    fun `a login that lost gives its token to a user who was saved`() = runLogins {
        users[bob.id] = bob.copy(accessToken = "token-bob-old")
        connector.onLoginWithQuickConnect = { carol.authenticated() }

        passwordLoginWhile { repository.loginWithSecret("secret") }

        assertSignedIn(carol)
        assertEquals("token-bob", users[bob.id]?.accessToken)
        assertEquals(emptyList(), ended.toList())
    }

    @Test
    fun `a login cancelled while the server answers is signed out there`() = runLogins {
        passwordLoginWhile { it.cancel() }

        assertSignedIn(alice)
        assertEquals(setOf(alice.id), users.keys.toSet())
        assertEquals(listOf("token-bob"), ended.toList())
    }

    @Test
    fun `a login does not follow the app to another server`() = runLogins {
        val other = ActiveServer(serverId = "b".toServerId(), baseUrl = "https://b.example")

        val signedIn = passwordLoginWhile { session.active.switchTo(other) }

        assertEquals(false, signedIn)
        assertEquals(other, session.active.value)
        assertEquals(alice.id, currentUserId)
        // Ended at the server it was for.
        assertEquals("endSession" to address, connector.calls.last())
    }

    @Test
    fun `a user picked while a login is out stays`() = runLogins {
        users[carol.id] = carol

        val signedIn = passwordLoginWhile { repository.setCurrentUser(carol.id) }

        assertEquals(false, signedIn)
        assertSignedIn(carol)
    }

    @Test
    fun `a login on its own asks the server once and checks no token`() = runLogins {
        // Also for a user who is saved already.
        users[bob.id] = bob.copy(accessToken = "token-bob-old")
        connector.onLogin = { _, _ -> bob.authenticated() }

        assertTrue(repository.login("bob", "secret"))

        assertSignedIn(bob)
        assertEquals(listOf("login" to address), connector.calls.toList())
    }

    @Test
    fun `a login after another one signs in as before`() = runLogins {
        connector.onLoginWithQuickConnect = { carol.authenticated() }
        connector.onLogin = { _, _ -> bob.authenticated() }

        assertTrue(repository.loginWithSecret("secret"))
        assertTrue(repository.login("bob", "secret"))

        assertSignedIn(bob)
        assertEquals(emptyList(), ended.toList())
    }

    /** Every log line written during [block], with the text of its exception. */
    private suspend fun logged(block: suspend () -> Unit): List<String> {
        val lines = Collections.synchronizedList(mutableListOf<String>())
        val tree =
            object : Timber.Tree() {
                override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
                    lines += message
                }
            }
        Timber.plant(tree)
        try {
            block()
        } finally {
            Timber.uproot(tree)
        }
        return lines.toList()
    }

    @Test
    fun `a login that lost ends cleanly when the server cannot sign it out`() = runLogins {
        connector.onLoginWithQuickConnect = { carol.authenticated() }
        val failures: List<suspend (String) -> Boolean> =
            listOf(
                { _ -> false },
                { token -> throw IllegalStateException("refused $token") },
            )

        failures.forEach { failure ->
            connector.onEndSession = failure
            var signedIn: Boolean? = null
            val lines = logged {
                signedIn = passwordLoginWhile { repository.loginWithSecret("secret") }
            }

            assertEquals(false, signedIn)
            assertEquals("endSession" to address, connector.calls.last())
            assertSignedIn(carol)
            assertEquals(setOf(alice.id, carol.id), users.keys.toSet())
            assertEquals(emptyList(), lines.filter { "token-" in it })
        }
    }

    @Test
    fun `the login screen shows nothing of a password login that Quick Connect stopped`() {
        // The real view model on the real repository: a stopped login gets a
        // CancellationException there, not false.
        Dispatchers.setMain(Dispatchers.Default.limitedParallelism(1))
        try {
            runLogins {
                connector.onStartQuickConnect = {
                    QuickConnectState(code = "123456", secret = "secret", authenticated = true)
                }
                connector.onLoginWithQuickConnect = { carol.authenticated() }
                val answer = Gate()
                connector.onLogin = { _, _ ->
                    answer.pass()
                    bob.authenticated()
                }
                val viewModel =
                    LoginViewModel(
                        repository,
                        ServerLocalNetworkBlock(FakeLocalNetworkAccess(), { null }),
                    )
                val logins = viewModel.viewModelScope.coroutineContext.job

                withContext(Dispatchers.Main) {
                    viewModel.onAction(LoginAction.OnLoginClick("bob", "secret"))
                }
                answer.reached.await()
                val passwordLogin = logins.children.single()
                withContext(Dispatchers.Main) {
                    viewModel.onAction(LoginAction.OnQuickConnectClick)
                }
                assertEquals(LoginEvent.Success, viewModel.events.first())
                assertTrue(passwordLogin.isCancelled)
                answer.release.complete(Unit)
                passwordLogin.join()

                assertSignedIn(carol)
                assertEquals(listOf("token-bob"), ended.toList())
                assertNull(viewModel.state.value.error)
                assertFalse(viewModel.state.value.isLoading)
                assertNull(withTimeoutOrNull(200L) { viewModel.events.first() })
            }
        } finally {
            Dispatchers.resetMain()
        }
    }
}
