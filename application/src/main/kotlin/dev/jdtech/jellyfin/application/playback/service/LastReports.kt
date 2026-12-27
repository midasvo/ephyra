package dev.jdtech.jellyfin.application.playback.service

import dev.jdtech.jellyfin.domain.server.model.AccountKey
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.withTimeoutOrNull

/**
 * CE (#1437): the last reports the local player still owes a server. Removing a login or a server
 * ends the token those reports are sent with, so it waits for them here first. One for the app;
 * every [PlaybackReporter] adds its own.
 *
 * Cast is not in it: a receiver plays on after a switch, so it has no last report to wait for.
 */
class LastReports {
    private val owed = ConcurrentHashMap<Job, PlaybackOrigin>()

    /** [report] is owed to the account of [origin] until it completes. */
    internal fun expect(report: Job, origin: PlaybackOrigin) {
        owed[report] = origin
        report.invokeOnCompletion { owed.remove(report) }
    }

    /**
     * Returns once the accounts [of] picks are owed nothing, and after [MAX_WAIT_MS] at the latest:
     * a server that does not answer must not hold up a sign-out. Take the account off
     * `ActiveServerHolder` first, which is what ends the player's playback.
     */
    suspend fun awaitSent(of: (AccountKey) -> Boolean) {
        withTimeoutOrNull(MAX_WAIT_MS) {
            while (true) {
                val waiting = owed.filterValues { it.account?.let(of) == true }.keys
                if (waiting.isEmpty()) break
                waiting.joinAll()
            }
        }
    }

    companion object {
        const val MAX_WAIT_MS = 2_000L
    }
}
