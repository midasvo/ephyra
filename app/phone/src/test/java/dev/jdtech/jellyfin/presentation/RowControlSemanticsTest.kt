package dev.jdtech.jellyfin.presentation

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.compose.ui.unit.dp
import dev.jdtech.jellyfin.core.R as CoreR
import dev.jdtech.jellyfin.core.presentation.dummy.dummyMovie
import dev.jdtech.jellyfin.core.presentation.dummy.dummySeason
import dev.jdtech.jellyfin.core.presentation.dummy.dummyUser
import dev.jdtech.jellyfin.domain.catalog.model.SortBy
import dev.jdtech.jellyfin.domain.catalog.model.SortOrder
import dev.jdtech.jellyfin.film.domain.homerows.HomeRowConfig
import dev.jdtech.jellyfin.film.domain.homerows.HomeRowType
import dev.jdtech.jellyfin.film.presentation.downloads.DownloadsState
import dev.jdtech.jellyfin.film.presentation.homerows.HomeRowEntry
import dev.jdtech.jellyfin.film.presentation.homerows.HomeRowsState
import dev.jdtech.jellyfin.models.CollectionSection
import dev.jdtech.jellyfin.models.UiText
import dev.jdtech.jellyfin.presentation.film.DownloadsScreenLayout
import dev.jdtech.jellyfin.presentation.film.components.SeasonSelectionDialog
import dev.jdtech.jellyfin.presentation.film.components.SortByDialog
import dev.jdtech.jellyfin.presentation.settings.HomeRowsScreenLayout
import dev.jdtech.jellyfin.presentation.settings.components.SettingsAppLanguageDialog
import dev.jdtech.jellyfin.presentation.settings.components.SettingsMultiSelectDialog
import dev.jdtech.jellyfin.presentation.settings.components.SettingsSelectDialog
import dev.jdtech.jellyfin.presentation.settings.components.SettingsSwitchCard
import dev.jdtech.jellyfin.presentation.settings.components.appLanguageOptions
import dev.jdtech.jellyfin.presentation.setup.pin.ProfilePinLayout
import dev.jdtech.jellyfin.presentation.theme.FindroidTheme
import dev.jdtech.jellyfin.settings.R as SettingsR
import dev.jdtech.jellyfin.settings.domain.models.Preference
import dev.jdtech.jellyfin.settings.presentation.models.PreferenceMultiSelect
import dev.jdtech.jellyfin.settings.presentation.models.PreferenceSelect
import dev.jdtech.jellyfin.settings.presentation.models.PreferenceSwitch
import dev.jdtech.jellyfin.setup.R as SetupR
import dev.jdtech.jellyfin.setup.presentation.pin.ProfilePinSettingsState
import java.util.Locale
import kotlin.test.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.junit.jupiter.RobolectricExtension

/**
 * #1399: a row with a switch, radio button or checkbox is one stop for a screen reader, which says
 * the row's text, what kind of control it is and its state. The heights are those the rows had when
 * the control took its own taps.
 */
@ExtendWith(RobolectricExtension::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "w412dp-h915dp-port")
class RowControlSemanticsTest {
    @Test
    fun `a switch in settings`() =
        runAndroidComposeUiTest<ComponentActivity> {
            show {
                var on by remember { mutableStateOf(false) }
                SettingsSwitchCard(preference = switch(value = on), onClick = { on = !on })
            }
            val name = activity!!.getString(SettingsR.string.settings_use_cache_title)

            assertToggleRow(name, Role.Switch, on = false)
            onNodeWithText(name).assertHeightIsEqualTo(80.dp)
            onNodeWithText(name).performClick()
            assertToggleRow(name, Role.Switch, on = true)
        }

