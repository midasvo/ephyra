package dev.jdtech.jellyfin.player.local.presentation

import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.NoSampleRenderer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.RenderersFactory
import androidx.media3.exoplayer.source.SilenceMediaSource
import dev.jdtech.jellyfin.domain.playback.rule.EndOfItemSteps
import dev.jdtech.jellyfin.domain.playback.rule.EndOfItemSteps.Advance
import dev.jdtech.jellyfin.domain.playback.rule.SleepTimer
import dev.jdtech.jellyfin.domain.playback.rule.StillWatchingTracker
import dev.jdtech.jellyfin.domain.playback.rule.UpNextCountdown
import java.time.Duration
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.junit.jupiter.RobolectricExtension
import org.robolectric.shadows.ShadowSystemClock

/**
 * CE (#1400): a play under the still-watching prompt, on a real ExoPlayer that pauses at the end of
 * each item. The listener does what `PlayerViewModel` does: it answers the prompt from inside
 * `onPlayWhenReadyChanged`, while ExoPlayer is about to move on by itself. The player's one
 * renderer takes no track, so its clock alone plays the four items.
 *
 * The listener is a copy of the view model's logic; `PlayerInvariantsTest` (the #1400 test) checks
 * that the view model itself makes these calls.
 */
@ExtendWith(RobolectricExtension::class)
@Config(sdk = [34])
class StillWatchingPlayTest {
    private val player =
        ExoPlayer.Builder(
                RuntimeEnvironment.getApplication(),
                RenderersFactory { _, _, _, _, _ -> arrayOf<Renderer>(NoTrackRenderer()) },
            )
            .setPauseAtEndOfMediaItems(true)
            .build()

    private class NoTrackRenderer : NoSampleRenderer() {
        override fun getName() = "NoTrackRenderer"

        override fun render(positionUs: Long, elapsedRealtimeUs: Long) = Unit
    }

    /** The position the listener reads instead of the player's, as mpv's lags behind a seek. */
    private var laggingPositionMs: Long? = null

    private fun position() = laggingPositionMs ?: player.currentPosition

    private val steps =
        EndOfItemSteps(
            SleepTimer(),
            UpNextCountdown(),
            StillWatchingTracker(autoAdvanceThreshold = 1, inactivityThresholdMs = 0L),
            promptTimeoutSeconds = 30,
        )
    private var promptShown = false
    private val itemsPlayed = mutableListOf<Int>()

    private val listener =
        object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                itemsPlayed += player.currentMediaItemIndex
                if (steps.leavesStillWatchingItem(itemId())) promptShown = false
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) {
                    val step = steps.advance(itemId(), position(), true, false, 0L, 0L)
                    promptShown = step is Advance.AskStillWatching
                } else if (playWhenReady && promptShown) {
                    promptShown = false
                    val next = steps.confirmStillWatching(itemId(), position(), true, 0L)
                    if (next) player.seekToNextMediaItem()
                    player.play()
                }
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int,
            ) {
                if (reason != Player.DISCONTINUITY_REASON_SEEK) return
                steps.onSeek(newPosition.mediaItemIndex.toString(), newPosition.positionMs)
            }
        }

    private fun itemId() = player.currentMediaItemIndex.toString()

    @AfterEach
    fun release() {
        player.release()
    }

    /**
     * Lets the device's clock run, 10 ms at a time, until [done]. The limit is in real time, and
     * wide: the playback thread is a real one, and a busy machine can hold it up for seconds.
     */
    private fun runUntil(what: String, done: () -> Boolean) {
        val giveUpAt = System.nanoTime() + WAIT_LIMIT_NS
        while (System.nanoTime() < giveUpAt) {
            if (done()) return
            ShadowSystemClock.advanceBy(Duration.ofMillis(10))
            Thread.sleep(1)
            shadowOf(Looper.getMainLooper()).idle()
        }
        error("$what did not happen; on item ${player.currentMediaItemIndex}")
    }

    private fun playToTheEndOfTheFirstItem() {
        val source =
            SilenceMediaSource.Factory()
                .setDurationUs(DURATION_MS * C.MICROS_PER_SECOND / C.MILLIS_PER_SECOND)
        player.setMediaSources(List(4) { source.createMediaSource() })
        player.prepare()
        player.play()
        runUntil("the end of the first item") { !player.playWhenReady }
        assertEquals(0, player.currentMediaItemIndex)
        itemsPlayed.clear()
    }

    @Test
    fun `a play under the prompt goes on exactly one item`() {
        player.addListener(listener)
        playToTheEndOfTheFirstItem()
        assertTrue(promptShown)

        player.play()

        assertFalse(promptShown)
        // Well into the second item: a second move would be the third by now.
        runUntil("the second item") { player.currentPosition >= DURATION_MS / 2 }
        assertEquals(1, player.currentMediaItemIndex)
        assertEquals(listOf(1), itemsPlayed)
        assertTrue(player.isPlaying)

        // The next end asks again.
        runUntil("the end of the second item") { !player.playWhenReady }
        assertEquals(1, player.currentMediaItemIndex)
        assertTrue(promptShown)
    }

    @Test
    fun `a seek back and a play right after it stay in the item, while the position lags`() {
        player.addListener(listener)
        playToTheEndOfTheFirstItem()
        assertTrue(promptShown)

        laggingPositionMs = player.currentPosition
        player.seekTo(500L)
        player.play()
        laggingPositionMs = null

        assertFalse(promptShown)
        runUntil("play after the seek") { player.currentPosition >= 1_500L }
        assertEquals(0, player.currentMediaItemIndex)
        assertEquals(emptyList(), itemsPlayed)
    }

    @Test
    fun `without an answer ExoPlayer moves on by itself after a play at the end`() {
        playToTheEndOfTheFirstItem()

        player.play()

        // Not from inside play(): this is why the answer cannot be posted.
        assertEquals(0, player.currentMediaItemIndex)
        runUntil("the move to the second item") { player.currentMediaItemIndex == 1 }
    }

    private companion object {
        /** Longer than the two seconds a seek back has to be to count. */
        const val DURATION_MS = 4_000L

        /** A minute. */
        const val WAIT_LIMIT_NS = 60_000_000_000L
    }
}
