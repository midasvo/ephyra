package dev.jdtech.jellyfin.ce.presentation.player

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import dev.jdtech.jellyfin.ce.ui.TvSafeArea
import dev.jdtech.jellyfin.domain.common.model.InterfaceSize
import dev.jdtech.jellyfin.presentation.theme.FindroidTheme
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.annotation.Config
import org.robolectric.junit.jupiter.RobolectricExtension

/** #1453: a long list in the player's dialogs stays inside the TV safe area and scrolls. */
@ExtendWith(RobolectricExtension::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w960dp-h540dp")
class TvSelectionDialogTest {
    private val options = List(12) { "Option $it" }

    @Test
    fun `a long selection list`() = assertFitsAndScrolls {
        TvSelectionDialog(
            title = "Sleep timer",
            options = options,
            selectedIndex = 0,
            onSelect = {},
            onDismiss = {},
        )
    }

    @Test
    fun `a long list of subtitles`() = assertFitsAndScrolls {
        TvSubtitleDialog(
            options = options,
            selectedIndex = 0,
            subtitleDelayMs = 0,
            onSelectTrack = {},
            onDelayChanged = {},
            onDismiss = {},
        )
    }

    /** The list starts at the selected option and has to fill its height with the ones above it. */
    @Test
    fun `the last option selected`() = runComposeUiTest {
        setContent {
            FindroidTheme {
                TvSelectionDialog(
                    title = "Sleep timer",
                    options = options,
                    selectedIndex = options.lastIndex,
                    onSelect = {},
                    onDismiss = {},
                )
            }
        }
        waitForIdle()
        onNode(isFocused()).assert(hasText(options.last()))
        val shown = options.map { shownPart(it) }
        assertTrue(shown.takeLast(5).all { it > 0.9f }, message = "$shown")
        assertTrue(dialogHeight() <= 540.dp - TvSafeArea.vertical(InterfaceSize.LARGE) * 2)
    }

    /** The first track was cut in half above the list's edge. */
    @Test
    fun `with the third subtitle selected, no track is cut at the top`() = runComposeUiTest {
        setContent {
            FindroidTheme {
                TvSubtitleDialog(
                    options = options,
                    selectedIndex = 2,
                    subtitleDelayMs = 0,
                    onSelectTrack = {},
                    onDelayChanged = {},
                    onDismiss = {},
                )
            }
        }
        waitForIdle()
        onNode(isFocused()).assert(hasText(options[2]))
        assertEquals(1f, shownPart(options[1]))
        assertTrue(shownPart(options[0]) in listOf(0f, 1f), message = "${shownPart(options[0])}")
    }

    /** How much of an option's height the list shows, from 0 to 1. */
    private fun ComposeUiTest.shownPart(option: String): Float {
        val row =
            onAllNodes(hasText(option) and hasClickAction()).fetchSemanticsNodes().singleOrNull()
                ?: return 0f
        return row.boundsInRoot.height / row.size.height
    }

    private fun assertFitsAndScrolls(dialog: @Composable () -> Unit) = runComposeUiTest {
        setContent { FindroidTheme { dialog() } }
        waitForIdle()
        val height = dialogHeight()
        assertTrue(
            height <= 540.dp - TvSafeArea.vertical(InterfaceSize.LARGE) * 2,
            message = "the dialog is $height tall",
        )

        repeat(options.size) {
            onNode(isFocused()).performKeyInput { pressKey(Key.DirectionDown) }
            waitForIdle()
        }
        onNode(isFocused()).assert(hasText(options.last()))
    }

    /** The dialog's window is as high as what it shows. */
    private fun ComposeUiTest.dialogHeight() =
        onNode(isRoot() and hasAnyDescendant(isDialog())).getUnclippedBoundsInRoot().height
}
