package dev.jdtech.jellyfin.application.playback.service

import dev.jdtech.jellyfin.domain.server.model.AccountKey
import dev.jdtech.jellyfin.domain.server.port.ActiveServer
import dev.jdtech.jellyfin.domain.server.port.ActiveServerHolder
import kotlinx.coroutines.flow.first

/**
 * CE (#1437): the server and the user a playback was started with: those in use when this is made,
 * or the first ones after it when nobody was signed in. What is reported of the playback goes
 * there, also when another server or user is in use by then.
 *
 * Another address or token of the same account is still that account, so the reports follow it.
 */
class PlaybackOrigin(private val active: ActiveServerHolder) {
    @Volatile private var account: AccountKey? = active.value.account

    /** Where a report goes now: the account of this playback, at the address it had last. */
    fun server(): ActiveServer {
        val now = active.value
        val origin = account ?: now.account?.also { account = it } ?: return now
        return checkNotNull(active.lastOf(origin)) { "An account that was in use has a server" }
    }

    /** Returns once another server or user is in use, or nobody is signed in any more. */
    suspend fun awaitLeft() {
        active.flow.first {
            server()
            account != null && it.account != account
        }
    }
}