    @Test
    fun `a switch in settings that is disabled is off`() =
        runAndroidComposeUiTest<ComponentActivity> {
            show {
                SettingsSwitchCard(preference = switch(value = true, enabled = false), onClick = {})
            }
            val name = activity!!.getString(SettingsR.string.settings_use_cache_title)

            assertToggleRow(name, Role.Switch, on = false)
            onNodeWithText(name).assertIsNotEnabled()
        }

    @Test
    fun `the options of a setting`() =
        runAndroidComposeUiTest<ComponentActivity> {
            val picked = mutableListOf<String?>()
            show {
                SettingsSelectDialog(
                    preference =
                        PreferenceSelect(
                            nameStringResource = SettingsR.string.settings_preferred_audio_language,
                            backendPreference = Preference("", ""),
                            options = SettingsR.array.languages,
                            optionValues = SettingsR.array.languages_values,
                            value = "a",
                        ),
                    options = listOf("a" to "Option A", "b" to "Option B"),
                    onUpdate = { picked += it },
                    onDismissRequest = {},
                )
            }

            assertRadioRow("Option A", selected = true)
            assertRadioRow("Option B", selected = false)
            onNodeWithText("Option A").performClick()
            onNodeWithText("Option B").performClick()
            assertEquals(listOf<String?>("b"), picked)
        }

    @Test
    fun `the app's languages`() =
        runAndroidComposeUiTest<ComponentActivity> {
            val options = appLanguageOptions(listOf("en", "nl").map(Locale::forLanguageTag))
            show {
                SettingsAppLanguageDialog(
                    options = options,
                    selected = options.first(),
                    followsSystem = false,
                    onSelect = {},
                    onDismissRequest = {},
                )
            }

            assertRadioRow(options[0].name, selected = true)
            assertRadioRow(options[1].name, selected = false)
        }

    @Test
    fun `a setting with several choices`() =
        runAndroidComposeUiTest<ComponentActivity> {
            show {
                SettingsMultiSelectDialog(
                    preference =
                        PreferenceMultiSelect(
                            nameStringResource =
                                SettingsR.string.pref_player_media_segments_skip_button_type,
                            backendPreference = Preference("", emptySet()),
                            options = SettingsR.array.media_segments_type,
                            optionValues = SettingsR.array.media_segments_type_values,
                        ),
                    options = listOf("a" to "Option A", "b" to "Option B"),
                    onUpdate = {},
                    onDismissRequest = {},
                )
            }

            onNodeWithText("Option B").performClick()
            assertToggleRow("Option A", Role.Checkbox, on = false)
            assertToggleRow("Option B", Role.Checkbox, on = true)
            onNodeWithText("Option A").assertHeightIsEqualTo(48.dp)
        }

    @Test
    fun `the sort options`() =
        runAndroidComposeUiTest<ComponentActivity> {
            show {
                SortByDialog(
                    currentSortBy = SortBy.NAME,
                    currentSortOrder = SortOrder.ASCENDING,
                    onUpdate = { _, _ -> },
                    onDismissRequest = {},
                )
            }
            val names = activity!!.resources.getStringArray(CoreR.array.sort_by_options)

            assertRadioRow(names[SortBy.NAME.ordinal], selected = true)
            assertRadioRow(names[SortBy.DATE_ADDED.ordinal], selected = false)
        }

    @Test
    fun `the seasons to download`() =
        runAndroidComposeUiTest<ComponentActivity> {
            show {
                SeasonSelectionDialog(seasons = listOf(dummySeason), onConfirm = {}, onDismiss = {})
            }

            assertToggleRow(dummySeason.name, Role.Checkbox, on = true)
            onNodeWithText(dummySeason.name).assertHeightIsEqualTo(48.dp)
            onNodeWithText(dummySeason.name).performClick()
            assertToggleRow(dummySeason.name, Role.Checkbox, on = false)
        }

