package dev.jdtech.jellyfin.settings.presentation.settings

import android.content.Context
import android.os.Build
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.jdtech.jellyfin.settings.R
import dev.jdtech.jellyfin.settings.domain.AppPreferences
import dev.jdtech.jellyfin.settings.presentation.enums.DeviceType
import dev.jdtech.jellyfin.settings.presentation.models.PreferenceAppLanguage
import dev.jdtech.jellyfin.settings.presentation.models.PreferenceGroup
import dev.jdtech.jellyfin.settings.presentation.models.PreferenceSelect
import javax.inject.Inject

/**
 * The rows about languages, each defined once here. The phone shows them all on its Language page
 * ([LanguageSettingsViewModel]); the TV has them on Audio and subtitles and on Device (#1463).
 */
open class LanguageRows(tree: SettingsTree) : SettingsPageViewModel(tree) {
    /** No page by itself: a page shows [languageGroups], or takes rows from it. */
    override val groups: List<PreferenceGroup>
        get() = emptyList()

    val languageGroups: List<PreferenceGroup> =
        listOf(
            PreferenceGroup(
                preferences =
                    listOf(
                        PreferenceAppLanguage(
                            nameStringResource = R.string.app_language,
                            iconDrawableId = R.drawable.ic_languages,
                            enabled = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU,
                            supportedDeviceTypes = listOf(DeviceType.PHONE),
                        ),
                        // CE (#1463): the TV lists the languages in its pane. Before Android 13
                        // an app cannot set its own language, and a row that does nothing is
                        // worse on a TV than none.
                        PreferenceAppLanguage(
                            nameStringResource = R.string.app_language,
                            iconDrawableId = R.drawable.ic_languages,
                            supportedDeviceTypes = listOf(DeviceType.TV),
                            minSdk = Build.VERSION_CODES.TIRAMISU,
                        ),
                    ),
            ),
            PreferenceGroup(
                preferences =
                    listOf(
                        PreferenceSelect(
                            nameStringResource = R.string.settings_preferred_audio_language,
                            iconDrawableId = R.drawable.ic_speaker,
                            backendPreference = appPreferences.preferredAudioLanguage,
                            options = R.array.languages,
                            optionValues = R.array.languages_values,
                            optionsIncludeNull = true,
                            leadingOptions =
                                listOf(
                                    AppPreferences.ORIGINAL_LANGUAGE to
                                        R.string.ce_pref_audio_language_original,
                                ),
                        ),
                        PreferenceSelect(
                            nameStringResource = R.string.settings_preferred_subtitle_language,
                            iconDrawableId = R.drawable.ic_closed_caption,
                            backendPreference = appPreferences.preferredSubtitleLanguage,
                            options = R.array.languages,
                            optionValues = R.array.languages_values,
                            optionsIncludeNull = true,
                        ),
                    ),
            ),
        )
}

/** The phone's Language page: the app language and the preferred audio and subtitle languages. */
@HiltViewModel
class LanguageSettingsViewModel @Inject constructor(tree: SettingsTree) : LanguageRows(tree) {
    override val groups: List<PreferenceGroup> = onPhone { languageGroups }
}

/** TV: the languages of audio and subtitles, and how subtitles look. */
@HiltViewModel
class AudioSubtitlesSettingsViewModel
@Inject
constructor(
    @ApplicationContext context: Context,
    tree: SettingsTree,
    castBuild: CastBuild = CastBuild.None,
) : LanguageRows(tree) {
    private val player = rowsOf(PlayerRows(context, tree, castBuild))

    override val groups: List<PreferenceGroup> = onTv {
        listOf(
            pick(
                languageGroups,
                R.string.settings_preferred_audio_language,
                R.string.settings_preferred_subtitle_language,
            ),
            pick(player.playerGroups, R.string.subtitle_style),
        )
    }
}
