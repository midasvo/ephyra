package dev.jdtech.jellyfin.settings.presentation.settings

import dagger.hilt.android.lifecycle.HiltViewModel
import dev.jdtech.jellyfin.settings.R
import dev.jdtech.jellyfin.settings.presentation.models.PreferenceGroup
import dev.jdtech.jellyfin.settings.presentation.models.PreferenceIntInput
import dev.jdtech.jellyfin.settings.presentation.models.PreferenceSelect
import dev.jdtech.jellyfin.settings.presentation.models.PreferenceSwitch
import javax.inject.Inject

/**
 * The Subtitle style page under Player, as a list of settings. Only the TV opens it; the phone has
 * its own subtitle style screen (`SubtitleStyleViewModel`).
 */
@HiltViewModel
class SubtitleStyleSettingsViewModel @Inject constructor(tree: SettingsTree) :
    SettingsPageViewModel(tree) {

    override val groups: List<PreferenceGroup> =
        listOf(
            PreferenceGroup(
                preferences =
                    listOf(
                        PreferenceSelect(
                            // No icon (#1463): it was the only one on the page, and the
                            // six rows under it were indented for an icon they do not have.
                            nameStringResource = R.string.subtitle_foreground_color,
                            backendPreference = appPreferences.subtitleForegroundColor,
                            options = R.array.subtitle_foreground_colors,
                            optionValues = R.array.subtitle_foreground_color_values,
                        ),
                        PreferenceSelect(
                            nameStringResource = R.string.subtitle_background_color,
                            backendPreference = appPreferences.subtitleBackgroundColor,
                            options = R.array.subtitle_background_colors,
                            optionValues = R.array.subtitle_background_color_values,
                        ),
                        PreferenceSelect(
                            nameStringResource = R.string.subtitle_edge_type,
                            backendPreference = appPreferences.subtitleEdgeType,
                            options = R.array.subtitle_edge_types,
                            optionValues = R.array.subtitle_edge_type_values,
                        ),
                        PreferenceSelect(
                            nameStringResource = R.string.subtitle_edge_color,
                            backendPreference = appPreferences.subtitleEdgeColor,
                            options = R.array.subtitle_edge_colors,
                            optionValues = R.array.subtitle_edge_color_values,
                        ),
                        PreferenceSelect(
                            nameStringResource = R.string.subtitle_font_family,
                            backendPreference = appPreferences.subtitleFontFamily,
                            options = R.array.subtitle_font_families,
                            optionValues = R.array.subtitle_font_family_values,
                        ),
                        PreferenceIntInput(
                            nameStringResource = R.string.subtitle_font_scale,
                            backendPreference = appPreferences.subtitleFontScale,
                            suffixRes = R.string.subtitle_font_scale_suffix,
                            choices = listOf(50, 75, 100, 125, 150, 175, 200),
                        ),
                        PreferenceSwitch(
                            nameStringResource = R.string.subtitle_override_embedded_styles,
                            descriptionStringRes =
                                R.string.subtitle_override_embedded_styles_summary,
                            backendPreference = appPreferences.subtitleOverrideEmbeddedStyles,
                        ),
                    ),
            ),
        )
}
