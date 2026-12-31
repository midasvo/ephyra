package dev.jdtech.jellyfin.settings.presentation.settings

import android.content.Context
import android.os.Build
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.jdtech.jellyfin.settings.R
import dev.jdtech.jellyfin.settings.domain.models.PermissionDefinitions
import dev.jdtech.jellyfin.settings.presentation.enums.AppVariant
import dev.jdtech.jellyfin.settings.presentation.models.PreferenceCategory
import dev.jdtech.jellyfin.settings.presentation.models.PreferenceGroup
import dev.jdtech.jellyfin.settings.presentation.models.PreferenceSwitch
import javax.inject.Inject

/**
 * The rows about who uses the app and where it gets its media, each defined once here. The phone
 * has them on its first page ([SettingsViewModel]); the TV on Profile and on Device (#1463).
 */
open class AccountRows(tree: SettingsTree) : SettingsPageViewModel(tree) {
    /** No page by itself: a page shows these rows. */
    override val groups: List<PreferenceGroup>
        get() = emptyList()

    val users: PreferenceCategory =
        screenCategory(
            R.string.users,
            SettingsEvent.NavigateToUsers,
            iconDrawableId = R.drawable.ic_user,
        )

    val askUserOnStart =
        PreferenceSwitch(
            nameStringResource = R.string.pref_ask_user_on_start,
            descriptionStringRes = R.string.pref_ask_user_on_start_summary,
            backendPreference = appPreferences.askUserOnStart,
        )

    /** CE (#299). Profile lock on phone, where it can be a pattern (#330). */
    val profileLock: PreferenceCategory =
        screenCategory(
            if (appVariant == AppVariant.TV) R.string.ce_settings_profile_pin
            else R.string.ce_settings_profile_lock,
            SettingsEvent.NavigateToProfilePin,
            descriptionStringRes = R.string.ce_settings_profile_pin_summary,
            iconDrawableId = R.drawable.ic_lock,
        )

    val servers: PreferenceCategory =
        screenCategory(
            R.string.settings_category_servers,
            SettingsEvent.NavigateToServers,
            iconDrawableId = R.drawable.ic_server,
        )

    /** The row to the Permissions page, when a permission applies on this Android version. */
    val permissionsPage: PreferenceCategory? =
        if (PermissionDefinitions.all.any { Build.VERSION.SDK_INT >= it.minSdk }) {
            pageCategory(SettingsPage.PERMISSIONS, iconDrawableId = R.drawable.ic_shield_check)
        } else {
            null
        }
}

/** TV: who is watching, and the lock on this profile. */
@HiltViewModel
class ProfileSettingsViewModel @Inject constructor(tree: SettingsTree) : AccountRows(tree) {
    override val groups: List<PreferenceGroup> = onTv {
        listOf(PreferenceGroup(preferences = listOf(users, askUserOnStart, profileLock)))
    }
}

/**
 * TV: what is about this device and not about who is watching, and the settings for when something
 * is wrong. The pages under it are the expert ones (TV ADR 0010).
 */
@HiltViewModel
class DeviceSettingsViewModel
@Inject
constructor(@ApplicationContext context: Context, tree: SettingsTree) : AccountRows(tree) {
    private val language = rowsOf(LanguageRows(tree))
    private val look = rowsOf(InterfaceRows(context, tree))

    override val groups: List<PreferenceGroup> = onTv {
        listOf(
            // A group of its own: it has an icon, and a row under it would be indented for one.
            pick(language.languageGroups, R.string.app_language),
            pick(
                look.interfaceGroups,
                R.string.pref_tv_watch_next,
                R.string.pref_tv_screensaver_title,
            ),
            PreferenceGroup(preferences = listOf(servers)),
            PreferenceGroup(
                preferences =
                    listOfNotNull(
                        pageCategory(SettingsPage.OUTPUT),
                        pageCategory(SettingsPage.NETWORK),
                        pageCategory(SettingsPage.CACHE),
                        permissionsPage?.copy(iconDrawableId = null),
                    ),
            ),
        )
    }
}
