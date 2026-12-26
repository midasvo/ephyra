package dev.jdtech.jellyfin.application.server.service

import dev.jdtech.jellyfin.application.settings.port.ServerManagementSettings
import dev.jdtech.jellyfin.domain.server.port.ActiveServerHolder
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf

/**
 * CE (#1379): whether the app offers the management of the server in use: to an administrator who
 * has not hidden it on this device. Every way in to it asks this. [AccountPermissions] stays the
 * place for what the server allows, which hiding does not change.
 */
class ServerManagement(
    private val permissions: AccountPermissions,
    private val active: ActiveServerHolder,
    private val settings: ServerManagementSettings,
) {
    /** Whether it is offered now. */
    val offered: Boolean
        get() {
            val account = active.value.account ?: return false
            return permissions.value.administrator && !settings.isHidden(account)
        }

    /** [offered] now and every later change. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val flow: Flow<Boolean> =
        combine(
                permissions.flow,
                active.flow.flatMapLatest { server ->
                    server.account?.let(settings::observeHidden) ?: flowOf(false)
                },
            ) { _, _ ->
                // Read anew: after a switch one of the two can still be of the account before.
                offered
            }
            .distinctUntilChanged()
}
