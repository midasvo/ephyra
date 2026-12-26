package dev.jdtech.jellyfin.testing

import dev.jdtech.jellyfin.application.settings.port.ServerManagementSettings
import dev.jdtech.jellyfin.domain.server.model.AccountKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** #1379: [ServerManagementSettings] in memory, set through [hidden]. */
class FakeServerManagementSettings : ServerManagementSettings {
    /** The accounts that hid it. */
    val hidden = MutableStateFlow<Set<AccountKey>>(emptySet())

    override fun isHidden(account: AccountKey): Boolean = account in hidden.value

    override fun observeHidden(account: AccountKey): Flow<Boolean> =
        hidden.map { account in it }.distinctUntilChanged()
}
