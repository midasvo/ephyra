package dev.jdtech.jellyfin.player.local.engine.mpv

import android.content.Context
import android.media.AudioManager
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.Util
import dev.jdtech.mpv.MPVLib
import dev.jdtech.mpv.MPVLib.MpvEvent
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.junit.jupiter.RobolectricExtension
import org.robolectric.shadow.api.Shadow
import org.robolectric.util.ReflectionHelpers

/**
 * CE (#1400): what [MPVPlayer] does when Android refuses the audio focus, or lends it to a call.
 * The real player and Android's shadow audio manager; [ShadowMpvLib] stands in for libmpv, so mpv's
 * events come from the test.
 */
@ExtendWith(RobolectricExtension::class)
@Config(
    sdk = [34],
    shadows = [ShadowMpvLib::class],
    instrumentedPackages = ["dev.jdtech.mpv"],
)
class MpvPlayerAudioFocusTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val audio = shadowOf(context.getSystemService(AudioManager::class.java))
    private lateinit var player: MPVPlayer

    /** Every playWhenReady change, with its reason. */
    private val changes = mutableListOf<Pair<Boolean, Int>>()
    private val states = mutableListOf<Int>()
    private var error: PlaybackException? = null

    private val listener =
        object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                changes += playWhenReady to reason
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                states += playbackState
            }

            override fun onPlayerError(e: PlaybackException) {
                error = e
            }
        }

    @BeforeEach
    fun setUp() {
        ShadowMpvLib.properties.clear()
        player = MPVPlayer(context)
        player.addListener(listener)
        player.setMediaItems(mutableListOf(item("a"), item("b")), 0, 0L)
        player.prepare()
    }

    @AfterEach fun tearDown() = player.release()

    private fun item(id: String) =
        MediaItem.Builder().setMediaId(id).setUri("http://server/$id").build()

    private fun fileIsReady() {
        player.event(MpvEvent.MPV_EVENT_PLAYBACK_RESTART)
        player.eventProperty("duration", 600.0)
        player.eventProperty("time-pos", 5.0)
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun letPass(seconds: Long) =
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(seconds))

    /** What mpv was last told; the calls run on a thread of their own. */
    private fun mpvPaused(): Boolean? {
        val until = System.nanoTime() + 5_000_000_000L
        val calls = ReflectionHelpers.getField<MpvCallQueue>(player, "calls")
        while (!calls.runBounded(1_000L) {} && System.nanoTime() < until) Unit
        return ShadowMpvLib.properties["pause"]
    }

    private fun refuseFocus() =
        audio.setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_FAILED)

    private fun grantFocus() =
        audio.setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_GRANTED)

    /** As during a call: Android queues the request. */
    private fun delayFocus() =
        audio.setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_DELAYED)

    /** The focus was lost to another app for good, as before a play that is refused it. */
    private fun loseFocus() {
        player.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS)
        changes.clear()
    }

    /** A film opened during a call: the player's own first request waits too. */
    private fun openDuringCall() {
        player.release()
        changes.clear()
        delayFocus()
        player = MPVPlayer(context)
        player.addListener(listener)
        player.setMediaItems(mutableListOf(item("a"), item("b")), 0, 0L)
        player.prepare()
    }

    private val refused = false to Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS
    private val pressed = true to Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST

    /** Past the stall watch's spinner (3 s) and its give-up (60 s). */
    private fun assertNoStall() {
        states.clear()
        letPass(90)
        assertEquals(emptyList(), states)
        assertNull(error)
    }

    @Test
    fun `a play refused on a ready player pauses it, is no stall, and can be tried again`() {
        fileIsReady()
        loseFocus()
        refuseFocus()

        player.play()

        assertEquals(listOf(pressed, refused), changes)
        assertFalse(player.playWhenReady)
        assertEquals(true, mpvPaused())
        assertNoStall()

        grantFocus()
        player.play()

        assertTrue(player.isPlaying)
        assertEquals(false, mpvPaused())
    }

    @Test
    fun `a file that becomes ready without the focus pauses the player, and can be tried again`() {
        player.play()
        // The focus is lost for good and the play stands: what a play in this state leaves behind.
        ReflectionHelpers.getField<MpvAudioFocus>(player, "audioFocus").onLost()
        changes.clear()
        refuseFocus()

        fileIsReady()

        assertEquals(listOf(refused), changes)
        assertEquals(Player.STATE_READY, player.playbackState)
        assertEquals(true, mpvPaused())
        assertNoStall()

        grantFocus()
        player.play()

        assertTrue(player.isPlaying)
        assertEquals(false, mpvPaused())
    }

    @Test
    fun `a play refused while the file loads stays paused when it is ready`() {
        loseFocus()
        refuseFocus()
        player.play()
        assertEquals(listOf(pressed, refused), changes)

        grantFocus()
        fileIsReady()

        assertFalse(player.playWhenReady)
        assertEquals(true, mpvPaused())
    }

    @Test
    fun `a listener that moves on inside the play hears one refusal, and nothing plays`() {
        fileIsReady()
        // The answer to the still-watching prompt: from inside the callback of the play.
        player.addListener(
            object : Player.Listener {
                override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                    if (!playWhenReady) return
                    player.seekTo(1, C.TIME_UNSET)
                    player.play()
                }
            },
        )
        loseFocus()
        refuseFocus()

        player.play()
        fileIsReady()

        assertEquals(listOf(pressed, refused), changes)
        assertEquals(true, mpvPaused())
        assertNoStall()
    }

    @Test
    fun `a play during a call waits, is no stall, and starts when the call is over`() {
        fileIsReady()
        player.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        refuseFocus()

        player.play()
        player.seekTo(1, C.TIME_UNSET)
        fileIsReady()

        assertEquals(listOf(pressed), changes)
        assertFalse(player.isPlaying)
        assertEquals(true, mpvPaused())
        assertNoStall()

        player.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN)

        assertTrue(player.isPlaying)
        assertEquals(false, mpvPaused())
    }

    @Test
    fun `a film opened during a call waits, is no stall, and starts when the call is over`() {
        openDuringCall()

        // Without this Android answers a request during a call with a refusal.
        assertTrue(audio.lastAudioFocusRequest.audioFocusRequest.acceptsDelayedFocusGain())

        player.play()
        fileIsReady()

        assertEquals(listOf(pressed), changes)
        assertTrue(player.playWhenReady)
        assertFalse(player.isPlaying)
        assertEquals(
            Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS,
            player.playbackSuppressionReason,
        )
        assertEquals(true, mpvPaused())
        assertNoStall()

        player.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN)

        assertTrue(player.isPlaying)
        assertEquals(false, mpvPaused())
    }

    @Test
    fun `a call that ends while the film loads does not hold it back`() {
        openDuringCall()
        player.play()

        player.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN)
        fileIsReady()

        assertTrue(player.isPlaying)
        assertEquals(false, mpvPaused())
    }

    @Test
    fun `a pause while the play waits for a call cancels it`() {
        openDuringCall()
        player.play()
        fileIsReady()

        val abandoned = audio.lastAbandonedAudioFocusRequest
        player.pause()

        assertTrue(abandoned !== audio.lastAbandonedAudioFocusRequest)
        assertEquals(Player.PLAYBACK_SUPPRESSION_REASON_NONE, player.playbackSuppressionReason)
        // A gain that was on its way already.
        player.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN)
        assertFalse(player.playWhenReady)
        assertEquals(true, mpvPaused())
    }

    /** The button of the phone player and of the notification: Pause while the player waits. */
    private fun pressPlayPause() =
        Util.handlePlayPauseButtonAction(player, /* shouldShowPlayIfSuppressed= */ false)

    @Test
    fun `one press of the button during a call that interrupts a film keeps it paused`() {
        fileIsReady()
        player.play()
        player.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        assertTrue(player.playWhenReady)

        pressPlayPause()
        assertFalse(player.playWhenReady)
        player.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN)

        assertFalse(player.playWhenReady)
        assertEquals(true, mpvPaused())

        // After the call the button plays again.
        pressPlayPause()
        assertTrue(player.isPlaying)
        assertEquals(false, mpvPaused())
    }

    @Test
    fun `a second press during the call waits for its end again`() {
        fileIsReady()
        player.play()
        player.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        delayFocus()

        pressPlayPause()
        pressPlayPause()
        assertTrue(player.playWhenReady)
        assertEquals(true, mpvPaused())
        player.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN)

        assertTrue(player.isPlaying)
        assertEquals(false, mpvPaused())
    }

    @Test
    fun `one press of the button on a film opened during a call cancels the wait`() {
        openDuringCall()
        player.play()
        fileIsReady()

        pressPlayPause()
        player.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN)

        assertFalse(player.playWhenReady)
        assertEquals(true, mpvPaused())
    }

    @Test
    fun `a release while the play waits for a call cancels it`() {
        openDuringCall()
        player.play()
        fileIsReady()

        val abandoned = audio.lastAbandonedAudioFocusRequest
        player.release()

        assertTrue(abandoned !== audio.lastAbandonedAudioFocusRequest)
        player.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN)
        assertFalse(player.playWhenReady)
        assertTrue(ShadowMpvLib.properties["pause"] == true)
    }

    @Test
    fun `the next item asks for no focus that is held`() {
        fileIsReady()
        player.play()
        val before = audio.lastAudioFocusRequest
        // Android 15 could refuse a request from the background.
        refuseFocus()

        // The end of the item, as the engine that pauses there reports it, and the advance.
        player.pause()
        player.seekTo(1, C.TIME_UNSET)
        player.play()
        fileIsReady()

        assertTrue(before === audio.lastAudioFocusRequest)
        assertTrue(player.isPlaying)
        assertEquals(false, mpvPaused())
    }

    /** The control for [assertNoStall]: with the focus, the same standstill is a stall. */
    @Test
    fun `a play with the focus that stands still is a stall`() {
        fileIsReady()
        player.play()
        states.clear()

        letPass(10)

        assertEquals(listOf(Player.STATE_BUFFERING), states)
    }

    @Test
    fun `a file that is ready while paused asks for no focus`() {
        fileIsReady()
        val before = audio.lastAudioFocusRequest

        player.seekTo(1, C.TIME_UNSET)
        fileIsReady()

        assertTrue(before === audio.lastAudioFocusRequest)
        assertEquals(emptyList(), changes)
    }
}

/** libmpv without its native part: remembers what it was told, and answers nothing. */
@Implements(MPVLib::class)
class ShadowMpvLib {
    companion object {
        val properties = ConcurrentHashMap<String, Boolean>()
        val doubles = ConcurrentHashMap<String, Double>()

        /** Without `System.loadLibrary`. */
        @JvmStatic
        @Implementation
        @Suppress("ktlint:standard:function-naming", "FunctionName")
        fun __staticInitializer__() {
            ReflectionHelpers.setStaticField(
                MPVLib::class.java,
                "Companion",
                Shadow.newInstanceOf(MPVLib.Companion::class.java),
            )
        }
    }

    @Implementation fun nativeCreate(lib: MPVLib, context: Context): Long = 1L

    @Implementation
    fun nativeSetPropertyBoolean(instance: Long, name: String, value: Boolean) {
        properties[name] = value
    }

    @Implementation
    fun nativeSetPropertyDouble(instance: Long, name: String, value: Double) {
        doubles[name] = value
    }
}
