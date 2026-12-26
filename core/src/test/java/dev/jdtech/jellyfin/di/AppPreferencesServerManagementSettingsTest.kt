package dev.jdtech.jellyfin.di

import android.app.Application
import android.content.Context
import dev.jdtech.jellyfin.domain.common.model.toServerId
import dev.jdtech.jellyfin.domain.common.model.toUserId
import dev.jdtech.jellyfin.domain.server.model.AccountKey
import dev.jdtech.jellyfin.settings.domain.AppPreferences
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.junit.jupiter.RobolectricExtension

/** CE (#1379): the switch [AppPreferencesServerManagementSettings] reads, one for each account. */
@ExtendWith(RobolectricExtension::class)
@Config(sdk = [34], application = Application::class)
class AppPreferencesServerManagementSettingsTest {
    private val preferences =
        AppPreferences(
            RuntimeEnvironment.getApplication()
                .getSharedPreferences("management", Context.MODE_PRIVATE),
        )
    private val settings = AppPreferencesServerManagementSettings(preferences)
    private val account = AccountKey("server".toServerId(), "one".toUserId())

    @Test
    fun `it is shown until the account hides it, and then for the others`() = runTest {
        assertFalse(settings.isHidden(account))

        preferences.setValue(preferences.hideServerManagement(account), true)

        assertTrue(settings.isHidden(account))
        assertTrue(settings.observeHidden(account).first())
        assertFalse(settings.isHidden(account.copy(userId = "two".toUserId())))
        assertFalse(settings.isHidden(account.copy(serverId = "other".toServerId())))
    }
}
