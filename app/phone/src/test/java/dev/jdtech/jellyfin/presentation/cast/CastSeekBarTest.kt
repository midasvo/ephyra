package dev.jdtech.jellyfin.presentation.cast

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import dev.jdtech.jellyfin.player.local.R as PlayerR
import dev.jdtech.jellyfin.presentation.theme.FindroidTheme
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "en-rUS-w411dp-h914dp")
class CastSeekBarTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private var state by mutableStateOf(CastPreviews.playing)
    private val seeks = mutableListOf<Long>()
    private val seekBar
        get() =
            rule.onNodeWithContentDescription(
                rule.activity.getString(PlayerR.string.player_controls_progress)
            )

    @Before
    fun setUp() {
        val actions =
            CastPlayerActions(
                onClose = {},
                onOpenDevices = {},
                onTogglePlay = {},
                onSeek = {},
                onSeekBy = {},
                onPrevious = {},
                onNext = {},
                onSkipSegment = {},
                onVolume = {},
                onAudioTrack = {},
                onSubtitleTrack = {},
                onRetry = {},
                onPlayAgain = {},
                onScrub = { _, position -> state = state.copy(scrubPositionMs = position) },
                onScrubFinished = {
                    state.scrubPositionMs?.let { position ->
                        seeks += position
                        state =
                            state.copy(
                                player = state.player.copy(currentPosition = position),
                                scrubPositionMs = null,
                            )
                    }
                },
                onScrubCancelled = { state = state.copy(scrubPositionMs = null) },
            )
        rule.setContent {
            FindroidTheme {
                CastPlayerContent(state, actions, sideBySide = false, closeButton = false)
            }
        }
    }

    @Test
    fun `a duration correction preserves cancellation and clears the position without seeking`() {
        startDrag()
        correctDuration()
        seekBar.performTouchInput { cancel() }

        rule.runOnIdle {
            assertNull(state.scrubPositionMs)
            assertTrue(seeks.isEmpty())
        }
    }

    @Test
    fun `releasing a drag after a duration correction commits once`() {
        startDrag()
        correctDuration()
        seekBar.performTouchInput { moveBy(Offset(-35f, 0f)) }
        val position = rule.runOnIdle { assertNotNull(state.scrubPositionMs) }
        seekBar.performTouchInput { up() }

        rule.runOnIdle {
            assertEquals(listOf(position), seeks)
            assertNull(state.scrubPositionMs)
        }
    }

    @Test
    fun `taps keyboard and accessibility actions still commit`() {
        seekBar.performTouchInput { click(centerRight - Offset(30f, 0f)) }
        rule.runOnIdle { assertEquals(1, seeks.size) }
        seekBar.performSemanticsAction(SemanticsActions.SetProgress) { it(0.5f) }
        rule.runOnIdle { assertEquals(state.player.duration / 2L, seeks[1]) }
        seekBar.performSemanticsAction(SemanticsActions.RequestFocus)
        seekBar.performKeyInput { pressKey(Key.DirectionRight) }
        rule.runOnIdle {
            assertEquals(3, seeks.size)
            assertTrue(seeks[2] > seeks[1])
        }
    }

    private fun startDrag() {
        seekBar.performTouchInput {
            down(center)
            moveBy(Offset(60f, 0f))
        }
        rule.runOnIdle {
            assertNotNull(state.scrubPositionMs)
            assertTrue(seeks.isEmpty())
        }
    }

    private fun correctDuration() {
        rule.runOnIdle {
            state = state.copy(player = state.player.copy(duration = state.player.duration * 2L))
        }
    }
}
