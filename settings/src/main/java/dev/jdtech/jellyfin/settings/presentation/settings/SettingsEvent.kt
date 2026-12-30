package dev.jdtech.jellyfin.settings.presentation.settings

import android.content.Intent

sealed interface SettingsEvent {
    data object NavigateToUsers : SettingsEvent

    data object NavigateToServers : SettingsEvent

    data object NavigateToAbout : SettingsEvent

    data class NavigateToSettings(val indexes: List<Int>) : SettingsEvent

    data class NavigateToSettingsFileEdit(val filePath: String) : SettingsEvent

    data class UpdateTheme(val theme: String) : SettingsEvent

    data class LaunchIntent(val intent: Intent) : SettingsEvent

    data object NavigateToSubtitleStyle : SettingsEvent

    // CE (#142)
    data object NavigateToHomeRows : SettingsEvent

    data object RestartActivity : SettingsEvent

    // CE (#299)
    data object NavigateToProfilePin : SettingsEvent

    // CE (#331)
    data object NavigateToExternalRatings : SettingsEvent

    /**
     * CE (#1463): the TV's screensaver settings. Android opens them from its own screensaver page,
     * which some TVs hide; this is the way in from the app.
     */
    data object NavigateToScreensaverSettings : SettingsEvent

    /** The Clear cache row did its work. */
    data object CacheCleared : SettingsEvent
}
