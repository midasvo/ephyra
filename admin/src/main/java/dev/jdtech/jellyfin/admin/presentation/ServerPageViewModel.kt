package dev.jdtech.jellyfin.admin.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.jdtech.jellyfin.admin.R
import dev.jdtech.jellyfin.application.server.service.AccountPermissions
import dev.jdtech.jellyfin.application.server.service.ServerManagement
import dev.jdtech.jellyfin.core.R as CoreR
import dev.jdtech.jellyfin.domain.common.model.ServerStreamId
import dev.jdtech.jellyfin.domain.server.model.LibraryScan
import dev.jdtech.jellyfin.domain.server.model.ServerException
import dev.jdtech.jellyfin.domain.server.model.ServerStream
import dev.jdtech.jellyfin.domain.server.model.SystemStatus
import dev.jdtech.jellyfin.domain.server.port.ActiveServerHolder
import dev.jdtech.jellyfin.domain.server.port.MediaServer
import dev.jdtech.jellyfin.domain.server.rule.isUnanswered
import dev.jdtech.jellyfin.domain.server.rule.serverExceptionOrNull
import dev.jdtech.jellyfin.models.UiText
import dev.jdtech.jellyfin.utils.LoadErrorText
import javax.inject.Inject
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber

/**
 * CE (#1379): the Server page: how the server is doing and what plays from it, and what an
 * administrator can do about it. It asks the server every few seconds while [poll] runs, which the
 * screen does only while it is visible.
 */
