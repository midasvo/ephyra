package dev.jdtech.jellyfin.player.local.engine.mpv

import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import dev.jdtech.mpv.MPVLib.MpvEvent
import kotlin.test.assertEquals
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.junit.jupiter.RobolectricExtension
import org.robolectric.util.ReflectionHelpers

/**
 * CE (#1386): mpv keeps its speed for the next file and reports no change for it, so [MPVPlayer]
 * has to keep it too. It went back to 1x there, and a pick of 1x then did nothing.
 */
@ExtendWith(RobolectricExtension::class)
@Config(
    sdk = [34],
    shadows = [ShadowMpvLib::class],
    instrumentedPackages = ["dev.jdtech.mpv"],
)
class MpvPlayerSpeedTest {
    private lateinit var player: MPVPlayer

    @BeforeEach
    fun setUp() {
        ShadowMpvLib.properties.clear()
        ShadowMpvLib.doubles.clear()
        player = MPVPlayer(RuntimeEnvironment.getApplication())
        player.setMediaItems(mutableListOf(item("a"), item("b")), 0, 0L)
        player.prepare()
        fileIsReady()
    }

    @AfterEach fun tearDown() = player.release()

    private fun item(id: String) =
        MediaItem.Builder().setMediaId(id).setUri("http://server/$id").build()

    private fun fileIsReady() {
        player.event(MpvEvent.MPV_EVENT_PLAYBACK_RESTART)
        shadowOf(Looper.getMainLooper()).idle()
    }

    /** Sets [speed], and has mpv report it when it was told, as it does for a change. */
    private fun pick(speed: Float) {
        ShadowMpvLib.doubles.remove("speed")
        player.setPlaybackSpeed(speed)
        mpvSpeed()?.let { player.eventProperty("speed", it) }
        shadowOf(Looper.getMainLooper()).idle()
    }

    /** What mpv was last told; the calls run on a thread of their own. */
    private fun mpvSpeed(): Double? {
        val until = System.nanoTime() + 5_000_000_000L
        val calls = ReflectionHelpers.getField<MpvCallQueue>(player, "calls")
        while (!calls.runBounded(1_000L) {} && System.nanoTime() < until) Unit
        return ShadowMpvLib.doubles["speed"]
    }

    @Test
    fun `the next item keeps the speed, and 1x can be picked there`() {
        pick(1.1f)

        player.seekTo(1, C.TIME_UNSET)
        fileIsReady()

        assertEquals(1.1f, player.playbackParameters.speed)

        pick(1f)

        assertEquals(1.0, mpvSpeed())
        assertEquals(1f, player.playbackParameters.speed)
    }
}
