package dev.jdtech.jellyfin.setup.presentation.login

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.jdtech.jellyfin.core.R as CoreR
import dev.jdtech.jellyfin.domain.server.model.ServerException
import dev.jdtech.jellyfin.domain.server.rule.serverExceptionOrNull
import dev.jdtech.jellyfin.models.UiText
import dev.jdtech.jellyfin.setup.R as SetupR
import dev.jdtech.jellyfin.setup.domain.ServerLocalNetworkBlock
import dev.jdtech.jellyfin.setup.domain.SetupRepository
import dev.jdtech.jellyfin.utils.LoadErrorText
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import timber.log.Timber

@HiltViewModel
class LoginViewModel
@Inject
constructor(
    private val repository: SetupRepository,
    private val localNetworkBlock: ServerLocalNetworkBlock,
) : ViewModel() {
    private val _state = MutableStateFlow(LoginState())
    val state = _state.asStateFlow()

    private val eventsChannel = Channel<LoginEvent>()
    val events = eventsChannel.receiveAsFlow()

    private var passwordLoginJob: Job? = null
    private var quickConnectJob: Job? = null

    fun loadServer() {
        viewModelScope.launch {
            try {
                val server = repository.getCurrentServer()
                _state.emit(_state.value.copy(serverName = server?.name))
            } catch (e: Exception) {
                Timber.e(e, "Failed to load server")
            }
        }
    }

    fun loadDisclaimer() {
        // #769: a server type without a disclaimer is not asked for one.
        if (!repository.capabilities.loginDisclaimer) return
        viewModelScope.launch {
            try {
                val loginDisclaimer = repository.loadDisclaimer()
                _state.emit(_state.value.copy(disclaimer = loginDisclaimerText(loginDisclaimer)))
            } catch (e: Exception) {
                Timber.e(e, "Failed to load disclaimer")
            }
        }
    }

    fun loadQuickConnectEnabled() {
        // #769: without Quick Connect there is no button, and no question whether it is turned on.
        if (!repository.capabilities.quickConnect) {
            _state.update { it.copy(quickConnectEnabled = false) }
            return
        }
        viewModelScope.launch {
            try {
                val isEnabled = repository.getIsQuickConnectEnabled()
                _state.emit(_state.value.copy(quickConnectEnabled = isEnabled))
            } catch (e: Exception) {
                Timber.e(e, "Failed to load quick connect status")
            }
        }
    }

    private fun login(username: String, password: String) {
        passwordLoginJob = viewModelScope.launch {
            try {
                _state.emit(_state.value.copy(isLoading = true, error = null))
                val signedIn = repository.login(username, password)
                if (!signedIn) {
                    // CE (#1364): another login was first, and that one finishes the setup.
                    _state.update { it.copy(isLoading = false) }
                    return@launch
                }
                // CE (#1361): the user is signed in; a code still waiting must not sign in another
                // user later. The screen and this view model stay on the setup stack after setup.
                stopQuickConnect()
                _state.emit(_state.value.copy(isLoading = false))
                eventsChannel.send(LoginEvent.Success)
            } catch (e: Exception) {
                // CE (#1364): a login that was stopped shows no error.
                ensureActive()
                val message =
                    if (
                        e !is CancellationException &&
                            (e.serverExceptionOrNull() as? ServerException.HttpStatus)?.status ==
                                401
                    ) {
                        UiText.StringResource(SetupR.string.login_error_wrong_username_password)
                    } else {
                        serverErrorText(e) ?: UiText.StringResource(CoreR.string.unknown_error)
                    }
                _state.emit(_state.value.copy(isLoading = false, error = message))
            }
        }
    }

    /**
     * CE (#1364): stops the password login that is waiting for the server, if there is one. This
     * view model outlives the setup, so its answer would replace the user under Home.
     */
    private fun stopPasswordLogin() {
        passwordLoginJob?.cancel()
        passwordLoginJob = null
        _state.update { it.copy(isLoading = false) }
    }

    /** Stops waiting for the Quick Connect code, if one is shown. */
    private fun stopQuickConnect() {
        quickConnectJob?.cancel()
        quickConnectJob = null
        // CE (#382): the code goes with the polling, so the button never shows a dead code.
        _state.update { it.copy(quickConnectCode = null) }
    }

    private fun quickConnect() {
        if (quickConnectJob?.isActive == true) {
            stopQuickConnect()
            return
        }
        quickConnectJob = viewModelScope.launch {
            var step = QuickConnectStep.INITIATE
            try {
                var quickConnectState = repository.initiateQuickConnect()
                // CE (#606): a new code replaces the error of the previous attempt.
                _state.emit(
                    _state.value.copy(quickConnectCode = quickConnectState.code, error = null),
                )

                step = QuickConnectStep.POLL
                while (!quickConnectState.authenticated) {
                    delay(5000L)
                    quickConnectState = repository.getQuickConnectState(quickConnectState.secret)
                }

                step = QuickConnectStep.LOGIN
                val signedIn = repository.loginWithSecret(quickConnectState.secret)

                _state.emit(_state.value.copy(quickConnectCode = null))
                // CE (#1364): another login was first, and that one finishes the setup.
                if (!signedIn) return@launch
                stopPasswordLogin()
                eventsChannel.send(LoginEvent.Success)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ensureActive()
                Timber.e(e, "Quick connect failed")
                // CE (#606): plain words, never the exception's own text.
                val message = serverErrorText(e) ?: quickConnectErrorText(e, step)
                _state.update {
                    it.copy(
                        quickConnectCode = null,
                        error = message,
                        // Turned off on the server: the button would only fail again.
                        quickConnectEnabled = it.quickConnectEnabled && !isQuickConnectOff(e, step),
                    )
                }
            }
        }
    }

    /**
     * CE (#571): a server that could not be reached says so instead of "Unknown error", and names
     * the local network permission when that is what blocks it. CE (#1360): another server at the
     * saved address is named too, with the way to add it. Null for any other failure.
     */
    private suspend fun serverErrorText(e: Throwable): UiText? {
        val failure = e.serverExceptionOrNull()
        return when {
            failure is ServerException.OtherServer ->
                UiText.StringResource(SetupR.string.ce_login_error_other_server, failure.address)
            !LoadErrorText.isConnectionError(e) -> null
            localNetworkBlock.refresh() ->
                UiText.StringResource(SetupR.string.ce_add_server_error_local_network)
            else -> UiText.StringResource(CoreR.string.download_error_server_unreachable)
        }
    }

    fun onAction(action: LoginAction) {
        when (action) {
            is LoginAction.OnLoginClick -> {
                // CE (#516): a space around the name, easy to add with an on-screen keyboard,
                // failed the login on TV. The password stays as typed.
                login(action.username.trim(), action.password)
            }
            is LoginAction.OnQuickConnectClick -> {
                quickConnect()
            }
            // CE (#1361, #1364): the screen stays on the stack under the server list, and its code
            // and its login are for the server that is being left.
            is LoginAction.OnChangeServerClick -> {
                stopQuickConnect()
                stopPasswordLogin()
            }
            else -> Unit
        }
    }
}
