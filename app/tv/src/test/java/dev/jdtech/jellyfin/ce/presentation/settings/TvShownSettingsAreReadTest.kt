package dev.jdtech.jellyfin.ce.presentation.settings

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import dev.jdtech.jellyfin.settings.domain.AppPreferences
import dev.jdtech.jellyfin.settings.domain.models.Preference as PreferenceBackend
import dev.jdtech.jellyfin.settings.presentation.enums.AppVariant
import dev.jdtech.jellyfin.settings.presentation.models.Preference
import dev.jdtech.jellyfin.settings.presentation.models.PreferenceAction
import dev.jdtech.jellyfin.settings.presentation.models.PreferenceAppLanguage
import dev.jdtech.jellyfin.settings.presentation.models.PreferenceCategory
import dev.jdtech.jellyfin.settings.presentation.models.PreferenceDynamicSelect
import dev.jdtech.jellyfin.settings.presentation.models.PreferenceFileEdit
import dev.jdtech.jellyfin.settings.presentation.models.PreferenceIntInput
import dev.jdtech.jellyfin.settings.presentation.models.PreferenceIntSelect
import dev.jdtech.jellyfin.settings.presentation.models.PreferenceLongInput
import dev.jdtech.jellyfin.settings.presentation.models.PreferenceMultiSelect
import dev.jdtech.jellyfin.settings.presentation.models.PreferencePermission
import dev.jdtech.jellyfin.settings.presentation.models.PreferenceRemoteButton
import dev.jdtech.jellyfin.settings.presentation.models.PreferenceSelect
import dev.jdtech.jellyfin.settings.presentation.models.PreferenceSwitch
import dev.jdtech.jellyfin.settings.presentation.settings.SettingsPage
import dev.jdtech.jellyfin.settings.presentation.settings.SettingsTree
import java.io.File
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.junit.jupiter.RobolectricExtension

/**
 * A setting the TV shows has to be read by code the TV runs (#1353, #1463). The settings pages are
 * shared, so a row without `supportedDeviceTypes` shows on TV too, and a switch that only the
 * phone's screens read does nothing there: "Chapter markers" was drawn on the TV seek bar whatever
 * its switch said.
 *
 * This reads the sources: for every stored preference on a TV settings page, its property of
 * [AppPreferences] has to be named somewhere the TV app is built from. It cannot tell that the
 * value is used well, only that nothing reads it at all. A property with the name of a member of
 * another type slips through too: `theme` is found in `context.theme`.
 */
@ExtendWith(RobolectricExtension::class)
@Config(sdk = [34], application = Application::class)
class TvShownSettingsAreReadTest {

    /** What the TV app is built from, besides the settings pages themselves. */
    private val tvSources =
        listOf(
            "app/tv/src/main",
            "core/src/main",
            "modes/film/src/main",
            "player/core/src/main",
            "player/local/src/main",
            "setup/src/main",
            // The helpers next to the preferences (bounds, the quality per network), not the pages.
            "settings/src/main/java/dev/jdtech/jellyfin/settings/domain",
        )

    private val preferencesFile = "AppPreferences.kt"

    /** The lines of [tvSources], each with whether it is in the file of the preferences. */
    private val lines: List<Pair<Boolean, String>> by lazy {
        val root = File("../..").absoluteFile.normalize()
        tvSources
            .map { File(root, it) }
            .onEach { assertTrue(it.isDirectory, "$it is gone: fix the list in this test") }
            .flatMap { dir -> dir.walkTopDown().filter { it.extension == "kt" }.toList() }
            .flatMap { file ->
                file
                    .readLines()
                    // A package can have a preference's name: `presentation.theme`.
                    .filterNot { it.startsWith("import ") || it.startsWith("package ") }
                    .map { (file.name == preferencesFile) to it }
            }
    }

    /**
     * Whether anything reads the property [name]. Elsewhere it is read through an object
     * (`appPreferences.theme`, `preferences::theme`) or, in an extension of the preferences, handed
     * to one of their own functions (`getValue(theme)`); a bare word that happens to be the same
     * (`theme`) does not count. In the file of the preferences it is named bare, and its own
     * declaration does not count.
     */
    private fun isRead(name: String): Boolean {
        val word = Regex.escape(name)
        val elsewhere = Regex("""[.:]$word\b|\b(getValue|setValue|observe)\(\s*$word\b""")
        val bare = Regex("""\b$word\b""")
        val declared = Regex("""^\s*val $word\b""")
        return lines.any { (inPreferences, line) ->
            if (inPreferences) bare.containsMatchIn(line) && !declared.containsMatchIn(line)
            else elsewhere.containsMatchIn(line)
        }
    }

    private fun Preference.backend(): PreferenceBackend<*>? =
        when (this) {
            is PreferenceSwitch -> backendPreference
            is PreferenceSelect -> backendPreference
            is PreferenceMultiSelect -> backendPreference
            is PreferenceIntInput -> backendPreference
            is PreferenceLongInput -> backendPreference
            is PreferenceIntSelect -> backendPreference
            is PreferenceDynamicSelect -> backendPreference
            is PreferenceRemoteButton -> backendPreference
            is PreferenceCategory,
            is PreferenceAction,
            is PreferenceAppLanguage,
            is PreferenceFileEdit,
            is PreferencePermission -> null
        }

    @Test
    fun `every stored setting on a TV page is read by code the TV runs`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appPreferences =
            AppPreferences(context.getSharedPreferences("tv_shown", Context.MODE_PRIVATE))
        // The property of AppPreferences that holds each preference.
        val names =
            AppPreferences::class
                .java
                .declaredFields
                .filter { it.type == PreferenceBackend::class.java }
                .associate { field ->
                    field.isAccessible = true
                    field.get(appPreferences) as PreferenceBackend<*> to field.name
                }

        val shown =
            SettingsPage.entries
                .flatMap { page ->
                    settingsPageViewModel(
                            context,
                            SettingsTree(appPreferences, AppVariant.TV),
                            page.path,
                        )
                        .apply {
                            loadPreferences()
                            shadowOf(Looper.getMainLooper()).idle()
                        }
                        .state
                        .value
                        .preferenceGroups
                        .flatMap { it.preferences }
                }
                .mapNotNull { row -> row.backend()?.let { row to it } }
        assertTrue(shown.size > 20, "the TV pages were not loaded: ${shown.size} stored settings")

        // A preference that is not a property (one made by a function) cannot be looked up.
        val named = shown.mapNotNull { (row, backend) -> names[backend]?.let { row to it } }
        println("TV shows ${shown.size} stored settings, ${named.size} of them properties")
        val unread =
            named
                .filterNot { (_, name) -> isRead(name) }
                .map { (row, name) ->
                    "${context.resources.getResourceEntryName(row.nameStringResource)} ($name)"
                }
        assertTrue(
            unread.isEmpty(),
            "Shown on TV and read by nothing the TV runs. Read it on TV, or give the row " +
                "supportedDeviceTypes = listOf(DeviceType.PHONE): $unread",
        )
    }
}
