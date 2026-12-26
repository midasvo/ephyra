package dev.jdtech.jellyfin.player.local.presentation

import android.app.Application
import android.media.AudioManager
import android.os.Looper
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.NoSampleRenderer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.RenderersFactory
import androidx.media3.exoplayer.source.SilenceMediaSource
import androidx.media3.session.MediaSession
import java.time.Duration
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.junit.jupiter.RobolectricExtension
import org.robolectric.shadows.ShadowSystemClock

/**
 * CE (#1409): a real ExoPlayer, and the app's media session over it, when a call interrupts a film.
 * mpv's side is in `MpvPlayerAudioFocusTest`.
 */
@ExtendWith(RobolectricExtension::class)
@Config(sdk = [34], application = Application::class)
class PauseDuringCallTest {
    private val application: Application = RuntimeEnvironment.getApplication()
    private val audio = shadowOf(application.getSystemService(AudioManager::class.java))
    private val player =
        ExoPlayer.Builder(
                application,
                RenderersFactory { _, _, _, _, _ -> arrayOf<Renderer>(NoTrackRenderer()) },
            )
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build(),
                true,
            )
            .build()
    private lateinit var session: MediaSession

    private class NoTrackRenderer : NoSampleRenderer() {
        override fun getName() = "NoTrackRenderer"

        override fun render(positionUs: Long, elapsedRealtimeUs: Long) = Unit
    }

    @BeforeEach
    fun callInterruptsFilm() {
        session = AndroidPlayerMediaSessions(application).create(player)
        player.setMediaSource(
            SilenceMediaSource.Factory()
                .setDurationUs(600 * C.MICROS_PER_SECOND)
                .createMediaSource(),
        )
        player.prepare()
        player.play()
        runUntil("playing") { player.isPlaying }
        focusChanges(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        runUntil("waiting") {
            player.playbackSuppressionReason ==
                Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS
        }
        assertTrue(player.playWhenReady)
    }

    @AfterEach
    fun release() {
        session.release()
        player.release()
    }

    private fun focusChanges(change: Int) {
        audio.lastAudioFocusRequest.listener.onAudioFocusChange(change)
    }

    private fun letPass() =
        repeat(50) {
            ShadowSystemClock.advanceBy(Duration.ofMillis(10))
            Thread.sleep(1)
            shadowOf(Looper.getMainLooper()).idle()
        }

    private fun runUntil(what: String, done: () -> Boolean) {
        val giveUpAt = System.nanoTime() + 60_000_000_000L
        while (!done()) {
            check(System.nanoTime() < giveUpAt) { "$what did not happen" }
            letPass()
        }
    }

    /** What the notification and a headset's play/pause key do. */
    private fun pressPlayPause() =
        Util.handlePlayPauseButtonAction(player, session.showPlayButtonIfPlaybackIsSuppressed)

    @Test
    fun `one press while it waits pauses, and nothing starts after the call`() {
        pressPlayPause()
        assertFalse(player.playWhenReady)

        focusChanges(AudioManager.AUDIOFOCUS_GAIN)
        letPass()

        assertFalse(player.playWhenReady)
        assertFalse(player.isPlaying)
    }

    @Test
    fun `without a press the film goes on after the call`() {
        focusChanges(AudioManager.AUDIOFOCUS_GAIN)
        runUntil("playing after the call") { player.isPlaying }
    }

    @Test
    fun `the notification shows Pause while it waits, and Play after a press`() {
        fun showsPlay() =
            Util.shouldShowPlayButton(player, session.showPlayButtonIfPlaybackIsSuppressed)
        assertFalse(showsPlay())

        pressPlayPause()

        assertTrue(showsPlay())
    }
}
