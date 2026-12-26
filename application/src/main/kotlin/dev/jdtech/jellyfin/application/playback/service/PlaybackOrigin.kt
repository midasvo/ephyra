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
class PlaybackOrigin(private val active: ActiveServerHolder, account: AccountKey? = null) {
    @Volatile
    var account: AccountKey? = account
        private set

    /** The number of the turn [account] was in use in; `null` when it was given. */
    @Volatile private var turn: Long? = null

    init {
        if (account == null) takeInUse()
    }

    private fun takeInUse(): AccountKey? {
        val (now, turn) = active.valueAndTurn()
        return now.account?.also {
            this.turn = turn.number
            account = it
        }
    }

    /** Where a report goes now: the account of this playback, at the address it had last. */
    fun server(): ActiveServer =
        checkNotNull(serverOrNull()) { "An account that was in use has a server" }

    /** [server], or `null` while the [account] has not been in use since the app started. */
    fun serverOrNull(): ActiveServer? {
        val origin = account ?: takeInUse() ?: return active.value
        return active.lastOf(origin)
    }

    /**
     * Whose a new stream for this playback is: this account's, else that of the user in use when
     * they are on the same server. `null` when neither can be asked. The stream is reported for the
     * account it was asked for as.
     */
    fun ofNewStream(): PlaybackOrigin? =
        if (serverOrNull() != null) this
        else PlaybackOrigin(active).takeIf { it.account?.serverId == account?.serverId }

    /**
     * Whether another server or user has been on since, or nobody was signed in: also when this
     * account is back already.
     */
    val isLeft: Boolean
        get() {
            val origin = account ?: takeInUse() ?: return false
            val began = turn ?: return active.value.account != origin
            return active.accountTurn.value.number > began
        }

    /** Returns once the account [isLeft]. A new address or token starts no new turn. */
    suspend fun awaitLeft() {
        active.accountTurn.first { isLeft }
    }
}
