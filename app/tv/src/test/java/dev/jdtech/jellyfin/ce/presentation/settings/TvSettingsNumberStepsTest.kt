package dev.jdtech.jellyfin.ce.presentation.settings

import java.util.Locale
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.jupiter.api.Test

/** The steps of a TV number setting (#420): whole seconds for milliseconds, never below zero. */
class TvSettingsNumberStepsTest {
    @Test
    fun countsStepByOneAndTen() {
        assertEquals(listOf(1L, -1L, 10L, -10L), numberSteps(inMilliseconds = false))
    }

    @Test
    fun millisecondsStepByOneAndTenSeconds() {
        assertEquals(listOf(1000L, -1000L, 10000L, -10000L), numberSteps(inMilliseconds = true))
    }

    @Test
    fun aTimeoutGoesFromThirtyToSixtySecondsInThreePresses() {
        var value = 30000L
        repeat(3) { value = stepValue(value, 10000L)!! }
        assertEquals(60000L, value)
    }

    @Test
    fun aMinusStepNeverGoesBelowZero() {
        assertEquals(0L, stepValue(1000L, -1000L))
        assertEquals(0L, stepValue(10000L, -10000L))
        assertNull(stepValue(500L, -1000L))
        assertNull(stepValue(9999L, -10000L))
        assertNull(stepValue(0L, -1000L))
        assertNull(stepValue(0L, -1L))
        assertEquals(1L, stepValue(0L, 1L))
    }

    /** #1463: a value in milliseconds is shown in seconds, as its steps are. */
    @Test
    fun millisecondsReadAsSeconds() {
        assertEquals("5", secondsText(5000L, Locale.ENGLISH))
        assertEquals("30", secondsText(30000L, Locale.ENGLISH))
        assertEquals("0", secondsText(0L, Locale.ENGLISH))
        // A value typed on the phone that is no whole second keeps its fraction.
        assertEquals("2.5", secondsText(2500L, Locale.ENGLISH))
        assertEquals("2,5", secondsText(2500L, Locale.GERMAN))
        assertEquals("1500", secondsText(1_500_000L, Locale.ENGLISH))
        assertEquals("0.05", secondsText(50L, Locale.ENGLISH))
        // The digits of the step buttons under it, also where the language has its own.
        assertEquals("30", secondsText(30000L, Locale.forLanguageTag("fa")))
    }
}
