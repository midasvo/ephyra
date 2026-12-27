package dev.jdtech.jellyfin.presentation.player

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import kotlin.test.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.annotation.Config
import org.robolectric.junit.jupiter.RobolectricExtension

/** #1386: any speed with the slider and its buttons, and the presets in one tap. */
@OptIn(ExperimentalTestApi::class)
@ExtendWith(RobolectricExtension::class)
@Config(sdk = [34], application = Application::class, qualifiers = "en-rUS")
class PlayerSpeedPickerTest {
    private val applied = mutableListOf<Float>()
    private val presets = mutableListOf<Float>()

    @Test
    fun `the buttons step from the speed that plays, and leave the dialog open`() =
        runAndroidComposeUiTest<ComponentActivity> {
            setContent { PlayerSpeedPicker(1f, applied::add, presets::add) }

            repeat(2) { onNodeWithContentDescription("Increase speed").performClick() }
            onNodeWithText("1.1x").assertExists()
            repeat(3) { onNodeWithContentDescription("Decrease speed").performClick() }

            assertEquals(listOf(1.05f, 1.1f, 1.05f, 1f, 0.95f), applied)
            assertEquals(emptyList(), presets)
        }

    @Test
    fun `the buttons stop at the slowest and the fastest speed`() =
        runAndroidComposeUiTest<ComponentActivity> {
            setContent { PlayerSpeedPicker(2.95f, applied::add, presets::add) }

            onNodeWithContentDescription("Increase speed").performClick()

            onNodeWithContentDescription("Increase speed").assertIsNotEnabled()
            onNodeWithContentDescription("Decrease speed").assertIsEnabled()
            assertEquals(listOf(3f), applied)
        }

    @Test
    fun `the minus button stops at the slowest speed`() =
        runAndroidComposeUiTest<ComponentActivity> {
            setContent { PlayerSpeedPicker(0.3f, applied::add, presets::add) }

            onNodeWithContentDescription("Decrease speed").performClick()

            onNodeWithContentDescription("Decrease speed").assertIsNotEnabled()
            onNodeWithContentDescription("Increase speed").assertIsEnabled()
            assertEquals(listOf(0.25f), applied)
        }

    @Test
    fun `the slider applies the nearest offered speed`() =
        runAndroidComposeUiTest<ComponentActivity> {
            setContent { PlayerSpeedPicker(1f, applied::add, presets::add) }

            onNodeWithContentDescription("Select playback speed").performSemanticsAction(
                SemanticsActions.SetProgress,
            ) {
                it(1.12f)
            }

            onNodeWithText("1.1x").assertExists()
            assertEquals(1.1f, applied.last())
        }

    @Test
    fun `a drag of the slider applies its speed once, when it is let go`() =
        runAndroidComposeUiTest<ComponentActivity> {
            setContent { PlayerSpeedPicker(1f, applied::add, presets::add) }
            val slider = onNodeWithContentDescription("Select playback speed")

            slider.performTouchInput {
                down(center)
                repeat(5) { moveBy(Offset(width / 20f, 0f)) }
            }
            waitForIdle()
            assertEquals(emptyList(), applied)

            slider.performTouchInput { up() }
            waitForIdle()
            assertEquals(1, applied.size)
            assert(applied.single() > 1f) { "the drag went right, but applied ${applied.single()}" }
        }

    @Test
    fun `a preset is marked only at its own speed, and picked in one tap`() =
        runAndroidComposeUiTest<ComponentActivity> {
            setContent { PlayerSpeedPicker(1.2f, applied::add, presets::add) }
            onNodeWithText("1.25x").assertIsNotSelected()

            onNodeWithContentDescription("Increase speed").performClick()
            // The speed's own label reads the same as the chip now.
            onNode(hasText("1.25x") and isSelectable()).assertIsSelected()
            onNodeWithContentDescription("Increase speed").performClick()
            onNodeWithText("1.25x").assertIsNotSelected()
            onNodeWithText("1.5x").performClick()

            assertEquals(listOf(1.5f), presets)
        }

    @Test
    fun `the preset that plays is marked`() =
        runAndroidComposeUiTest<ComponentActivity> {
            setContent { PlayerSpeedPicker(1.5f, applied::add, presets::add) }
            // The speed's own label reads the same as the chip.
            onNode(hasText("1.5x") and isSelectable()).assertIsSelected()
        }
}
