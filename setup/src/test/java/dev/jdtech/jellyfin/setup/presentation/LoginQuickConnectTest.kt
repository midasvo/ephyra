package dev.jdtech.jellyfin.setup.presentation

import dev.jdtech.jellyfin.domain.server.model.QuickConnectState
import dev.jdtech.jellyfin.setup.domain.FakeLocalNetworkAccess
import dev.jdtech.jellyfin.setup.domain.ServerLocalNetworkBlock
import dev.jdtech.jellyfin.setup.domain.SetupRepository
import dev.jdtech.jellyfin.setup.presentation.login.LoginAction
import dev.jdtech.jellyfin.setup.presentation.login.LoginEvent
import dev.jdtech.jellyfin.setup.presentation.login.LoginViewModel
import dev.jdtech.jellyfin.testing.fakeProxy
import dev.jdtech.jellyfin.testing.kotlinName
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/**
 * CE (#382): pressing Quick Connect again cancels it. The code must go with the polling, so the
 * button never shows a code that the app no longer waits for, and the next press starts a new one.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LoginQuickConnectTest {
    private val scheduler = TestCoroutineScheduler()
    private var initiated = 0
    private var polls = 0
    private var logins = 0
    private var loginFails = false
    private var approved = false

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(StandardTestDispatcher(scheduler))
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `a second press cancels the code and a third press starts a new one`() =
        runTest(scheduler) {
            val viewModel =
                LoginViewModel(
                    fakeRepository(),
                    ServerLocalNetworkBlock(FakeLocalNetworkAccess(), { null }),
                )

            viewModel.onAction(LoginAction.OnQuickConnectClick)
            runCurrent()
            assertEquals("000001", viewModel.state.value.quickConnectCode)

            viewModel.onAction(LoginAction.OnQuickConnectClick)
            runCurrent()
            assertNull(viewModel.state.value.quickConnectCode)

            // Nothing polls the cancelled code any more.
            val pollsAtCancel = polls
            advanceTimeBy(20_000L)
            runCurrent()
            assertEquals(pollsAtCancel, polls)
            assertNull(viewModel.state.value.quickConnectCode)

            viewModel.onAction(LoginAction.OnQuickConnectClick)
            runCurrent()
            assertEquals("000002", viewModel.state.value.quickConnectCode)
            assertEquals(2, initiated)

            // Stop the polling so runTest can finish.
            viewModel.onAction(LoginAction.OnQuickConnectClick)
            runCurrent()
        }

    @Test
    fun `a fast double press leaves no code and nothing polling`() =
        runTest(scheduler) {
            val viewModel =
                LoginViewModel(
                    fakeRepository(),
                    ServerLocalNetworkBlock(FakeLocalNetworkAccess(), { null }),
                )

            // Both presses land before the first one has asked the server for a code.
            viewModel.onAction(LoginAction.OnQuickConnectClick)
            viewModel.onAction(LoginAction.OnQuickConnectClick)
            advanceTimeBy(20_000L)
            runCurrent()

            assertNull(viewModel.state.value.quickConnectCode)
            assertEquals(0, polls)
        }

    @Test
    fun `a password login stops the code that was waiting`() =
        runTest(scheduler) {
            // #1361: the screen stays on the setup stack after setup, so the polling went on, and
            // a code approved later signed that user in under Home.
            val viewModel =
                LoginViewModel(
                    fakeRepository(),
                    ServerLocalNetworkBlock(FakeLocalNetworkAccess(), { null }),
                )
            viewModel.onAction(LoginAction.OnQuickConnectClick)
            runCurrent()
            assertEquals("000001", viewModel.state.value.quickConnectCode)

            viewModel.onAction(LoginAction.OnLoginClick("user", "password"))
            runCurrent()

            assertEquals(1, logins)
            assertNull(viewModel.state.value.quickConnectCode)
            val pollsAtLogin = polls
            advanceTimeBy(20_000L)
            runCurrent()
            assertEquals(pollsAtLogin, polls)
        }

    @Test
    fun `going to the server list stops the code that was waiting`() =
        runTest(scheduler) {
            // The Login screen stays on the stack under the server list, still polling.
            val viewModel =
                LoginViewModel(
                    fakeRepository(),
                    ServerLocalNetworkBlock(FakeLocalNetworkAccess(), { null }),
                )
            viewModel.onAction(LoginAction.OnQuickConnectClick)
            runCurrent()

            viewModel.onAction(LoginAction.OnChangeServerClick)
            runCurrent()

            assertNull(viewModel.state.value.quickConnectCode)
            advanceTimeBy(20_000L)
            runCurrent()
            assertEquals(0, polls)
        }

    @Test
    fun `a failed password login leaves the code waiting`() =
        runTest(scheduler) {
            loginFails = true
            val viewModel =
                LoginViewModel(
                    fakeRepository(),
                    ServerLocalNetworkBlock(FakeLocalNetworkAccess(), { null }),
                )
            viewModel.onAction(LoginAction.OnQuickConnectClick)
            runCurrent()

            viewModel.onAction(LoginAction.OnLoginClick("user", "wrong"))
            runCurrent()

            assertEquals("000001", viewModel.state.value.quickConnectCode)
            advanceTimeBy(5_000L)
            runCurrent()
            assertEquals(1, polls)

            // Stop the polling so runTest can finish.
            viewModel.onAction(LoginAction.OnQuickConnectClick)
            runCurrent()
        }

    @Test
    fun `a code approved while a password login is out keeps its user`() =
        runTest(scheduler) {
            // #1364: the password answer came after Quick Connect had finished the setup, and
            // swapped the user under Home.
            val passwordAnswer = CompletableDeferred<Unit>()
            var signedIn: String? = null
            val repository =
                object : SetupRepository by fakeRepository() {
                    override suspend fun login(username: String, password: String): Boolean {
                        passwordAnswer.await()
                        signedIn = username
                        return true
                    }

                    override suspend fun loginWithSecret(secret: String): Boolean {
                        signedIn = "the user who approved the code"
                        return true
                    }
                }
            val viewModel =
                LoginViewModel(
                    repository,
                    ServerLocalNetworkBlock(FakeLocalNetworkAccess(), { null }),
                )
            viewModel.onAction(LoginAction.OnQuickConnectClick)
            runCurrent()
            viewModel.onAction(LoginAction.OnLoginClick("user", "password"))
            runCurrent()
            assertTrue(viewModel.state.value.isLoading)

            approved = true
            advanceTimeBy(5_000L)
            runCurrent()
            assertEquals("the user who approved the code", signedIn)

            passwordAnswer.complete(Unit)
            runCurrent()

            assertEquals("the user who approved the code", signedIn)
            assertFalse(viewModel.state.value.isLoading)
            assertNull(viewModel.state.value.error)
        }

    @Test
    fun `a password login that lost reports nothing and stops loading`() =
        runTest(scheduler) {
            // #1364: the repository says another login was saved first.
            val repository =
                object : SetupRepository by fakeRepository() {
                    override suspend fun login(username: String, password: String) = false
                }
            val viewModel =
                LoginViewModel(
                    repository,
                    ServerLocalNetworkBlock(FakeLocalNetworkAccess(), { null }),
                )
            val events = mutableListOf<LoginEvent>()
            backgroundScope.launch { viewModel.events.collect { events += it } }

            viewModel.onAction(LoginAction.OnLoginClick("user", "password"))
            runCurrent()

            assertEquals(emptyList(), events)
            assertFalse(viewModel.state.value.isLoading)
            assertNull(viewModel.state.value.error)
        }

    @Test
    fun `going to the server list stops a password login that is out`() =
        runTest(scheduler) {
            val passwordAnswer = CompletableDeferred<Boolean>()
            val repository =
                object : SetupRepository by fakeRepository() {
                    override suspend fun login(username: String, password: String) =
                        passwordAnswer.await()
                }
            val viewModel =
                LoginViewModel(
                    repository,
                    ServerLocalNetworkBlock(FakeLocalNetworkAccess(), { null }),
                )
            val events = mutableListOf<LoginEvent>()
            backgroundScope.launch { viewModel.events.collect { events += it } }
            viewModel.onAction(LoginAction.OnLoginClick("user", "password"))
            runCurrent()

            viewModel.onAction(LoginAction.OnChangeServerClick)
            passwordAnswer.complete(true)
            runCurrent()

            assertEquals(emptyList(), events)
            assertFalse(viewModel.state.value.isLoading)
            assertNull(viewModel.state.value.error)
        }

    @Test
    fun `a login that times out as a cancellation still stops loading`() =
        runTest(scheduler) {
            // A timeout inside the request is a CancellationException too; nobody stopped this
            // login, so the button must work again.
            val repository =
                object : SetupRepository by fakeRepository() {
                    override suspend fun login(username: String, password: String): Boolean =
                        throw CancellationException("timed out")
                }
            val viewModel =
                LoginViewModel(
                    repository,
                    ServerLocalNetworkBlock(FakeLocalNetworkAccess(), { null }),
                )

            viewModel.onAction(LoginAction.OnLoginClick("user", "password"))
            runCurrent()

            assertFalse(viewModel.state.value.isLoading)
            assertNotNull(viewModel.state.value.error)
        }

    @Test
    fun `a Quick Connect login that lost clears the code and reports nothing`() =
        runTest(scheduler) {
            // #1364: the repository says another login was saved first.
            approved = true
            val repository =
                object : SetupRepository by fakeRepository() {
                    override suspend fun loginWithSecret(secret: String) = false
                }
            val viewModel =
                LoginViewModel(
                    repository,
                    ServerLocalNetworkBlock(FakeLocalNetworkAccess(), { null }),
                )
            val events = mutableListOf<LoginEvent>()
            backgroundScope.launch { viewModel.events.collect { events += it } }

            viewModel.onAction(LoginAction.OnQuickConnectClick)
            runCurrent()

            assertEquals(1, initiated)
            assertEquals(emptyList(), events)
            assertNull(viewModel.state.value.quickConnectCode)
            assertNull(viewModel.state.value.error)
            assertFalse(viewModel.state.value.isLoading)

            // Both buttons work again: a new code, and a password login.
            approved = false
            viewModel.onAction(LoginAction.OnQuickConnectClick)
            runCurrent()
            assertEquals("000002", viewModel.state.value.quickConnectCode)
            viewModel.onAction(LoginAction.OnLoginClick("user", "password"))
            runCurrent()
            assertEquals(listOf<LoginEvent>(LoginEvent.Success), events)
        }

    private fun result(code: String) =
        QuickConnectState(code = code, secret = "secret-$code", authenticated = approved)

    private fun fakeRepository(): SetupRepository =
        fakeProxy(SetupRepository::class.java.classLoader, arrayOf(SetupRepository::class.java)) {
            _,
            method,
            _ ->
            when (method.kotlinName) {
                "initiateQuickConnect" -> {
                    initiated++
                    result(initiated.toString().padStart(6, '0'))
                }
                "getQuickConnectState" -> {
                    polls++
                    result(initiated.toString().padStart(6, '0'))
                }
                "login" -> {
                    if (loginFails) throw IllegalStateException("refused")
                    logins++
                    true
                }
                "toString" -> "FakeSetupRepository"
                "hashCode" -> 0
                "equals" -> false
                else -> throw UnsupportedOperationException(method.kotlinName)
            }
        }
            as SetupRepository
}
