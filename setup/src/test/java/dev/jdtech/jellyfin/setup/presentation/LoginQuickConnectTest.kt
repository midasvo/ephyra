package dev.jdtech.jellyfin.setup.presentation

import dev.jdtech.jellyfin.domain.server.model.QuickConnectState
import dev.jdtech.jellyfin.setup.domain.FakeLocalNetworkAccess
import dev.jdtech.jellyfin.setup.domain.ServerLocalNetworkBlock
import dev.jdtech.jellyfin.setup.domain.SetupRepository
import dev.jdtech.jellyfin.setup.presentation.login.LoginAction
import dev.jdtech.jellyfin.setup.presentation.login.LoginViewModel
import dev.jdtech.jellyfin.testing.fakeProxy
import dev.jdtech.jellyfin.testing.kotlinName
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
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

    private fun result(code: String) =
        QuickConnectState(code = code, secret = "secret-$code", authenticated = false)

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
                    Unit
                }
                "toString" -> "FakeSetupRepository"
                "hashCode" -> 0
                "equals" -> false
                else -> throw UnsupportedOperationException(method.kotlinName)
            }
        }
            as SetupRepository
}