    @Test
    fun `selecting downloads`() =
        runAndroidComposeUiTest<ComponentActivity> {
            show {
                DownloadsScreenLayout(
                    state =
                        DownloadsState(
                            sections =
                                listOf(
                                    CollectionSection(
                                        id = 1,
                                        name = UiText.DynamicString("Movies"),
                                        items = listOf(dummyMovie),
                                    ),
                                ),
                        ),
                    onItemClick = {},
                    onShowClick = {},
                    onItemsDelete = {},
                    onSortOrderChange = {},
                    onCancelDownload = {},
                    onDismissDownload = {},
                    onRetryDownload = {},
                    onRetryClick = {},
                    onBrowseLibraryClick = {},
                    onStorageClick = {},
                )
            }

            onNode(row(dummyMovie.name))
                .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ToggleableState))
            onNodeWithText(activity!!.getString(CoreR.string.select)).performClick()
            assertToggleRow(dummyMovie.name, Role.Checkbox, on = false)
            onNode(row(dummyMovie.name)).performClick()
            assertToggleRow(dummyMovie.name, Role.Checkbox, on = true)
        }

    @Test
    fun `asking for the profile lock at start`() =
        runAndroidComposeUiTest<ComponentActivity> {
            show {
                ProfilePinLayout(
                    state = ProfilePinSettingsState(user = dummyUser.copy(pinHash = "hash")),
                    onAction = {},
                )
            }

            assertToggleRow(
                activity!!.getString(SetupR.string.ce_profile_lock_ask_on_start),
                Role.Switch,
                on = true,
            )
        }

    /**
     * This row has two more buttons, so its switch stays a stop of its own, with the row's name.
     */
    @Test
    fun `the switch of a Home row`() =
        runAndroidComposeUiTest<ComponentActivity> {
            show {
                HomeRowsScreenLayout(
                    state =
                        HomeRowsState(
                            rows =
                                listOf(
                                    HomeRowEntry(
                                        HomeRowConfig(HomeRowType.NEXT_UP, visible = false),
                                        UiText.DynamicString("Next up"),
                                    ),
                                ),
                            isLoading = false,
                        ),
                    onAction = {},
                )
            }

            onNodeWithContentDescription("Next up")
                .assert(hasClickAction())
                .assert(role(Role.Switch))
                .assert(toggled(false))
            assertNoNamelessStops()
        }

    private fun switch(value: Boolean, enabled: Boolean = true) =
        PreferenceSwitch(
            nameStringResource = SettingsR.string.settings_use_cache_title,
            backendPreference = Preference("", true),
            enabled = enabled,
            value = value,
        )

    private fun AndroidComposeUiTest<ComponentActivity>.show(content: @Composable () -> Unit) {
        setContent { FindroidTheme { content() } }
    }

    private fun AndroidComposeUiTest<ComponentActivity>.assertRadioRow(
        text: String,
        selected: Boolean,
    ) {
        onNode(row(text))
            .assert(role(Role.RadioButton))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, selected))
            .assertHeightIsEqualTo(48.dp)
        assertNoNamelessStops()
    }

    private fun AndroidComposeUiTest<ComponentActivity>.assertToggleRow(
        text: String,
        role: Role,
        on: Boolean,
    ) {
        onNode(row(text)).assert(role(role)).assert(toggled(on))
        assertNoNamelessStops()
    }

    private fun AndroidComposeUiTest<ComponentActivity>.assertNoNamelessStops() {
        val nameless =
            onAllNodes(hasClickAction()).fetchSemanticsNodes().filter { node ->
                node.config.getOrNull(SemanticsProperties.Text).isNullOrEmpty() &&
                    node.config.getOrNull(SemanticsProperties.ContentDescription).isNullOrEmpty()
            }
        assertEquals(
            emptyList(),
            nameless.map { it.boundsInRoot },
            message = "stops without a name",
        )
    }

    private fun row(text: String) = hasText(text) and hasClickAction()

    private fun role(role: Role) = SemanticsMatcher.expectValue(SemanticsProperties.Role, role)

    private fun toggled(on: Boolean) =
        SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState(on))
}
