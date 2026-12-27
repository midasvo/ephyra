package dev.jdtech.jellyfin.application.server.service

import dev.jdtech.jellyfin.domain.server.model.AccountKey
import dev.jdtech.jellyfin.domain.server.model.ServerException
import dev.jdtech.jellyfin.domain.server.model.UserPermissions
import dev.jdtech.jellyfin.domain.server.port.ActiveServer
import dev.jdtech.jellyfin.domain.server.port.ActiveServerHolder
import dev.jdtech.jellyfin.domain.server.port.MediaServer
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * CE (#1379): what the user of the account in use may do on its server, as the server last said.
 * [UserPermissions.NONE] until it has, and right after a switch: one account's permissions are
 * never another's. Kept in memory only, so a start without the server shows nothing of them.
 *
 * One instance for the app (a singleton in Hilt). `AccountPermissionsRefresher` in `core` calls
 * [refresh] when the app starts, comes back to the foreground or changes account.
 */
class AccountPermissions(
    private val server: MediaServer,
    private val active: ActiveServerHolder,
) {
    private data class Held(val account: AccountKey, val permissions: UserPermissions)

    private val held = MutableStateFlow<Held?>(null)

    /** The permissions now and every later change. */
    val flow: Flow<UserPermissions> =
        combine(held, active.flow) { held, active -> held.of(active.account) }
            .distinctUntilChanged()

    /** The permissions now. */
    val value: UserPermissions
        get() = held.value.of(active.value.account)

    /** The permissions of [account]: [UserPermissions.NONE] when what is known is of another. */
    fun of(account: AccountKey): UserPermissions = held.value.of(account)

    private fun Held?.of(account: AccountKey?): UserPermissions =
        this?.takeIf { it.account == account }?.permissions ?: UserPermissions.NONE

    /**
     * Asks the server of [on] and gives what it said. An answer that is not for the account in use
     * by then, because of a switch meanwhile, is dropped: that gives [UserPermissions.NONE], never
     * what was known before. To act on the answer, act on that same [on] ([MediaServer.at]).
     *
     * @throws ServerException when the server cannot say; what was known stays.
     */
    suspend fun refresh(on: ActiveServer = active.value): UserPermissions {
        val account = on.account ?: return UserPermissions.NONE
        val granted = server.at(on).permissions.permissions()
        if (granted.userId != account.userId || active.value.account != account) {
            return UserPermissions.NONE
        }
        held.value = Held(account, granted.permissions)
        return granted.permissions
    }
}
