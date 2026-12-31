package dev.jdtech.jellyfin.settings.presentation.settings

import android.content.Context
import android.os.Build
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.jdtech.jellyfin.settings.R
import dev.jdtech.jellyfin.settings.domain.WideWindow
import dev.jdtech.jellyfin.settings.presentation.enums.AppVariant
import dev.jdtech.jellyfin.settings.presentation.enums.DeviceType
import dev.jdtech.jellyfin.settings.presentation.models.PreferenceCategory
import dev.jdtech.jellyfin.settings.presentation.models.PreferenceGroup
import dev.jdtech.jellyfin.settings.presentation.models.PreferenceIntInput
import dev.jdtech.jellyfin.settings.presentation.models.PreferenceSelect
import dev.jdtech.jellyfin.settings.presentation.models.PreferenceSwitch
import dev.jdtech.jellyfin.settings.presentation.models.ServerFeature
import javax.inject.Inject

/**
 * The rows about how the app looks and what its pages show, each defined once here. The phone shows
 * them all on its Interface page ([InterfaceSettingsViewModel]); the TV has them on Appearance and
 * on Device (#1463).
 */
open class InterfaceRows(context: Context, tree: SettingsTree) : SettingsPageViewModel(tree) {
    /** No page by itself: a page shows [interfaceGroups], or takes rows from it. */
    override val groups: List<PreferenceGroup>
        get() = emptyList()

    /** CE (#622): only where an item page can get a wide window, see [WideWindow]. */
    private val sideBackdropDeviceTypes =
        if (appVariant == AppVariant.PHONE && WideWindow.isPossible(context)) {
            listOf(DeviceType.PHONE)
        } else {
            emptyList()
        }

