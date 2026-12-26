package dev.jdtech.jellyfin

import android.app.Application
import android.os.Looper
import android.view.View
import androidx.activity.ComponentActivity
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.ui.R as Media3R
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import dev.jdtech.jellyfin.core.R as CoreR
import dev.jdtech.jellyfin.databinding.ActivityPlayerBinding
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.junit.jupiter.RobolectricExtension

/** #1409: the play/pause button of the phone player's own layout, while a call has the audio. */
@ExtendWith(RobolectricExtension::class)
@Config(sdk = [34], application = Application::class)
class PlayerPlayPauseTest {
    private val player = WaitingPlayer()
    private val activity = Robolectric.buildActivity(ComponentActivity::class.java)

    private fun showPlayer(configure: ActivityPlayerBinding.() -> Unit): View {
        activity.get().setTheme(CoreR.style.Theme_Findroid_Player)
        activity.setup()
        val binding = ActivityPlayerBinding.inflate(activity.get().layoutInflater)
        activity.get().setContentView(binding.root)
        binding.playerView.player = player
        binding.configure()
        binding.playerView.showController()
        idle()
        return binding.playerView.findViewById(Media3R.id.exo_play_pause)
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun text(id: Int) = activity.get().getString(id)

    @Test
    fun `while the player waits the button shows Pause, and one press pauses`() {
        val button = showPlayer { playerView.showPauseWhileWaiting() }
        assertEquals(text(Media3R.string.exo_controls_pause_description), button.contentDescription)

        button.performClick()
        idle()

        assertFalse(player.playWhenReady)
        assertEquals(text(Media3R.string.exo_controls_play_description), button.contentDescription)

        // Changed their mind: the player waits again.
        button.performClick()
        idle()

        assertTrue(player.playWhenReady)
        assertEquals(text(Media3R.string.exo_controls_pause_description), button.contentDescription)
    }

    /** The control: what media3 does without the setting. */
    @Test
    fun `media3 by itself shows Play, and a press changes nothing`() {
        val button = showPlayer {}
        assertEquals(text(Media3R.string.exo_controls_play_description), button.contentDescription)

        button.performClick()
        idle()

        assertTrue(player.playWhenReady)
    }

    /** Ready and set to play, with the audio at a call. */
    private class WaitingPlayer : SimpleBasePlayer(Looper.getMainLooper()) {
        private var state =
            State.Builder()
                .setAvailableCommands(Player.Commands.Builder().addAllCommands().build())
                .setPlaylist(
                    listOf(
                        MediaItemData.Builder("film")
                            .setMediaItem(MediaItem.fromUri("http://server/film"))
                            .build(),
                    ),
                )
                .setPlaybackState(Player.STATE_READY)
                .setPlayWhenReady(true, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
                .setPlaybackSuppressionReason(
                    Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS,
                )
                .build()

        override fun getState(): State = state

        override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
            state =
                state
                    .buildUpon()
                    .setPlayWhenReady(
                        playWhenReady,
                        Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST,
                    )
                    .build()
            return Futures.immediateVoidFuture()
        }

        override fun handleSetVideoOutput(videoOutput: Any): ListenableFuture<*> =
            Futures.immediateVoidFuture()

        override fun handleClearVideoOutput(videoOutput: Any?): ListenableFuture<*> =
            Futures.immediateVoidFuture()
    }
}
