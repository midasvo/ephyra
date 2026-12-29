package dev.jdtech.jellyfin.ce.ui.components

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import dev.jdtech.jellyfin.ce.presentation.pin.TvPinDialog
import dev.jdtech.jellyfin.ce.presentation.player.PlaybackProblem
import dev.jdtech.jellyfin.ce.presentation.player.TvPlaybackProblemDialog
import dev.jdtech.jellyfin.ce.presentation.player.TvSpeedDialog
import dev.jdtech.jellyfin.ce.ui.TvSafeArea
import dev.jdtech.jellyfin.domain.catalog.model.ItemSource
import dev.jdtech.jellyfin.domain.catalog.model.ItemSourceType
import dev.jdtech.jellyfin.domain.catalog.model.SortBy
import dev.jdtech.jellyfin.domain.catalog.model.SortOrder
import dev.jdtech.jellyfin.domain.common.model.InterfaceSize
import dev.jdtech.jellyfin.domain.common.model.toMediaSourceId
import dev.jdtech.jellyfin.domain.common.model.toUserId
import dev.jdtech.jellyfin.presentation.film.components.VersionDialog
import dev.jdtech.jellyfin.presentation.theme.FindroidTheme
import dev.jdtech.jellyfin.setup.R as SetupR
import dev.jdtech.jellyfin.setup.presentation.pin.PinError
import dev.jdtech.jellyfin.setup.presentation.pin.PinPrompt
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.junit.jupiter.RobolectricExtension

/**
 * #1456: the dialogs with a size of their own stay inside the TV safe area at the Large interface
 * size. `TvSelectionDialogTest` and `TvConfirmDialogTest` have the others.
 */
@ExtendWith(RobolectricExtension::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "w960dp-h540dp")
class DialogSafeAreaTest {
    private val userId = UUID.randomUUID().toString().toUserId()

    /** At the normal font size it fits by itself. */
    @Test
    fun `the sort dialog with a larger system font`() = runComposeUiTest {
        RuntimeEnvironment.setFontScale(2f)
        show {
            TvSortByDialog(
                currentSortBy = SortBy.NAME,
                currentSortOrder = SortOrder.ASCENDING,
                onUpdate = { _, _ -> },
                onDismissRequest = {},
            )
        }
        assertInSafeArea()

        onNodeWithTag(sortOptionTag(SortBy.NAME)).requestFocus()
        repeat(SortBy.entries.size) { pressDown() }
        onNodeWithTag(sortOptionTag(SortBy.RELEASE_DATE)).assertIsFocused()
    }

    @Test
    fun `a long list of versions`() = runComposeUiTest {
        val versions =
            List(12) {
                ItemSource(
                    id = "$it".toMediaSourceId(),
                    name = "Version $it",
                    type = ItemSourceType.REMOTE,
                    path = "",
                    size = 0,
                    mediaStreams = emptyList(),
                )
            }
        show { VersionDialog(versions = versions, onSelect = {}, onDismiss = {}) }
        assertInSafeArea()

        repeat(versions.size) { pressDown() }
        onNode(isFocused()).assert(hasText("Version 11"))
    }

    @Test fun `the PIN dialog`() = assertPinDialogInSafeArea()

    /** Greek has the longest text under the PIN's title. */
    @Test
    @Config(qualifiers = "el-w960dp-h540dp")
    fun `the PIN dialog in Greek with a larger system font`() {
        RuntimeEnvironment.setFontScale(1.3f)
        assertPinDialogInSafeArea()
    }

    /** French has the longest message for two PINs that differ: two lines beside the pad. */
    @Test
    @Config(qualifiers = "fr-w960dp-h540dp")
    fun `the PIN keys stay in place when an error comes and goes`() = runComposeUiTest {
        var error by mutableStateOf<PinError?>(null)
        show { PinDialog(error) }
        val dialog = dialogBounds()
        val ok = onNodeWithTag("ce_pin_ok").getUnclippedBoundsInRoot()

        for (shown in listOf(PinError.MISMATCH, PinError.WRONG, null)) {
            error = shown
            waitForIdle()
            assertEquals(ok, onNodeWithTag("ce_pin_ok").getUnclippedBoundsInRoot(), "$shown")
            assertEquals(dialog, dialogBounds(), "$shown")
        }
    }

