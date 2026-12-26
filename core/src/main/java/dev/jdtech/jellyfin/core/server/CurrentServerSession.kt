package dev.jdtech.jellyfin.core.server

import dev.jdtech.jellyfin.core.presentation.session.NoServerSession
import dev.jdtech.jellyfin.domain.common.model.UserId
import dev.jdtech.jellyfin.domain.server.model.AccountKey
import dev.jdtech.jellyfin.domain.server.model.ServerType
import dev.jdtech.jellyfin.domain.server.port.ActiveServer
import dev.jdtech.jellyfin.domain.server.port.ActiveServerHolder
import dev.jdtech.jellyfin.domain.server.port.RequestWatcher
import dev.jdtech.jellyfin.domain.server.port.ServerSession
import dev.jdtech.jellyfin.domain.server.port.UserImage
import dev.jdtech.jellyfin.domain.userdata.port.UserDataPush
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * #1366: the [ServerSession] of the server in use, for code that keeps one session for as long as
 * the app runs. Every value and call goes to the adapter of the active server's type at that
 * moment. A flow that is being collected moves to the other adapter's flow when the type changes.
 *
 * A server of a type this build has no adapter for gets [NoServerSession], as in
 * [UnsupportedMediaServer].
 */
class CurrentServerSession(
    private val sessions: Map<ServerType, ServerSession>,
    private val active: ActiveServerHolder,
) : ServerSession {
    private fun sessionOf(server: ActiveServer): ServerSession =
        sessions.forStoredType(server.type) ?: NoServerSession

    private fun current(): ServerSession = sessionOf(active.value)

    override val baseUrl: String?
        get() = current().baseUrl

    override val userId: UserId?
        get() = current().userId

    override val account: AccountKey?
        get() = current().account

    override val accessToken: String?
        get() = current().accessToken

    /**
     * Goes on when the adapter's flow completes: it is collected once, and a later server may have
     * refusals to report. A failure of the adapter's flow ends it, as it does for every flow here.
     */
    override val unauthorized: Flow<String> =
        followServer(endsWithSession = false) { it.unauthorized }

    /** Goes on when the adapter's flow completes, as [unauthorized]. */
    override val serverReturned: Flow<Unit> =
        followServer(endsWithSession = false) { it.serverReturned }

    /**
     * Set on every adapter at once, not moved at a switch: the first request to the new server is
     * then watched too. An adapter reports a request that is not to the server in use as cancelled.
     */
    @Volatile
    override var requestWatcher: RequestWatcher? = null
        set(value) {
            field = value
            sessions.values.forEach { it.requestWatcher = value }
        }

    /** Read it for each probe: the next server's adapter may have another limit. */
    override val probeTimeoutMs: Long
        get() = current().probeTimeoutMs

    override suspend fun probe(): Boolean? = current().probe()

    override suspend fun isTokenValid(): Boolean = current().isTokenValid()

    /**
     * Where the server has no socket this waits for a switch to one that does. When the socket
     * fails this fails: `ServerSessionKeeper` then collects it again after a switch.
     */
    override fun keepAlive(): Flow<Nothing> =
        followServer(endsWithSession = false) { it.keepAlive() }

    /** Completes when the adapter's flow does: `UserDataPushListener` then subscribes again. */
    override fun userDataChanges(): Flow<UserDataPush> =
        followServer(endsWithSession = true) { it.userDataChanges() }

    override fun userImageUrl(userId: UserId, tag: String): String? =
        current().userImageUrl(userId, tag)

    override suspend fun autoPlayNextEpisode(): Boolean? = current().autoPlayNextEpisode()

    override suspend fun currentUserImage(): UserImage = current().currentUserImage()

    /**
     * [flowOf] the session in use, and after a switch to another adapter the one of that session. A
     * change of address, token or user keeps the subscription: the adapter follows those itself.
     *
     * Not `flatMapLatest`: that puts a buffer between the adapter and the collector and subscribes
     * a moment later. Here the collector collects the adapter's flow itself, so with one adapter it
     * gets exactly what it got without this class.
     *
     * @param endsWithSession whether this completes when the session's own flow does; otherwise it
     *   waits for the next switch. A failure of the session's flow is always passed on
     */
    private fun <T> followServer(
        endsWithSession: Boolean,
        flowOf: (ServerSession) -> Flow<T>,
    ): Flow<T> = flow {
        while (true) {
            val session = current()
            val switched = emitUntilSwitch(session, flowOf(session), endsWithSession)
            if (!switched) return@flow
        }
    }

    /** True when it stopped for a switch away from [session], false when [source] completed. */
    private suspend fun <T> FlowCollector<T>.emitUntilSwitch(
        session: ServerSession,
        source: Flow<T>,
        endsWithSource: Boolean,
    ): Boolean {
        // Held while the collector handles a value: a switch waits for it and never cuts it off.
        val handling = Mutex()
        // Guarded by [handling]. Stays true when the collector threw, which then ends the flow.
        var inCollector = false
        return try {
            coroutineScope {
                val scope = this
                val watcher =
                    launch(start = CoroutineStart.UNDISPATCHED) {
                        active.flow.first { sessionOf(it) !== session }
                        handling.withLock { if (!inCollector) scope.cancel(ServerSwitched()) }
                    }
                source.collect { value ->
                    handling.withLock {
                        ensureActive()
                        inCollector = true
                        emit(value)
                        inCollector = false
                    }
                }
                if (!endsWithSource) awaitCancellation()
                watcher.cancel()
            }
            false
        } catch (_: ServerSwitched) {
            currentCoroutineContext().ensureActive()
            true
        }
    }

    private class ServerSwitched : CancellationException("Another server type is in use")
}
