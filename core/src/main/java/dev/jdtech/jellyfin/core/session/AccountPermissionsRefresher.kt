package dev.jdtech.jellyfin.core.session

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import dev.jdtech.jellyfin.application.server.port.ServerAvailability
import dev.jdtech.jellyfin.application.server.service.AccountPermissions
import dev.jdtech.jellyfin.domain.server.port.ActiveServerHolder
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * CE (#1379): keeps [AccountPermissions] in step with the server: asks at the start of the app, on
 * every return to the foreground, for another account, and once more when a server that did not
 * answer is found back.
 */
@Singleton
class AccountPermissionsRefresher
@Inject
constructor(
    private val permissions: AccountPermissions,
    private val active: ActiveServerHolder,
    private val availability: ServerAvailability,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var started = false

    /** Whether the last question got no answer. */
    @Volatile private var unanswered = false

    /** Safe to call more than once. */
    fun start() {
        if (started) return
        started = true
        scope.launch {
            ProcessLifecycleOwner.get().lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                keepUpToDate()
            }
        }
    }

    /** Apart from [start] for the tests. Never returns. */
    internal suspend fun keepUpToDate() {
        merge(
                active.flow.map { it.account }.distinctUntilChanged().map {},
                availability.serverConfirmed.filter { unanswered },
            )
            .collectLatest { refresh() }
    }

    private suspend fun refresh() {
        // Also when a switch cancels the question: the next one sets it again.
        unanswered = true
        try {
            permissions.refresh()
            unanswered = false
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.w(e, "Could not ask what the user may do")
        }
    }
}
