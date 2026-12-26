package dev.jdtech.jellyfin.ce.presentation

import android.app.Application
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import androidx.test.core.app.ApplicationProvider
import dev.jdtech.jellyfin.ce.presentation.pin.TvProfilePinLayout
import dev.jdtech.jellyfin.ce.presentation.player.TvSelectionDialog
import dev.jdtech.jellyfin.ce.presentation.player.TvSubtitleDialog
import dev.jdtech.jellyfin.ce.presentation.screensaver.ScreensaverSettingsScreen
import dev.jdtech.jellyfin.ce.presentation.settings.HomeRowsScreenLayout
import dev.jdtech.jellyfin.ce.presentation.settings.TvExternalRatingsScreenLayout
import dev.jdtech.jellyfin.ce.presentation.settings.TvSettingsLayout
import dev.jdtech.jellyfin.ce.ui.components.TvSortByDialog
import dev.jdtech.jellyfin.core.R as CoreR
import dev.jdtech.jellyfin.core.presentation.dummy.dummyUser
import dev.jdtech.jellyfin.domain.catalog.model.SortBy
import dev.jdtech.jellyfin.domain.catalog.model.SortOrder
import dev.jdtech.jellyfin.film.R as FilmR
import dev.jdtech.jellyfin.film.domain.homerows.HomeRowConfig
import dev.jdtech.jellyfin.film.domain.homerows.HomeRowType
import dev.jdtech.jellyfin.film.presentation.homerows.HomeRowEntry
import dev.jdtech.jellyfin.film.presentation.homerows.HomeRowsState
import dev.jdtech.jellyfin.models.UiText
import dev.jdtech.jellyfin.presentation.settings.components.SettingsSelectDetailsCard
import dev.jdtech.jellyfin.presentation.setup.components.UserItem
import dev.jdtech.jellyfin.presentation.theme.FindroidTheme
import dev.jdtech.jellyfin.settings.R as SettingsR
import dev.jdtech.jellyfin.settings.domain.AppPreferences
import dev.jdtech.jellyfin.settings.domain.models.Preference
import dev.jdtech.jellyfin.settings.presentation.models.PreferenceGroup
import dev.jdtech.jellyfin.settings.presentation.models.PreferenceSelect
import dev.jdtech.jellyfin.settings.presentation.models.PreferenceSwitch
import dev.jdtech.jellyfin.settings.presentation.ratings.ExternalRatingsSettingsState
import dev.jdtech.jellyfin.setup.R as SetupR
import dev.jdtech.jellyfin.setup.presentation.pin.ProfilePinSettingsState
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.annotation.Config
import org.robolectric.junit.jupiter.RobolectricExtension

/**
 * #1425: a TV row that draws a switch or a radio button says its state to a screen reader, and the
 * faces and move buttons say who or what they are for.
 */
