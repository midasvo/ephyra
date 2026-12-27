package dev.jdtech.jellyfin.domain.playback.rule

import java.util.Locale
import kotlin.test.assertEquals
import org.junit.jupiter.api.Test

class PlaybackSpeedsTest {
    @Test
    fun `steps up from the slowest speed meet every preset exactly and stop at the fastest`() {
        val speeds = generateSequence(PlaybackSpeeds.MIN) { PlaybackSpeeds.faster(it) }
        val all = speeds.take(PlaybackSpeeds.STEP_COUNT + 1).toList()

        assertEquals(PlaybackSpeeds.MAX, all.last())
        assertEquals(all.size, all.distinct().size)
        assertEquals(PlaybackSpeeds.PRESETS, all.filter { it in PlaybackSpeeds.PRESETS })
        assertEquals(PlaybackSpeeds.MAX, PlaybackSpeeds.faster(PlaybackSpeeds.MAX))
    }

    @Test
    fun `steps down undo steps up and stop at the slowest`() {
        assertEquals(1f, PlaybackSpeeds.slower(PlaybackSpeeds.faster(1f)))
        assertEquals(0.95f, PlaybackSpeeds.slower(1f))
        assertEquals(PlaybackSpeeds.MIN, PlaybackSpeeds.slower(PlaybackSpeeds.MIN))
    }

    @Test
    fun `a step from a speed between two offered ones lands on an offered one`() {
        assertEquals(1.15f, PlaybackSpeeds.faster(1.12f))
        assertEquals(1.05f, PlaybackSpeeds.slower(1.12f))
    }

    @Test
    fun `holding speeds up to the held speed and never slows down`() {
        assertEquals(2f, PlaybackSpeeds.whileHeld(playing = 1.1f, held = 2f))
        assertEquals(2.5f, PlaybackSpeeds.whileHeld(playing = 2.5f, held = 2f))
    }

    @Test
    fun `a value of the slider becomes the nearest offered speed`() {
        assertEquals(1.1f, PlaybackSpeeds.nearest(1.0999999f))
        assertEquals(1.1f, PlaybackSpeeds.nearest(1.12f))
        assertEquals(1.15f, PlaybackSpeeds.nearest(1.13f))
        assertEquals(PlaybackSpeeds.MIN, PlaybackSpeeds.nearest(0f))
        assertEquals(PlaybackSpeeds.MAX, PlaybackSpeeds.nearest(9f))
    }

    @Test
    fun `a speed of the user's own is no preset, but has a nearest one`() {
        assertEquals(2, PlaybackSpeeds.presetIndex(1f))
        assertEquals(-1, PlaybackSpeeds.presetIndex(1.1f))
        assertEquals(2, PlaybackSpeeds.nearestPresetIndex(1.1f))
        assertEquals(PlaybackSpeeds.PRESETS.lastIndex, PlaybackSpeeds.nearestPresetIndex(3f))
    }

    @Test
    fun `the label drops zeros and follows the language`() {
        assertEquals("1x", PlaybackSpeeds.label(1f, Locale.ENGLISH))
        assertEquals("1.1x", PlaybackSpeeds.label(1.1f, Locale.ENGLISH))
        assertEquals("1.25x", PlaybackSpeeds.label(1.25f, Locale.ENGLISH))
        assertEquals("1,25x", PlaybackSpeeds.label(1.25f, Locale.forLanguageTag("nl")))
        assertEquals("۱٫۲۵x", PlaybackSpeeds.label(1.25f, Locale.forLanguageTag("fa")))
    }
}
