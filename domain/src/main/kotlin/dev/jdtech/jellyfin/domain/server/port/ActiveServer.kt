package dev.jdtech.jellyfin.domain.server.port

import dev.jdtech.jellyfin.domain.common.model.ServerId
import dev.jdtech.jellyfin.domain.common.model.UserId
import dev.jdtech.jellyfin.domain.server.model.AccountKey
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update

/**
 * #899: the server the app talks to and the user it talks as, as one value: which adapter ([type]),
 * where ([baseUrl]), with what ([accessToken]) and for whom ([account]). A request reads it once
 * and uses that one value from start to end, so a switch is never half seen.
 *
 * Every field is nullable, each for a state the app is in today:
 * - [type] null: no server was ever set ([NONE]); the selectors pick Jellyfin then, as before
 *   servers had a type. Otherwise the type as stored (`Server.type`), also one this build has no
 *   adapter for.
 * - [serverId] null: no server, or a client set up without one (the adapter's own tests).
 * - [baseUrl] null: the database has no address for the server.
 * - [accessToken] and [userId] null: nobody is signed in, during the setup or after a sign-out.
 */
data class ActiveServer(
    val type: String? = null,
    val serverId: ServerId? = null,
    val baseUrl: String? = null,
    val accessToken: String? = null,
    val userId: UserId? = null,
) {
    /** The account the requests are made for, null when no server or nobody is signed in. */
    val account: AccountKey?
        get() = if (serverId != null && userId != null) AccountKey(serverId, userId) else null

    /** The token is not printed: this ends up in logs. */
    override fun toString(): String =
        "ActiveServer(type=$type, serverId=${serverId?.value}, baseUrl=$baseUrl, " +
            "accessToken=${if (accessToken == null) "null" else "***"}, userId=${userId?.value})"

    companion object {
        /** Nothing set: the app before the first server, and every start without one. */
        val NONE = ActiveServer()
    }
}

/**
 * CE (#1384): one stretch of time in which the same user of the same server is on. [number] goes up
 * each time another one is put on, so a user who left and came back has a new turn. [atStart] is
 * true for the session the app started with, until anything but the restore of that session puts
 * another user or server on.
 */
data class AccountTurn(val userId: UserId?, val number: Long, val atStart: Boolean = false)

/**
 * #899: holds the [ActiveServer], the only place that does. One instance for the whole app (a
 * singleton in Hilt), read by the server selector (`CurrentMediaServer`), the adapters' HTTP layer,
 * the session keeper and the reachability probe.
 *
 * Each write replaces the whole value at once. [switchTo] puts another server on (adding one,
 * switching to one, the session restore at start); [onSameServer] changes the address, the token or
 * the user of the server in use and cannot change which server that is.
 */
class ActiveServerHolder(initial: ActiveServer = ActiveServer.NONE) {
    private val state = MutableStateFlow(initial)

    /** The value now and every later one. */
    val flow: StateFlow<ActiveServer> = state.asStateFlow()

    /** The value now. Read it once per request and keep that one. */
    val value: ActiveServer
        get() = state.value

    private val lastOfAccount = ConcurrentHashMap<AccountKey, ActiveServer>()

    init {
        remember(initial)
    }

    /** Before the value itself changes, so [lastOf] knows every account that [value] names. */
    private fun remember(server: ActiveServer) {
        server.account?.let { lastOfAccount[it] = server }
    }

    /**
     * CE (#1437): the last value that was on for [account], with the address and token it had then;
     * the value now when [account] is in use. Null when it was not on since the app started. For
     * what still has to be told to an account that was left: the stop of a video.
     */
    fun lastOf(account: AccountKey): ActiveServer? = lastOfAccount[account]

    private val changes = MutableStateFlow(0L)

    /**
     * #1366: goes up each time another server is put on, one with another type or id. A new
     * address, token or user of the same server does not count. A collector of [flow] can miss a
     * server that was on for a moment only; a count read before and compared later cannot. It goes
     * up right after [value] changes.
     */
    val serverChanges: StateFlow<Long> = changes.asStateFlow()

    private val turns = MutableStateFlow(AccountTurn(initial.userId, number = 0L, atStart = true))

    /**
     * CE (#1384): the turn of the user who is on. Every way to another user or server ends it: a
     * login, a switch, a sign-out, a removal. A new address or token does not. It is up to date
     * when the write returns.
     */
    val accountTurn: StateFlow<AccountTurn> = turns.asStateFlow()

    private fun countChange(
        before: ActiveServer,
        after: ActiveServer,
        restoring: Boolean = false,
    ) {
        if (before.type != after.type || before.serverId != after.serverId) {
            changes.update { it + 1 }
        }
        if (before.serverId != after.serverId || before.userId != after.userId) {
            turns.update {
                AccountTurn(after.userId, it.number + 1, atStart = restoring && it.atStart)
            }
        }
    }

    /** Held by each write, so the turns follow the order of the values. */
    private val writing = Any()

    /** CE (#1437): [value] and its turn. Read one by one, a switch could come in between. */
    fun valueAndTurn(): Pair<ActiveServer, AccountTurn> =
        synchronized(writing) { state.value to turns.value }

    /** Puts [server] on, whatever was on before. */
    fun switchTo(server: ActiveServer) {
        synchronized(writing) {
            remember(server)
            countChange(before = state.getAndUpdate { server }, after = server)
        }
    }

    /**
     * Puts [server] on only while [expected] is still on: false, and nothing changed, when
     * something else was put on meanwhile. For the restore of the saved session alone: its first
     * value, and its correction from the database. Until something else ends the turn, what it puts
     * on is still the start ([AccountTurn.atStart]).
     */
    fun switchTo(server: ActiveServer, expected: ActiveServer): Boolean =
        synchronized(writing) {
            if (value == expected) remember(server)
            state.compareAndSet(expected, server).also { done ->
                if (done) countChange(before = expected, after = server, restoring = true)
            }
        }

    /**
     * Changes the address, the token or the user of the server in use, from the value that is on
     * when it applies (no other write comes in between). The type and the server id stay what they
     * are: changing those is a switch.
     */
    fun onSameServer(change: (ActiveServer) -> ActiveServer) {
        synchronized(writing) {
            val before = state.value
            val after = change(before).copy(type = before.type, serverId = before.serverId)
            remember(after)
            state.value = after
            countChange(before, after)
        }
    }
}
