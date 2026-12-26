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
 *
 * A playback that something else started (Cast: another device, or the app before a restart) gives
 * its [account].
 */
class PlaybackOrigin(
    private val active: ActiveServerHolder,
    account: AccountKey? = active.value.account,
) {
    @Volatile
    var account: AccountKey? = account
        private set

    /** Where a report goes now: the account of this playback, at the address it had last. */
    fun server(): ActiveServer =
        checkNotNull(serverOrNull()) { "An account that was in use has a server" }

    /** [server], or `null` while the [account] has not been in use since the app started. */
    fun serverOrNull(): ActiveServer? {
        val now = active.value
        val origin = account ?: now.account?.also { account = it } ?: return now
        return active.lastOf(origin)
    }

    /**
     * Where a new stream for this playback is asked: [serverOrNull], else as the user in use when
     * that is one of the same server. `null` when neither can be asked.
     */
    fun streamServer(): ActiveServer? =
        serverOrNull() ?: active.value.takeIf { it.serverId == account?.serverId }

    /** Returns once another server or user is in use, or nobody is signed in any more. */
    suspend fun awaitLeft() {
        active.flow.first {
            serverOrNull()
            account != null && it.account != account
        }
    }
}
