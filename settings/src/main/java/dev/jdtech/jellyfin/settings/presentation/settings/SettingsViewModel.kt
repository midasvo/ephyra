package dev.jdtech.jellyfin.settings.presentation.settings

import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.jdtech.jellyfin.application.server.service.AccountPermissions
import dev.jdtech.jellyfin.domain.server.port.ActiveServerHolder
import dev.jdtech.jellyfin.settings.R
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
) : AccountRows(tree) {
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
                                supportedDeviceTypes = listOf(DeviceType.PHONE),
                            ),
                        ),
                ),
                PreferenceGroup(
                    preferences =
                        listOf(
                            pageCategory(
                                SettingsPage.INTERFACE,
                                iconDrawableId = R.drawable.ic_layout_dashboard,
                                supportedDeviceTypes = listOf(DeviceType.PHONE),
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
                        ),
                ),
                // CE (#1463, TV ADR 0010): the TV's first page, in the order of its pages.
                PreferenceGroup(
                    preferences =
                        listOf(
                            pageCategory(
                                SettingsPage.AUDIO_SUBTITLES,
                                iconDrawableId = R.drawable.ic_closed_caption,
                                supportedDeviceTypes = listOf(DeviceType.TV),
                            ),
                            pageCategory(
                                SettingsPage.PLAYBACK,
                                iconDrawableId = R.drawable.ic_play,
                                supportedDeviceTypes = listOf(DeviceType.TV),
                            ),
                            pageCategory(
                                SettingsPage.REMOTE,
                                iconDrawableId = R.drawable.ic_remote,
                                supportedDeviceTypes = listOf(DeviceType.TV),
                            ),
                            pageCategory(
                                SettingsPage.LOOK,
                                iconDrawableId = R.drawable.ic_layout_dashboard,
                                supportedDeviceTypes = listOf(DeviceType.TV),
                            ),
                            pageCategory(
                                SettingsPage.PROFILE,
                                iconDrawableId = R.drawable.ic_user,
                                supportedDeviceTypes = listOf(DeviceType.TV),
                            ),
                            pageCategory(
                                SettingsPage.DEVICE,
                                iconDrawableId = R.drawable.ic_hard_drive,
                                supportedDeviceTypes = listOf(DeviceType.TV),
                            ),
                        ),
                ),
                // CE (#1463): on TV these are on Profile and Device.
                PreferenceGroup(
                    preferences =
                        if (appVariant == AppVariant.PHONE) {
                            listOfNotNull(
                                users,
                                askUserOnStart,
                                profileLock,
                                hideServerManagement(),
                            )
                        } else {
                            emptyList()
                        },
                ),
                PreferenceGroup(
                    preferences =
                        if (appVariant == AppVariant.PHONE) listOf(servers) else emptyList(),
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
            ) +
                // Show the Permissions category only if at least one permission applies on this
                // Android version.
                // On TV it is under Device.
                listOf(
                    PreferenceGroup(
                        preferences =
                            if (appVariant == AppVariant.PHONE) listOfNotNull(permissionsPage)
                            else emptyList(),
                    ),
                ) +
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
