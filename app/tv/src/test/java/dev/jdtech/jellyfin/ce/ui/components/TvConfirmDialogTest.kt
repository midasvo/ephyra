package dev.jdtech.jellyfin.ce.ui.components

import android.app.Application
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.AndroidComposeUiTest
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import dev.jdtech.jellyfin.core.presentation.dummy.dummyServer
import dev.jdtech.jellyfin.domain.server.model.ServerWithAddresses
import dev.jdtech.jellyfin.presentation.setup.servers.ServersScreenLayout
import dev.jdtech.jellyfin.presentation.theme.FindroidTheme
import dev.jdtech.jellyfin.setup.presentation.servers.ServersAction
import dev.jdtech.jellyfin.setup.presentation.servers.ServersState
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.annotation.Config
import org.robolectric.junit.jupiter.RobolectricExtension
import org.robolectric.shadows.ShadowDialog

/** #1453: the dialogs of the server list, and the long press that opens one. */
@ExtendWith(RobolectricExtension::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w960dp-h540dp")
class TvConfirmDialogTest {
    private val actions = mutableListOf<ServersAction>()
    private var state by
        mutableStateOf(
            ServersState(
                servers = listOf(ServerWithAddresses(dummyServer, emptyList(), null)),
            ),
        )

    private fun AndroidComposeUiTest<ComponentActivity>.show() {
        setContent {
            FindroidTheme { ServersScreenLayout(state = state, onAction = { actions += it }) }
        }
        waitForIdle()
    }

    private fun AndroidComposeUiTest<ComponentActivity>.button(text: String) =
        onNode(hasText(text) and hasClickAction())

    @Test
    fun `removing a server asks first, with focus on Cancel`() =
        runAndroidComposeUiTest<ComponentActivity> {
            show()
            onNode(hasText(dummyServer.name) and hasClickAction())
                .performSemanticsAction(SemanticsActions.OnLongClick)
            waitForIdle()

            button("Cancel").assertIsFocused()
            button("Cancel").performKeyInput { pressKey(Key.DirectionRight) }
            waitForIdle()
            button("Confirm").assertIsFocused()
            button("Confirm").performKeyInput { pressKey(Key.DirectionCenter) }
            waitForIdle()

            assertEquals<List<ServersAction>>(
                listOf(ServersAction.DeleteServer(dummyServer.id)),
                actions,
            )
            button("Confirm").assertDoesNotExist()
        }

    @Test
    fun `a removal that failed can be tried again or closed`() =
        runAndroidComposeUiTest<ComponentActivity> {
            state = state.copy(failedRemoval = dummyServer)
            show()

            button("Cancel").assertIsFocused()
            button("Cancel").performKeyInput { pressKey(Key.DirectionCenter) }
            button("Cancel").performKeyInput { pressKey(Key.DirectionRight) }
            waitForIdle()
            button("Retry").performKeyInput { pressKey(Key.DirectionCenter) }
            waitForIdle()

            assertEquals(
                listOf(
                    ServersAction.DismissFailedRemoval,
                    ServersAction.DeleteServer(dummyServer.id),
                ),
                actions,
            )
        }

    @Test
    fun `a very long text leaves both buttons in view`() =
        runAndroidComposeUiTest<ComponentActivity> {
            setContent {
                FindroidTheme {
                    TvConfirmDialog(
                        title = "Remove server",
                        text = "A server with a very long name\n".repeat(60),
                        confirmLabel = "Confirm",
                        onConfirm = {},
                        onDismiss = {},
                    )
                }
            }
            waitForIdle()

            for (label in listOf("Cancel", "Confirm")) {
                val node = button(label).assertIsDisplayed().fetchSemanticsNode()
                assertTrue(node.size.height >= 20, message = "$label is ${node.size} px")
                val bottom = node.positionInRoot.y + node.size.height
                assertTrue(bottom <= 540f - 2 * 27f, message = "$label ends at $bottom px")
            }
        }

    /** As the window gets the keys: OK is still down when the dialog opens. */
    @Test
    fun `releasing the long press leaves the dialog open`() =
        runAndroidComposeUiTest<ComponentActivity> {
            show()
            onNode(hasText(dummyServer.name) and hasClickAction())
                .performSemanticsAction(SemanticsActions.OnLongClick)
            waitForIdle()
            fun ok(action: Int, repeat: Int = 0) {
                runOnUiThread {
                    ShadowDialog.getLatestDialog()
                        .dispatchKeyEvent(
                            KeyEvent(0, 0, action, KeyEvent.KEYCODE_DPAD_CENTER, repeat),
                        )
                }
                waitForIdle()
            }

            ok(KeyEvent.ACTION_DOWN, repeat = 12)
            ok(KeyEvent.ACTION_UP)
            button("Cancel").assertIsFocused()

            ok(KeyEvent.ACTION_DOWN)
            ok(KeyEvent.ACTION_UP)
            button("Cancel").assertDoesNotExist()
            assertTrue(actions.isEmpty())
        }

    @Test
    fun `the rest of a long press does not reach the buttons`() {
        fun ok(action: Int, repeat: Int = 0) =
            KeyEvent(0, 0, action, KeyEvent.KEYCODE_DPAD_CENTER, repeat)
        val heldOk = HeldOk()

        assertTrue(heldOk.consumes(ok(KeyEvent.ACTION_DOWN, repeat = 12)))
        assertTrue(heldOk.consumes(ok(KeyEvent.ACTION_UP)))

        assertFalse(heldOk.consumes(ok(KeyEvent.ACTION_DOWN)))
        assertFalse(heldOk.consumes(ok(KeyEvent.ACTION_UP)))
        assertFalse(
            HeldOk().consumes(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_RIGHT)),
        )
    }
}
