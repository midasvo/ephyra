package dev.jdtech.jellyfin.application.server.service

import dev.jdtech.jellyfin.domain.server.model.AccountKey
import dev.jdtech.jellyfin.domain.server.model.ServerException
import dev.jdtech.jellyfin.domain.server.model.UserPermissions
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

    private fun Held?.of(account: AccountKey?): UserPermissions =
        this?.takeIf { it.account == account }?.permissions ?: UserPermissions.NONE

    /**
     * Asks the server and gives [value] after it. An answer that is for another account than the
     * one in use, because of a switch meanwhile, is dropped.
     *
     * @throws ServerException when the server cannot say; what was known stays.
     */
    suspend fun refresh(): UserPermissions {
        val account = active.value.account ?: return UserPermissions.NONE
        val granted = server.permissions.permissions()
        if (granted.userId == account.userId && active.value.account == account) {
            held.value = Held(account, granted.permissions)
        }
        return value
    }
}
