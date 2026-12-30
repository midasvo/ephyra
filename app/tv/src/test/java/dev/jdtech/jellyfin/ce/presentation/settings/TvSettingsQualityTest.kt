package dev.jdtech.jellyfin.ce.presentation.settings

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import dev.jdtech.jellyfin.models.UiText
import dev.jdtech.jellyfin.presentation.theme.FindroidTheme
import dev.jdtech.jellyfin.settings.R as SettingsR
import dev.jdtech.jellyfin.settings.domain.models.Preference
import dev.jdtech.jellyfin.settings.presentation.models.PreferenceGroup
import dev.jdtech.jellyfin.settings.presentation.models.PreferenceIntSelect
import dev.jdtech.jellyfin.settings.presentation.settings.SettingsAction
import kotlin.test.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.annotation.Config
import org.robolectric.junit.jupiter.RobolectricExtension

/** CE (#1463): the TV draws a list of numbers, which the streaming quality is. */
@ExtendWith(RobolectricExtension::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w1920dp-h1080dp")
class TvSettingsQualityTest {
    private val actions = mutableListOf<SettingsAction>()

    private fun AndroidComposeUiTest<ComponentActivity>.setUp(value: Int) {
        setContent {
            FindroidTheme {
                TvSettingsLayout(
                    title = "Player",
                    groups =
                        listOf(
                            PreferenceGroup(
                                preferences =
                                    listOf(
                                        PreferenceIntSelect(
                                            nameStringResource =
                                                SettingsR.string.ce_pref_player_quality_group,
                                            backendPreference = Preference("", 0),
                                            options =
                                                listOf(
                                                    0 to UiText.DynamicString("Original"),
                                                    8_000_000 to UiText.DynamicString("1080p"),
                                                    4_000_000 to UiText.DynamicString("720p"),
                                                ),
                                            value = value,
                                        ),
                                    ),
                            ),
                        ),
                    onAction = { actions += it },
                )
            }
        }
        waitForIdle()
    }

    private fun AndroidComposeUiTest<ComponentActivity>.press(keys: List<Key>) {
        keys.forEach { key ->
            onNode(isFocused()).performKeyInput { pressKey(key) }
            waitForIdle()
        }
    }

    @Test
    fun theRowShowsTheChosenQuality() =
        runAndroidComposeUiTest<ComponentActivity> {
            setUp(value = 8_000_000)

            onNode(isFocused()).assert(hasText("Streaming quality", substring = true))
            onNode(isFocused()).assert(hasText("1080p", substring = true))
        }

    @Test
    fun okOpensTheListOnTheChosenQualityAndAnotherOneIsSaved() =
        runAndroidComposeUiTest<ComponentActivity> {
            setUp(value = 8_000_000)

            press(listOf(Key.DirectionCenter))
            onNode(isFocused()).assert(hasText("1080p"))

            press(listOf(Key.DirectionDown, Key.DirectionCenter))

            val saved = (actions.single() as SettingsAction.OnUpdate).preference
            assertEquals(4_000_000, (saved as PreferenceIntSelect).value)
        }
}
