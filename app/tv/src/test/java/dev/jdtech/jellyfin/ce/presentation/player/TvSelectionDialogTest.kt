package dev.jdtech.jellyfin.ce.presentation.player

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyDescendant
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