@HiltViewModel
class ServerPageViewModel
internal constructor(
    private val server: MediaServer,
    private val permissions: AccountPermissions,
    private val active: ActiveServerHolder,
    management: ServerManagement,
    private val clock: TimeSource,
) : ViewModel() {
    @Inject
    constructor(
        server: MediaServer,
        permissions: AccountPermissions,
        active: ActiveServerHolder,
        management: ServerManagement,
    ) : this(server, permissions, active, management, TimeSource.Monotonic)

    private val _state =
        MutableStateFlow(
            ServerPageState(dashboardUrl = server.administration.status.dashboardUrl()),
        )
    val state = _state.asStateFlow()

    private val eventsChannel = Channel<ServerPageEvent>(Channel.BUFFERED)
    val events = eventsChannel.receiveAsFlow()

    /** Ends the wait between two looks at the server. */
    private val lookNow = Channel<Unit>(Channel.CONFLATED)

    /** The looks since the scan was asked for, in which the server did not say it runs. */
    private var looksSinceScanRequest = 0

    /** For each stream asked to stop, the looks in which it still played. */
    private val looksSinceStop = mutableMapOf<ServerStreamId, Int>()

    /**
     * When the server took the request to restart, null until it did, and whether it was away in a
     * look that began after that.
     */
    private var restartTaken: TimeMark? = null
    private var wasAway = false

    init {
        // Hidden in another window, while this one shows the page.
        viewModelScope.launch {
            management.hidden.first { it }
            eventsChannel.send(ServerPageEvent.Close)
        }
    }

    /** Looks at the server until it is cancelled. */
    suspend fun poll(): Unit = coroutineScope {
        // Again on every return to the page and after a scan: they change little, and a disk that
        // sleeps keeps the server busy with them, so the rest does not wait for them.
        var details: Job? = null
        while (true) {
            val scanned = _state.value.scan.running
            val answered = look()
            val scanEnded = scanned && !_state.value.scan.running
            if (answered && (details == null || scanEnded)) {
                details?.cancel()
                details = launch { loadDetails() }
            }
            withTimeoutOrNull(interval()) { lookNow.receive() }
        }
    }

    private fun interval(): Duration =
        _state.value.let { if (it.scanning || it.restarting) BUSY_INTERVAL else INTERVAL }

    /** What changes all the time. Whether the server answered. */
    private suspend fun look(): Boolean {
        val restartBefore = restartTaken
        try {
            val administration = server.administration
            coroutineScope {
                val status = async { administration.status.status() }
                val streams = async { streamsOrFailure() }
                val scan = async { administration.libraryScan.current() }
                onAnswer(status.await(), streams.await(), scan.await())
            }
            return true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onLookFailed(e, restartBefore)
            return false
        }
    }

    /**
     * The streams on their own: one that the adapter cannot read must not take the status and the
     * restart with it. A refusal does, because it may mean the page has to close.
     */
    private suspend fun streamsOrFailure(): Result<List<ServerStream>> =
        try {
            Result.success(server.administration.streams.streams())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e.serverExceptionOrNull() is ServerException.NotAllowed) throw e
            Timber.w(e, "Could not ask what plays")
            Result.failure(e)
        }

    private suspend fun onAnswer(
        status: SystemStatus,
        answeredStreams: Result<List<ServerStream>>,
        scan: LibraryScan,
    ) {
        val streams = answeredStreams.getOrDefault(_state.value.streams)
        val playing = streams.map { it.id }.toSet()
        looksSinceStop.keys.retainAll(playing)
        looksSinceStop.replaceAll { _, looks -> looks + 1 }
        looksSinceStop.values.removeAll { it > MAX_LOOKS_FOR_STOP }

        val requested =
            _state.value.scanRequested &&
                !scan.running &&
                ++looksSinceScanRequest < MAX_LOOKS_FOR_SCAN
        val restarting = _state.value.restarting && !isBack()
        val returned = _state.value.restarting && !restarting

        _state.update {
            it.copy(
                status = status,
                streams = streams,
                scan = scan,
                scanRequested = requested,
                error = answeredStreams.exceptionOrNull()?.let(LoadErrorText::reason),
                controlsOthers = permissions.value.controlOtherDevices,
                userId = server.session.userId,
                stopping = looksSinceStop.keys.toSet(),
                openStreamId = it.openStreamId?.takeIf { id -> id in playing },
                stopDialogStream =
                    it.stopDialogStream?.takeIf { asked -> streams.any(asked::isSamePlayback) },
                restarting = restarting,
            )
        }
        if (returned) show(R.string.ce_admin_restarted)
    }

    /**
     * Whether an answer means the restart is over: the server was away in between. One that was
     * back before a look could miss it counts as back after a while. Never before the server took
     * the request.
     */
    private fun isBack(): Boolean =
        restartTaken?.let { wasAway || it.elapsedNow() >= UNSEEN_RESTART } ?: false

    /** [restartBefore] is [restartTaken] as it was when the look began. */
    private suspend fun onLookFailed(error: Exception, restartBefore: TimeMark?) {
        if (isRefused(error)) return
        if (_state.value.restarting) {
            // Not asked for yet, so this failure is not the restart. The request itself says more.
            val taken = restartTaken ?: return
            if (taken.elapsedNow() < MAX_AWAY) {
                if (restartBefore == taken) wasAway = true
                _state.update {
                    it.copy(
                        streams = emptyList(),
                        openStreamId = null,
                        stopDialogStream = null,
                        error = null,
                    )
                }
                return
            }
        }
        Timber.w(error, "Could not ask how the server is doing")
        // Also ends the wait for a restart that takes too long.
        _state.update { it.copy(error = LoadErrorText.reason(error), restarting = false) }
    }

    /** Whether the user is no administrator any more, which closes the page. */
    private suspend fun isRefused(error: Exception): Boolean {
        val refused =
            error.serverExceptionOrNull() is ServerException.NotAllowed &&
                permissions.lostAdministrator()
        if (refused) close()
        return refused
    }

    private suspend fun close() {
        show(R.string.ce_admin_not_allowed)
        eventsChannel.send(ServerPageEvent.Close)
    }

    /** The space and the counts, each left out when the server cannot say. */
    private suspend fun loadDetails(): Unit = coroutineScope {
        val status = server.administration.status
        launch {
            optional { status.storage() }?.let { new -> _state.update { it.copy(storage = new) } }
        }
        launch {
            optional { status.mediaCounts() }
                ?.let { new -> _state.update { it.copy(counts = new) } }
        }
    }

    private suspend fun <T> optional(request: suspend () -> T): T? =
        try {
            request()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Any failure: a dropped connection is no ServerException.
            Timber.w(e, "The server left out a detail")
            null
        }

    fun onAction(action: ServerPageAction) {
        when (action) {
            is ServerPageAction.OnRetry -> lookNow.trySend(Unit)
            is ServerPageAction.OnStreamClick -> _state.update { it.copy(openStreamId = action.id) }
            is ServerPageAction.OnStreamDismiss -> _state.update { it.copy(openStreamId = null) }
            is ServerPageAction.OnStopClick ->
                _state.update { it.copy(stopDialogStream = it.stream(action.id)) }
            is ServerPageAction.OnStopDismiss -> _state.update { it.copy(stopDialogStream = null) }
            is ServerPageAction.OnStopConfirm -> {
                val asked = _state.value.stopDialogStream
                _state.update { it.copy(stopDialogStream = null) }
                asked?.let(::stop)
            }
            is ServerPageAction.OnMessageClick ->
                _state.update { it.copy(messageStream = it.stream(action.id)) }
            is ServerPageAction.OnMessageDismiss -> _state.update { it.copy(messageStream = null) }
            is ServerPageAction.OnSendMessage -> sendMessage(action.text)
            is ServerPageAction.OnScanClick -> scan()
            is ServerPageAction.OnRestartClick ->
                _state.update { it.copy(restartDialogOpen = true) }
            is ServerPageAction.OnRestartDismiss ->
                _state.update { it.copy(restartDialogOpen = false) }
            is ServerPageAction.OnRestartConfirm -> restart()
            // The screen's own.
            is ServerPageAction.OnBackClick,
            is ServerPageAction.OnDashboardClick -> Unit
        }
    }

    private fun ServerPageState.stream(id: ServerStreamId): ServerStream? = streams.firstOrNull {
        it.id == id
    }

    /** Stops what the user was [asked] about, and nothing the device went on to since. */
    private fun stop(asked: ServerStream) {
        val id = asked.id
        if (id in _state.value.stopping) return
        looksSinceStop[id] = 0
        _state.update { it.copy(stopping = it.stopping + id) }
        val notStopping = {
            looksSinceStop -= id
            _state.update { it.copy(stopping = it.stopping - id) }
        }
        request(onFailure = notStopping, refusal = ::controlRefusal) {
            val streams = server.administration.streams
            // Asked anew: the last look can be seconds old.
            if (streams.streams().any(asked::isSamePlayback)) streams.stop(id) else notStopping()
        }
    }

    private fun sendMessage(text: String) {
        val to = _state.value.messageStream ?: return
        if (text.isBlank()) return
        _state.update { it.copy(messageStream = null) }
        request(refusal = ::controlRefusal) {
            val streams = server.administration.streams
            // Another user on the device now, or nobody: the message is not for them. Asked of the
            // device and not of its stream, which may have ended (#1413).
            if (streams.userOf(to.id) != to.userId) {
                show(CoreR.string.unknown_error)
                return@request
            }
            streams.sendMessage(
                id = to.id,
                title = _state.value.status?.name.orEmpty(),
                text = text.trim(),
            )
            show(R.string.ce_admin_message_sent)
        }
    }

    private fun scan() {
        if (_state.value.scanning) return
        looksSinceScanRequest = 0
        _state.update { it.copy(scanRequested = true) }
        request(onFailure = { _state.update { it.copy(scanRequested = false) } }) {
            server.administration.libraryScan.start()
            looksSinceScanRequest = 0
        }
    }

    private fun restart() {
        if (_state.value.restarting) return
        restartTaken = null
        wasAway = false
        _state.update { it.copy(restartDialogOpen = false, restarting = true) }
        request(onFailure = { _state.update { it.copy(restarting = false) } }) {
            // The server may do this for anyone on its network (see SystemStatusPort.restart), so
            // its own refusal does not guard it: the permission is asked for anew. Both go to the
            // server taken here, so a switch in between cannot restart another one.
            val inUse = active.value
            if (!permissions.refresh(inUse).administrator) throw ServerException.NotAllowed()
            try {
                server.at(inUse).administration.status.restart()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The server may have taken it and gone down before it answered: the looks tell.
                if (!e.mayHaveArrived()) throw e
                Timber.w(e, "No answer to the restart")
            }
            restartTaken = clock.markNow()
        }
    }

    /** Whether a request that failed with this can have reached the server all the same. */
    private fun Exception.mayHaveArrived(): Boolean =
        isUnanswered() ||
            (serverExceptionOrNull() as? ServerException.HttpStatus)?.status in GATEWAY_ERRORS

    /** Why the server refused a stop or a message: the user may not control others' devices. */
    private fun controlRefusal(): UiText? =
        if (permissions.value.controlOtherDevices) null
        else UiText.StringResource(R.string.ce_admin_no_control)

    /**
     * Sends what the user asked for, then looks at the server for what came of it. [refusal] is
     * what to say when the server refuses it to someone who still is an administrator.
     */
    private fun request(
        onFailure: () -> Unit = {},
        refusal: () -> UiText? = { null },
        block: suspend () -> Unit,
    ) {
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w(e, "The server did not do what was asked")
                onFailure()
                if (!isRefused(e)) {
                    val refused = e.serverExceptionOrNull() is ServerException.NotAllowed
                    val text = (if (refused) refusal() else null) ?: LoadErrorText.reason(e)
                    eventsChannel.send(ServerPageEvent.ShowMessage(text))
                }
            }
            lookNow.trySend(Unit)
        }
    }

    private suspend fun show(message: Int) {
        eventsChannel.send(ServerPageEvent.ShowMessage(UiText.StringResource(message)))
    }

    private companion object {
        val INTERVAL = 5.seconds

        /** What a proxy answers for a server that is gone. */
        val GATEWAY_ERRORS = 502..504

        /** While something is under way that the user waits for. */
        val BUSY_INTERVAL = 2.seconds

        /** A scan that never showed up in as many looks was over before it could. */
        const val MAX_LOOKS_FOR_SCAN = 3

        /** A device that still plays after as many looks did not listen. */
        const val MAX_LOOKS_FOR_STOP = 3

        /** A server that answered all this time after the restart was back before a look. */
        val UNSEEN_RESTART = 1.minutes

        /**
         * The next failed look after this ends the wait. Time, not looks: with the host off a look
         * lasts until its connection times out.
         */
        val MAX_AWAY = 5.minutes
    }
}
