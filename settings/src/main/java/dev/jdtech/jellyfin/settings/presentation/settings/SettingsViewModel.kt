package dev.jdtech.jellyfin.settings.presentation.settings

import android.os.Build
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.jdtech.jellyfin.application.server.service.AccountPermissions
import dev.jdtech.jellyfin.domain.server.port.ActiveServerHolder
import dev.jdtech.jellyfin.settings.R
import dev.jdtech.jellyfin.settings.domain.models.PermissionDefinitions
import dev.jdtech.jellyfin.settings.presentation.enums.AppVariant
import dev.jdtech.jellyfin.settings.presentation.enums.DeviceType
import dev.jdtech.jellyfin.settings.presentation.models.PreferenceGroup
import dev.jdtech.jellyfin.settings.presentation.models.PreferenceSwitch
import javax.inject.Inject
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/**
 * The top settings page: a row per page below it ([SettingsPage]), the rows that open Users,
 * Servers, the profile lock and About, the Ask for user on start switch and, for an administrator,
 * Hide server management. Each page below has its own view model (#969).
 */
@HiltViewModel
class SettingsViewModel
@Inject
constructor(
    tree: SettingsTree,
    private val permissions: AccountPermissions,
    private val active: ActiveServerHolder,
) : SettingsPageViewModel(tree) {
    init {
        // The server can answer, or the account change, while the page is open.
        viewModelScope.launch {
            combine(permissions.flow, active.flow) { allowed, server -> allowed to server.account }
                .distinctUntilChanged()
                .drop(1)
                .collect { loadPreferences() }
        }
    }

    /**
     * CE (#1379): for an administrator, also when it is on: it is the way back. Phone only, as the
     * management is.
     */
    private fun hideServerManagement(): PreferenceSwitch? =
        active.value.account
            ?.takeIf { permissions.value.administrator }
            ?.let { account ->
                PreferenceSwitch(
                    nameStringResource = R.string.ce_pref_hide_server_management,
                    descriptionStringRes = R.string.ce_pref_hide_server_management_summary,
                    supportedDeviceTypes = listOf(DeviceType.PHONE),
                    backendPreference = appPreferences.hideServerManagement(account),
                )
            }

    override val groups: List<PreferenceGroup>
        get() =
            listOf(
                PreferenceGroup(
                    preferences =
                        listOf(
                            pageCategory(
                                SettingsPage.LANGUAGE,
                                iconDrawableId = R.drawable.ic_languages,
                            ),
                        ),
                ),
                PreferenceGroup(
                    preferences =
                        listOf(
                            pageCategory(
                                SettingsPage.INTERFACE,
                                iconDrawableId = R.drawable.ic_layout_dashboard,
                            ),
                        ),
                ),
                PreferenceGroup(
                    preferences =
                        listOf(
                            pageCategory(
                                SettingsPage.PLAYER,
                                iconDrawableId = R.drawable.ic_play,
                                supportedDeviceTypes = listOf(DeviceType.PHONE),
                            ),
                            // CE (#1463): the TV has the player's rows on pages of its own.
                            pageCategory(
                                SettingsPage.PLAYBACK,
                                iconDrawableId = R.drawable.ic_play,
                                supportedDeviceTypes = listOf(DeviceType.TV),
                            ),
                        ),
                ),
                PreferenceGroup(
                    preferences =
                        listOf(
                            pageCategory(
                                SettingsPage.REMOTE,
                                iconDrawableId = R.drawable.ic_remote,
                                supportedDeviceTypes = listOf(DeviceType.TV),
                            ),
                        ),
                ),
                PreferenceGroup(
                    preferences =
                        listOfNotNull(
                            screenCategory(
                                R.string.users,
                                SettingsEvent.NavigateToUsers,
                                iconDrawableId = R.drawable.ic_user,
                            ),
                            PreferenceSwitch(
                                nameStringResource = R.string.pref_ask_user_on_start,
                                descriptionStringRes = R.string.pref_ask_user_on_start_summary,
                                backendPreference = appPreferences.askUserOnStart,
                            ),
                            // CE (#299). Profile lock on phone, where it can be a pattern (#330).
                            screenCategory(
                                if (appVariant == AppVariant.TV) R.string.ce_settings_profile_pin
                                else R.string.ce_settings_profile_lock,
                                SettingsEvent.NavigateToProfilePin,
                                descriptionStringRes = R.string.ce_settings_profile_pin_summary,
                                iconDrawableId = R.drawable.ic_lock,
                            ),
                            hideServerManagement(),
                        ),
                ),
                PreferenceGroup(
                    preferences =
                        listOf(
                            screenCategory(
                                R.string.settings_category_servers,
                                SettingsEvent.NavigateToServers,
                                iconDrawableId = R.drawable.ic_server,
                            ),
                        ),
                ),
                PreferenceGroup(
                    preferences =
                        listOf(
                            pageCategory(
                                SettingsPage.DOWNLOADS,
                                iconDrawableId = R.drawable.ic_download,
                                supportedDeviceTypes = listOf(DeviceType.PHONE),
                            ),
                        ),
                ),
                PreferenceGroup(
                    preferences =
                        listOf(
                            pageCategory(
                                SettingsPage.NETWORK,
                                iconDrawableId = R.drawable.ic_network,
                                supportedDeviceTypes = listOf(DeviceType.PHONE),
                            ),
                        ),
                ),
                PreferenceGroup(
                    preferences =
                        listOf(
                            pageCategory(
                                SettingsPage.CACHE,
                                iconDrawableId = R.drawable.ic_hard_drive,
                                supportedDeviceTypes = listOf(DeviceType.PHONE),
                            ),
                        ),
                ),
                // CE (#1463): on TV, Network and Cache are under Device, with the player's
                // output. They are for when something is wrong, not for every day.
                PreferenceGroup(
                    preferences =
                        listOf(
                            pageCategory(
                                SettingsPage.DEVICE,
                                iconDrawableId = R.drawable.ic_hard_drive,
                                supportedDeviceTypes = listOf(DeviceType.TV),
                            ),
                        ),
                ),
            ) +
                // Show the Permissions category only if at least one permission applies on this
                // Android version.
                (if (PermissionDefinitions.all.any { Build.VERSION.SDK_INT >= it.minSdk }) {
                    listOf(
                        PreferenceGroup(
                            preferences =
                                listOf(
                                    pageCategory(
                                        SettingsPage.PERMISSIONS,
                                        iconDrawableId = R.drawable.ic_shield_check,
                                    ),
                                ),
                        ),
                    )
                } else {
                    emptyList()
                }) +
                listOf(
                    PreferenceGroup(
                        preferences =
                            listOf(
                                screenCategory(
                                    R.string.about,
                                    SettingsEvent.NavigateToAbout,
                                    iconDrawableId = R.drawable.ic_info,
                                ),
                            ),
                    ),
                )
}
