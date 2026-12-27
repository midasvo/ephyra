package dev.jdtech.jellyfin.application.settings.port

import dev.jdtech.jellyfin.domain.server.model.AccountKey
import kotlinx.coroutines.flow.Flow

/** #1379: whether a user has turned the server's management off in the app, on this device. */
interface ServerManagementSettings {
    fun isHidden(account: AccountKey): Boolean

    /** [isHidden] when collected, then every change. */
    fun observeHidden(account: AccountKey): Flow<Boolean>
}
