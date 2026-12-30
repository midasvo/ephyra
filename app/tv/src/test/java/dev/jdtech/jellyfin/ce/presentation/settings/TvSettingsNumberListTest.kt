package dev.jdtech.jellyfin.ce.presentation.settings

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import dev.jdtech.jellyfin.presentation.theme.FindroidTheme
import dev.jdtech.jellyfin.settings.R as SettingsR
import dev.jdtech.jellyfin.settings.domain.models.Preference
import dev.jdtech.jellyfin.settings.presentation.models.PreferenceGroup
import dev.jdtech.jellyfin.settings.presentation.models.PreferenceLongInput
import dev.jdtech.jellyfin.settings.presentation.settings.SettingsAction
import kotlin.test.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.annotation.Config
import org.robolectric.junit.jupiter.RobolectricExtension

/** CE (#1463): a number on TV is picked from a list of values; the step buttons are gone. */
@ExtendWith(RobolectricExtension::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w1920dp-h1080dp")
class TvSettingsNumberListTest {
    private val actions = mutableListOf<SettingsAction>()

    private fun AndroidComposeUiTest<ComponentActivity>.setUp(value: Long) {
        setContent {
            FindroidTheme {
                TvSettingsLayout(
                    title = "Network",
                    groups =
                        listOf(
                            PreferenceGroup(
                                preferences =
                                    listOf(
                                        PreferenceLongInput(
                                            nameStringResource =
                                                SettingsR.string.settings_request_timeout,
                                            backendPreference = Preference("", 0L),
                                            suffixRes = SettingsR.string.ms,
                                            choices = listOf(10_000L, 30_000L, 60_000L),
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
    fun okOpensTheListOnTheValueItHasAndAnotherOneIsSaved() =
        runAndroidComposeUiTest<ComponentActivity> {
            setUp(value = 30_000L)

            press(listOf(Key.DirectionCenter))
            onNode(isFocused()).assert(hasText("30 s"))

            press(listOf(Key.DirectionDown, Key.DirectionCenter))

            val saved = (actions.single() as SettingsAction.OnUpdate).preference
            assertEquals(60_000L, (saved as PreferenceLongInput).value)
        }

    @Test
    fun thereAreNoStepButtons() =
        runAndroidComposeUiTest<ComponentActivity> {
            setUp(value = 30_000L)

            onAllNodesWithText("+1 s").assertCountEquals(0)
            onAllNodesWithText("−10 s").assertCountEquals(0)
        }

    /** A value that is no choice, such as one typed on the phone, is in the list, in its place. */
    @Test
    fun aValueThatIsNoChoiceIsWhereTheListOpens() =
        runAndroidComposeUiTest<ComponentActivity> {
            setUp(value = 42_000L)

            // The row says "42 s" too, so the proof that focus is in the list is the step up
            // from it: the choice before 42 is 30.
            press(listOf(Key.DirectionCenter, Key.DirectionUp, Key.DirectionCenter))

            val saved = (actions.single() as SettingsAction.OnUpdate).preference
            assertEquals(30_000L, (saved as PreferenceLongInput).value)
        }
}
