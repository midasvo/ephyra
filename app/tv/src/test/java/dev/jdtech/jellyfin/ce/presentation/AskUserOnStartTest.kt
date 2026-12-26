package dev.jdtech.jellyfin.ce.presentation

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import kotlin.test.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.annotation.Config
import org.robolectric.junit.jupiter.RobolectricExtension

/**
 * "Ask who is watching" (#245) asks once at a start in a profile, not after picking one (#1408).
 */
@OptIn(ExperimentalTestApi::class)
@ExtendWith(RobolectricExtension::class)
@Config(sdk = [34], application = Application::class)
class AskUserOnStartTest {
    private var setupComplete by mutableStateOf(false)
    private var ask by mutableStateOf(true)
    private var shown by mutableStateOf(true)
    private var asked = 0

    private fun ComposeUiTest.start(inProfile: Boolean) {
        setupComplete = inProfile
        setContent {
            // Taken away and shown again with its saved state, as on a rotation.
            val holder = rememberSaveableStateHolder()
            if (shown) {
                holder.SaveableStateProvider("app") {
                    AskUserOnStart(setupComplete, ask, onAsk = { asked++ })
                }
            }
        }
        waitForIdle()
    }

    private fun ComposeUiTest.recreate() {
        shown = false
        waitForIdle()
        shown = true
        waitForIdle()
    }

    @Test
    fun `a start in a profile asks once, also after a rotation`() = runComposeUiTest {
        start(inProfile = true)
        assertEquals(1, asked)

        recreate()
        assertEquals(1, asked)
    }

    @Test
    fun `a profile picked in the setup screens is not asked for again`() = runComposeUiTest {
        start(inProfile = false)
        recreate()
        setupComplete = true
        waitForIdle()

        assertEquals(0, asked)
    }

    @Test
    fun `turning the setting on later does not ask there and then`() = runComposeUiTest {
        ask = false
        start(inProfile = true)
        ask = true
        waitForIdle()

        assertEquals(0, asked)
    }
}