    private fun assertPinDialogInSafeArea() = runComposeUiTest {
        show { PinDialog(PinError.MISMATCH) }
        assertInSafeArea(ownWidth = true)
        // The dialog is never higher than the safe area, so what has to fit is what is in it: whole
        // keys, down to the last row, and all of the text beside them.
        val ok = onNodeWithTag("ce_pin_ok").getUnclippedBoundsInRoot()
        assertTrue(ok.bottom <= dialogBounds().bottom - 16.dp, message = "OK ends at ${ok.bottom}")
        val context = RuntimeEnvironment.getApplication()
        for (text in
            listOf(
                context.getString(SetupR.string.ce_profile_pin_enter, "second"),
                context.getString(SetupR.string.ce_profile_pin_enter_current),
                context.getString(SetupR.string.ce_profile_pin_forgot),
                context.getString(SetupR.string.ce_profile_pin_mismatch),
            )) {
            val layouts = mutableListOf<TextLayoutResult>()
            onNodeWithText(text).performSemanticsAction(SemanticsActions.GetTextLayoutResult) {
                it(layouts)
            }
            assertFalse(layouts.single().hasVisualOverflow, message = "cut off: $text")
        }
    }

    @Composable
    private fun PinDialog(error: PinError?) {
        TvPinDialog(
            prompt = PinPrompt(userId = userId, userName = "second", error = error),
            title = stringResource(SetupR.string.ce_profile_pin_enter, "second"),
            message = stringResource(SetupR.string.ce_profile_pin_enter_current),
            footnote = stringResource(SetupR.string.ce_profile_pin_forgot),
            onSubmit = {},
            onDismiss = {},
        )
    }

    @Test
    fun `the speed dialog`() = runComposeUiTest {
        RuntimeEnvironment.setFontScale(1.3f)
        show { TvSpeedDialog(initialSpeed = 1f, onSpeedChanged = {}, onDismiss = {}) }
        assertInSafeArea(ownWidth = true)
    }

    @Test
    fun `the playback problem`() = runComposeUiTest {
        RuntimeEnvironment.setFontScale(1.3f)
        show {
            TvPlaybackProblemDialog(
                problem = PlaybackProblem.WAITING_FOR_NETWORK,
                retrying = false,
                onRetry = {},
                onExit = {},
            )
        }
        assertInSafeArea()
    }

    private fun ComposeUiTest.show(dialog: @Composable () -> Unit) {
        setContent { FindroidTheme { dialog() } }
        waitForIdle()
    }

    private fun ComposeUiTest.dialogBounds() =
        onNode(isRoot() and hasAnyDescendant(isDialog())).getUnclippedBoundsInRoot()

    private fun ComposeUiTest.pressDown() {
        onNode(isFocused()).performKeyInput { pressKey(Key.DirectionDown) }
        waitForIdle()
    }

    /**
     * The dialog's window is as large as what it shows, and is in the middle of the screen. The
     * platform's width for dialogs is not there under Robolectric, so the ones that fill it are as
     * wide as the screen here ([ownWidth] false).
     */
    private fun ComposeUiTest.assertInSafeArea(ownWidth: Boolean = false) {
        val dialog = dialogBounds()
        val height = 540.dp - TvSafeArea.vertical(InterfaceSize.LARGE) * 2
        assertTrue(dialog.height <= height, message = "the dialog is ${dialog.height} high")
        if (ownWidth) {
            val width = 960.dp - TvSafeArea.horizontal(InterfaceSize.LARGE) * 2
            assertTrue(dialog.width <= width, message = "the dialog is ${dialog.width} wide")
        }
    }
}