    val interfaceGroups: List<PreferenceGroup> =
        listOf(
            PreferenceGroup(
                nameStringResource = R.string.settings_category_appearance,
                preferences =
                    listOf(
                        PreferenceSelect(
                            nameStringResource = R.string.theme,
                            supportedDeviceTypes = listOf(DeviceType.PHONE),
                            backendPreference = appPreferences.theme,
                            onUpdate = { value ->
                                send(SettingsEvent.UpdateTheme(value ?: "system"))
                            },
                            options = R.array.theme,
                            optionValues = R.array.theme_values,
                        ),
                        // CE (#1451): the phone app follows the system's display size.
                        PreferenceSelect(
                            nameStringResource = R.string.ce_pref_interface_size,
                            descriptionStringRes = R.string.ce_pref_interface_size_summary,
                            supportedDeviceTypes = listOf(DeviceType.TV),
                            backendPreference = appPreferences.interfaceSize,
                            options = R.array.ce_interface_size,
                            optionValues = R.array.ce_interface_size_values,
                        ),
                        // CE (#1240)
                        PreferenceSelect(
                            nameStringResource = R.string.ce_pref_poster_size,
                            descriptionStringRes = R.string.ce_pref_poster_size_summary,
                            backendPreference = appPreferences.posterSize,
                            options = R.array.ce_poster_size,
                            optionValues = R.array.ce_poster_size_values,
                        ),
                        PreferenceSwitch(
                            nameStringResource = R.string.dynamic_colors,
                            descriptionStringRes = R.string.dynamic_colors_summary,
                            enabled = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S,
                            supportedDeviceTypes = listOf(DeviceType.PHONE),
                            backendPreference = appPreferences.dynamicColors,
                        ),
                        PreferenceSwitch(
                            nameStringResource = R.string.ce_pref_side_backdrop,
                            descriptionStringRes = R.string.ce_pref_side_backdrop_summary,
                            supportedDeviceTypes = sideBackdropDeviceTypes,
                            backendPreference = appPreferences.sideBackdrop,
                        ),
                        PreferenceSwitch(
                            nameStringResource = R.string.pref_tv_theme_music,
                            descriptionStringRes = R.string.pref_tv_theme_music_summary,
                            supportedDeviceTypes = listOf(DeviceType.TV),
                            backendPreference = appPreferences.tvThemeMusic,
                            serverFeature = ServerFeature.THEME_SONGS,
                        ),
                    ),
            ),
            PreferenceGroup(
                nameStringResource = R.string.home,
                preferences =
                    listOf(
                        // CE (#142): the rows, their order and which are shown, per user and
                        // server. Replaces the Display ... switches, which it migrates.
                        PreferenceCategory(
                            nameStringResource = R.string.home_rows,
                            descriptionStringRes = R.string.home_rows_summary,
                            onClick = { send(SettingsEvent.NavigateToHomeRows) },
                        ),
                        PreferenceIntInput(
                            nameStringResource = R.string.home_next_up_max_days,
                            descriptionStringRes = R.string.home_next_up_max_days_summary,
                            backendPreference = appPreferences.homeNextUpMaxDays,
                            suffixRes = R.string.home_next_up_max_days_suffix,
                            suffixPluralsRes = R.plurals.ce_days_count,
                            zeroLabelRes = R.string.ce_number_no_limit,
                            choices = listOf(0, 7, 14, 30, 60, 90, 180, 365),
                        ),
                        // CE (#608), and on the phone the header of the episode page follows it
                        // (#630). TV has no episode page, so it keeps the shorter text.
                        PreferenceSwitch(
                            nameStringResource = R.string.ce_pref_home_episode_images,
                            descriptionStringRes =
                                R.string.ce_pref_home_episode_images_summary_phone,
                            supportedDeviceTypes = listOf(DeviceType.PHONE),
                            backendPreference = appPreferences.homeEpisodeImages,
                        ),
                        PreferenceSwitch(
                            nameStringResource = R.string.ce_pref_home_episode_images,
                            descriptionStringRes = R.string.ce_pref_home_episode_images_summary,
                            supportedDeviceTypes = listOf(DeviceType.TV),
                            backendPreference = appPreferences.homeEpisodeImages,
                        ),
                        PreferenceSwitch(
                            nameStringResource = R.string.pref_tv_watch_next,
                            descriptionStringRes = R.string.pref_tv_watch_next_summary,
                            supportedDeviceTypes = listOf(DeviceType.TV),
                            backendPreference = appPreferences.tvWatchNext,
                        ),
                        // CE (#1463): source, interval and clock of the app's screensaver.
                        PreferenceCategory(
                            nameStringResource = R.string.pref_tv_screensaver_title,
                            supportedDeviceTypes = listOf(DeviceType.TV),
                            onClick = { send(SettingsEvent.NavigateToScreensaverSettings) },
                        ),
                    ),
            ),
            PreferenceGroup(
                preferences =
                    listOf(
                        PreferenceSwitch(
                            nameStringResource = R.string.pref_show_favorites_tab,
                            descriptionStringRes = R.string.pref_show_favorites_tab_summary,
                            supportedDeviceTypes = listOf(DeviceType.PHONE),
                            backendPreference = appPreferences.showFavoritesTab,
                        ),
                        // CE (#1463): the TV has a menu at the side, no tabs and no navigation bar.
                        PreferenceSwitch(
                            nameStringResource = R.string.ce_pref_tv_show_favorites,
                            descriptionStringRes = R.string.ce_pref_tv_show_favorites_summary,
                            supportedDeviceTypes = listOf(DeviceType.TV),
                            backendPreference = appPreferences.showFavoritesTab,
                        ),
                        // CE (#618)
                        PreferenceSwitch(
                            nameStringResource = R.string.ce_pref_hide_spoilers,
                            descriptionStringRes = R.string.ce_pref_hide_spoilers_summary,
                            backendPreference = appPreferences.hideSpoilers,
                        ),
                        // CE (#332): what the movie, show and episode pages show, on a page of its
                        // own (DetailPagesSettingsViewModel).
                        pageCategory(
                            SettingsPage.DETAIL_PAGES,
                            descriptionStringRes = R.string.ce_settings_detail_pages_summary,
                        ),
                    ),
            ),
        )
}

/** The phone's Interface page: appearance, Home and the switches for what pages show. */
@HiltViewModel
class InterfaceSettingsViewModel
@Inject
constructor(@ApplicationContext context: Context, tree: SettingsTree) :
    InterfaceRows(context, tree) {
    override val groups: List<PreferenceGroup> = onPhone { interfaceGroups }
}

/** TV: sizes, Home and what the pages show. */
@HiltViewModel
class LookSettingsViewModel
@Inject
constructor(@ApplicationContext context: Context, tree: SettingsTree) :
    InterfaceRows(context, tree) {
    override val groups: List<PreferenceGroup> = onTv {
        listOf(
            pick(
                interfaceGroups,
                R.string.ce_pref_interface_size,
                R.string.ce_pref_poster_size,
                R.string.pref_tv_theme_music,
            ),
            pick(
                interfaceGroups,
                R.string.home_rows,
                R.string.home_next_up_max_days,
                R.string.ce_pref_home_episode_images,
                title = R.string.home,
            ),
            pick(
                interfaceGroups,
                R.string.ce_pref_tv_show_favorites,
                R.string.ce_pref_hide_spoilers,
                R.string.ce_settings_detail_pages,
            ),
        )
    }
}