@ExtendWith(RobolectricExtension::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w1920dp-h1080dp")
class RowStateSemanticsTest {
    @Test
    fun `a switch in settings`() =
        runAndroidComposeUiTest<ComponentActivity> {
            fun preference(name: Int, value: Boolean) =
                PreferenceSwitch(
                    nameStringResource = name,
                    backendPreference = Preference("", true),
                    value = value,
                )
            show {
                TvSettingsLayout(
                    title = "Settings",
                    groups =
                        listOf(
                            PreferenceGroup(
                                preferences =
                                    listOf(
                                        preference(SettingsR.string.settings_use_cache_title, true),
                                        preference(SettingsR.string.subtitle_style, false),
                                    ),
                            ),
                        ),
                    onAction = {},
                )
            }

            assertSwitch(string(SettingsR.string.settings_use_cache_title), on = true)
            assertSwitch(string(SettingsR.string.subtitle_style), on = false)
            onNode(row(string(SettingsR.string.settings_use_cache_title))).assertIsFocused()
        }

    @Test
    fun `the options of a setting`() =
        runAndroidComposeUiTest<ComponentActivity> {
            show {
                SettingsSelectDetailsCard(
                    preference =
                        PreferenceSelect(
                            nameStringResource = SettingsR.string.settings_preferred_audio_language,
                            backendPreference = Preference("", null),
                            options = SettingsR.array.languages,
                            optionValues = SettingsR.array.languages_values,
                            optionsIncludeNull = true,
                        ),
                    onUpdate = {},
                )
            }
            val first = activity!!.resources.getStringArray(SettingsR.array.languages).first()

            assertRadio(string(CoreR.string.not_set), selected = true)
            assertRadio(first, selected = false)
        }

    @Test
    fun `the screensaver's clock`() =
        runAndroidComposeUiTest<ComponentActivity> {
            val preferences =
                AppPreferences(
                    ApplicationProvider.getApplicationContext<Context>()
                        .getSharedPreferences("row_state_test", Context.MODE_PRIVATE),
                )
            preferences.setValue(preferences.tvScreensaverShowClock, false)
            show { ScreensaverSettingsScreen(appPreferences = preferences, onBack = {}) }

            assertSwitch(string(SettingsR.string.pref_tv_screensaver_show_clock), on = false)
        }

    @Test
    fun `external ratings`() =
        runAndroidComposeUiTest<ComponentActivity> {
            show {
                TvExternalRatingsScreenLayout(
                    state = ExternalRatingsSettingsState(enabled = true),
                    onAction = {},
                )
            }

            assertSwitch(string(SettingsR.string.ce_external_ratings_switch), on = true)
        }

    @Test
    fun `asking for the profile lock at start, and not the rows without a switch`() =
        runAndroidComposeUiTest<ComponentActivity> {
            show {
                TvProfilePinLayout(
                    state =
                        ProfilePinSettingsState(
                            user = dummyUser.copy(pinHash = "x", pinSalt = "y"),
                        ),
                    onAction = {},
                )
            }

            assertSwitch(string(SetupR.string.ce_profile_pin_ask_on_start), on = true)
            onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ToggleableState))
                .assertCountEquals(1)
        }

    @Test
    fun `a Home row and its move buttons`() =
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

            assertSwitch("Next up", on = false)
            onNodeWithContentDescription("${string(FilmR.string.home_rows_move_up)}, Next up")
                .assertHasClickAction()
            onNodeWithContentDescription("${string(FilmR.string.home_rows_move_down)}, Next up")
                .assertHasClickAction()
        }

    @Test
    fun `the sort options and the order`() =
        runAndroidComposeUiTest<ComponentActivity> {
            show {
                TvSortByDialog(
                    currentSortBy = SortBy.NAME,
                    currentSortOrder = SortOrder.DESCENDING,
                    onUpdate = { _, _ -> },
                    onDismissRequest = {},
                )
            }
            val options = activity!!.resources.getStringArray(CoreR.array.sort_by_options)
            val orders = activity!!.resources.getStringArray(CoreR.array.sort_order_options)

            assertRadio(options[SortBy.NAME.ordinal], selected = true)
            assertRadio(options[SortBy.IMDB_RATING.ordinal], selected = false)
            assertRadio(orders[SortOrder.DESCENDING.ordinal], selected = true)
            assertRadio(orders[SortOrder.ASCENDING.ordinal], selected = false)
        }

    @Test
    fun `the audio tracks`() =
        runAndroidComposeUiTest<ComponentActivity> {
            show {
                TvSelectionDialog(
                    title = "Audio",
                    options = listOf("English", "Nederlands"),
                    selectedIndex = 1,
                    onSelect = {},
                    onDismiss = {},
                )
            }

            assertRadio("English", selected = false)
            assertRadio("Nederlands", selected = true)
            onNode(row("Nederlands")).assertIsFocused()
        }

    @Test
    fun `no audio track is on, and the first still has focus`() =
        runAndroidComposeUiTest<ComponentActivity> {
            show {
                TvSelectionDialog(
                    title = "Audio",
                    options = listOf("English", "Nederlands"),
                    selectedIndex = -1,
                    onSelect = {},
                    onDismiss = {},
                )
            }

            assertRadio("English", selected = false)
            assertRadio("Nederlands", selected = false)
            onNode(row("English")).assertIsFocused()
        }

    @Test
    fun `the subtitle tracks`() =
        runAndroidComposeUiTest<ComponentActivity> {
            show {
                TvSubtitleDialog(
                    options = listOf("English", "Nederlands"),
                    selectedIndex = 1,
                    subtitleDelayMs = 0,
                    onSelectTrack = {},
                    onDelayChanged = {},
                    onDismiss = {},
                )
            }

            assertRadio("English", selected = false)
            assertRadio("Nederlands", selected = true)
            onNode(row("Nederlands")).assertIsFocused()
        }

    @Test
    fun `a user's face says the name once`() =
        runAndroidComposeUiTest<ComponentActivity> {
            show { UserItem(user = dummyUser.copy(name = "Midas"), caption = "Sign in") }

            onNodeWithContentDescription("Midas, Sign in").assertHasClickAction()
            onAllNodesWithText("Midas").assertCountEquals(0)
            onAllNodesWithText("Sign in").assertCountEquals(0)
        }

    @Test
    fun `a face says its badges`() =
        runAndroidComposeUiTest<ComponentActivity> {
            show {
                UserItem(user = dummyUser.copy(name = "Midas", pinHash = "x"), current = true)
            }

            onNodeWithContentDescription("Midas")
                .assertHasClickAction()
                .assert(
                    state(
                        string(SetupR.string.ce_users_signed_in) +
                            ", " +
                            string(SetupR.string.ce_profile_pin_status_on),
                    ),
                )
        }

    private fun AndroidComposeUiTest<ComponentActivity>.show(content: @Composable () -> Unit) {
        setContent { FindroidTheme { content() } }
        waitForIdle()
    }

    private fun AndroidComposeUiTest<ComponentActivity>.string(id: Int) = activity!!.getString(id)

    private fun AndroidComposeUiTest<ComponentActivity>.assertSwitch(text: String, on: Boolean) {
        onNode(row(text))
            .assert(role(Role.Switch))
            .assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.ToggleableState,
                    ToggleableState(on),
                ),
            )
    }

    private fun AndroidComposeUiTest<ComponentActivity>.assertRadio(
        text: String,
        selected: Boolean,
    ) {
        onNode(row(text))
            .assert(role(Role.RadioButton))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Selected, selected))
    }

    private fun state(value: String) =
        SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, value)

    private fun row(text: String) = hasText(text) and hasClickAction()

    private fun role(role: Role) = SemanticsMatcher.expectValue(SemanticsProperties.Role, role)
}
