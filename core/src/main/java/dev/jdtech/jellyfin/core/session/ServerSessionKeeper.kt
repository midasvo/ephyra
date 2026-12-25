package dev.jdtech.jellyfin.core.session

import android.content.Context
import android.os.SystemClock
import android.widget.Toast
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.jdtech.jellyfin.application.server.port.StoredServers
import dev.jdtech.jellyfin.application.server.port.StoredUsers
import dev.jdtech.jellyfin.core.R
import dev.jdtech.jellyfin.core.server.ServerConnectors
import dev.jdtech.jellyfin.domain.common.model.ServerId
import dev.jdtech.jellyfin.domain.server.port.ActiveServer
import dev.jdtech.jellyfin.domain.server.port.ActiveServerHolder
import dev.jdtech.jellyfin.domain.server.port.CurrentServerCapabilities
import dev.jdtech.jellyfin.domain.server.port.ServerSession
import dev.jdtech.jellyfin.settings.domain.AppPreferences
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber

/**
 * CE (#334): keeps the app's session on the server in step with the app.
 *
 * Jellyfin removes a session from its list (`/Sessions`, the dashboard's devices) when the last
 * WebSocket of that session closes, and otherwise only on sign-out or a server restart: there is no
 * idle timeout. So while the app is in the foreground and online, a WebSocket stays open, and when
 * the app goes to the background or its process dies the socket closes and the session goes with
 * it. The token stays valid; the next request or socket opens a new session.
 *
 * It also notices when the server has revoked the current token (signed out from the dashboard, the
 * device deleted): after a 401 it checks `/Users/Me`, and when that is refused too it signs the
 * user out here, so the app shows the user selection instead of failing on every screen.
 *
 * Only the saved server can revoke its token (#1349). When something else answers at the address in
 * use (another server on the same LAN address in another network, a reinstalled server, a proxy),
 * its 401 says nothing about the token: the login stays, for when the server is back at that
 * address or the app finds it at another one.
 */
@Singleton
class ServerSessionKeeper
@Inject
constructor(
    @ApplicationContext private val context: Context,
    private val serverSession: ServerSession,
    private val appPreferences: AppPreferences,
    private val storedServers: StoredServers,
    private val storedUsers: StoredUsers,
    private val capabilities: CurrentServerCapabilities,
    private val active: ActiveServerHolder,
    private val connectors: ServerConnectors,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var started = false

    /** When the token was last confirmed valid after a 401, to not ask again for every request. */
    private var lastConfirmedAt = 0L

    /** Starts both. Safe to call more than once. */
    fun start() {
        if (started) return
        started = true
        keepSocketInForeground()
        signOutRevokedTokens()
    }

    /**
     * #1366: asks for the capability again whenever the server in use changes, so a switch in the
     * foreground opens the socket for a server that has one and closes it for one that has none. As
     * long as the answer stays the same the collection goes on, across a change of address or user
     * too: the session follows those itself.
     *
     * A socket that failed is not tried again on the same server until the next return to the
     * foreground. A switch to another server tries again.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun keepSocketInForeground() {
        val lifecycle = ProcessLifecycleOwner.get().lifecycle
        scope.launch {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                active.flow
                    .map { capabilities.get().sessionSocket }
                    .distinctUntilChanged()
                    .collectLatest { hasSocket ->
                        while (hasSocket) {
                            val startedOn = active.value.which()
                            // The server in use when it failed: the session follows a switch, so
                            // it can be another than the one it started on.
                            var failedOn: Pair<String?, ServerId?>? = null
                            serverSession
                                .keepAlive()
                                .catch { e ->
                                    failedOn = active.value.which()
                                    Timber.w(e, "Session socket failed")
                                }
                                .collect()
                            val failed = failedOn ?: break
                            // After a switch the new server gets one try of its own at once.
                            if (failed == startedOn) {
                                active.flow.first { it.which() != failed }
                            }
                        }
                    }
            }
        }
    }

    /** Which server it is, whatever its address, token and user are now. */
    private fun ActiveServer.which(): Pair<String?, ServerId?> = type to serverId

    private fun signOutRevokedTokens() {
        scope.launch { serverSession.unauthorized.collect { token -> onUnauthorized(token) } }
    }

    /** #763: one token the server answered 401 to. Apart from [start] for the tests. */
    internal suspend fun onUnauthorized(token: String) {
        try {
            if (serverSession.accessToken != token) return
            if (SystemClock.elapsedRealtime() - lastConfirmedAt < RECHECK_AFTER_MS) {
                return
            }
            val address = active.value.baseUrl
            if (address == null || !isSavedServer(address)) {
                Timber.w("A 401 from an address that is not the saved server: the login stays")
                return
            }
            if (isRevoked()) {
                // Not when the address changed while the server was asked: the refusal is from
                // the address the check started on.
                if (active.value.baseUrl == address) signOut(token)
            } else {
                lastConfirmedAt = SystemClock.elapsedRealtime()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.e(e, "Failed to check the session")
        }
    }

    /**
     * Whether the saved server answers at [address] (#1349): its public info there has its id.
     * False when another server answers, nothing does, or it cannot be told.
     */
    private suspend fun isSavedServer(address: String): Boolean {
        val serverId = appPreferences.currentServerId() ?: return false
        val server = storedServers.server(serverId) ?: return false
        return try {
            connectors.ofStoredTypeOrNull(server.type)?.answersAt(address, serverId) == true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        }
    }

    /** Whether the server refuses the current token outright, rather than for one request. */
    private suspend fun isRevoked(): Boolean =
        try {
            !serverSession.isTokenValid()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Only a 401 says the token is gone. Offline or a server error: nothing does.
            false
        }

    private suspend fun signOut(token: String) {
        val serverId = appPreferences.currentServerId() ?: return
        val user = storedUsers.currentUser(serverId) ?: return
        // Switched to another user meanwhile.
        if (user.accessToken != token || serverSession.accessToken != token) return
        val server = storedServers.server(serverId)

        Timber.i("The server revoked the token of ${user.name}, signing out")
        storedUsers.clearCurrentUser(serverId)
        storedUsers.deleteUser(user.id)
        // #899: the address stays; only while the token is still the one refused.
        active.onSameServer {
            if (it.accessToken == token) it.copy(accessToken = null, userId = null) else it
        }

        withContext(Dispatchers.Main) {
            Toast.makeText(
                    context,
                    context.getString(R.string.ce_session_revoked, server?.name ?: ""),
                    Toast.LENGTH_LONG,
                )
                .show()
        }
    }

    private companion object {
        const val RECHECK_AFTER_MS = 60_000L
    }
}
