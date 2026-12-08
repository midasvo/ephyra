package dev.jdtech.jellyfin.presentation.player

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runAndroidComposeUiTest
import dev.jdtech.jellyfin.player.core.domain.models.SubtitleSyncCue
import dev.jdtech.jellyfin.presentation.theme.FindroidTheme
import kotlin.test.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.annotation.Config
import org.robolectric.junit.jupiter.RobolectricExtension

@ExtendWith(RobolectricExtension::class)
@Config(sdk = [34], application = Application::class, qualifiers = "en-rUS")
class SubtitleSyncDialogTest {
    @Test
    fun `shows tracks and switches to sync tab`() =
        runAndroidComposeUiTest<ComponentActivity> {
            var selectedTrack by mutableIntStateOf(-1)
            var delayMs by mutableIntStateOf(0)

            val tracks =
                listOf(
                    SubtitleTrackItem(0, "English [CC]", isSelected = false),
                    SubtitleTrackItem(1, "Spanish", isSelected = false),
                )

            setContent {
                FindroidTheme(darkTheme = true) {
                    PlayerSubtitleSyncSheet(
                        tracks = tracks,
                        selectedTrackIndex = selectedTrack,
                        subtitleDelayMs = delayMs,
                        currentPlaybackPositionMs = 60_000L,
                        availableCues = emptyList(),
                        onTrackSelected = { selectedTrack = it },
                        onDelayChanged = { delayMs = it },
                        onDismiss = {},
                    )
                }
            }

            // Subtitle track selection is displayed
            onNodeWithText("English [CC]").assertIsDisplayed()
            onNodeWithText("None").assertIsDisplayed()

            // Selecting a track activates the timing and sync controls
            onNodeWithText("English [CC]").performClick()
            assertEquals(0, selectedTrack)

            waitForIdle()
            onNodeWithText("Subtitle delay").assertIsDisplayed()
            onNodeWithText("0.0s").assertIsDisplayed()
        }

    @Test
    fun `manual delay stepper adjusts and resets delay`() =
        runAndroidComposeUiTest<ComponentActivity> {
            var appliedDelayMs by mutableIntStateOf(0)
            val tracks = listOf(SubtitleTrackItem(0, "English [CC]", isSelected = true))

            setContent {
                FindroidTheme(darkTheme = true) {
                    PlayerSubtitleSyncSheet(
                        tracks = tracks,
                        selectedTrackIndex = 0,
                        subtitleDelayMs = appliedDelayMs,
                        currentPlaybackPositionMs = 0L,
                        availableCues = emptyList(),
                        onTrackSelected = {},
                        onDelayChanged = { appliedDelayMs = it },
                        onDismiss = {},
                    )
                }
            }

            onNodeWithText("0.0s").assertIsDisplayed()

            // Click Increase delay ("+") button
            onNodeWithContentDescription("Increase delay").performClick()
            waitForIdle()
            assertEquals(100, appliedDelayMs)

            // Click Reset button
            onNodeWithText("Reset").performClick()
            waitForIdle()
            assertEquals(0, appliedDelayMs)

            // Verify formatSubtitleDelay edge cases
            assertEquals("+0.1s", formatSubtitleDelay(100))
            assertEquals("+1.5s", formatSubtitleDelay(1500))
            assertEquals("-0.3s", formatSubtitleDelay(-300))
        }

    @Test
    fun `capture line displays nearest cues and calculates reaction compensated delay`() =
        runAndroidComposeUiTest<ComponentActivity> {
            var appliedDelayMs by mutableIntStateOf(0)
            val playbackTimeMs = 45_000L

            val cues =
                listOf(
                    SubtitleSyncCue(10_000L, text = "Too early line"),
                    SubtitleSyncCue(20_000L, text = "Earlier line"),
                    SubtitleSyncCue(44_000L, text = "Line 1 nearby"),
                    SubtitleSyncCue(44_200L, text = "Just before reaction"),
                    SubtitleSyncCue(45_500L, text = "Line 3 nearby"),
                    SubtitleSyncCue(46_000L, text = "Shortly after"),
                    SubtitleSyncCue(46_800L, text = "Line 5 nearby"),
                    SubtitleSyncCue(90_000L, text = "Far future line"),
                )

            val tracks = listOf(SubtitleTrackItem(0, "English [CC]", isSelected = true))

            setContent {
                FindroidTheme(darkTheme = true) {
                    PlayerSubtitleSyncSheet(
                        tracks = tracks,
                        selectedTrackIndex = 0,
                        subtitleDelayMs = appliedDelayMs,
                        currentPlaybackPositionMs = playbackTimeMs,
                        availableCues = cues,
                        isLoadingCues = false,
                        onTrackSelected = {},
                        onDelayChanged = { appliedDelayMs = it },
                        onDismiss = {},
                    )
                }
            }

            // Click capture button
            onNodeWithText("Capture spoken line").performClick()
            waitForIdle()

            // Top 5 nearest lines around 45000ms: 45500, 44200, 44000, 46000, 46800
            onNodeWithText("Just before reaction").assertExists()
            onNodeWithText("Shortly after").assertExists()
            onNodeWithText("Line 1 nearby").assertExists()
            onNodeWithText("Line 3 nearby").assertExists()
            onNodeWithText("Line 5 nearby").assertExists()

            // Distant cues must not appear
            onNodeWithText("Too early line").assertDoesNotExist()
            onNodeWithText("Earlier line").assertDoesNotExist()
            onNodeWithText("Far future line").assertDoesNotExist()

            // Click the line
            onNodeWithText("Just before reaction").performScrollTo().performClick()
            waitForIdle()

            // Expected delay = playbackTime (45000) - cue.startTime (44200) - reaction compensation
            // (300) = +500ms
            val expected = (45_000L - 44_200L - HUMAN_REACTION_COMPENSATION_MS).toInt()
            assertEquals(500, expected)
            assertEquals(expected, appliedDelayMs)
        }
}
