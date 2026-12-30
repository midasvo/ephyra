package dev.jdtech.jellyfin.ce.presentation.settings

import java.util.Locale
import kotlin.test.assertEquals
import org.junit.jupiter.api.Test

/** How the TV lists and words a number setting (#1463). */
class TvSettingsNumbersTest {
    @Test
    fun theListIsTheChoicesOfTheSetting() {
        assertEquals(listOf(10L, 30L, 60L), numberChoices(listOf(10L, 30L, 60L), value = 30L))
    }

    /** A value typed on the phone, or from before the list, stays there to go back to. */
    @Test
    fun aValueThatIsNoChoiceIsListedInItsPlace() {
        assertEquals(listOf(10L, 30L, 42L, 60L), numberChoices(listOf(10L, 30L, 60L), value = 42L))
        assertEquals(listOf(5L, 10L, 30L), numberChoices(listOf(10L, 30L), value = 5L))
    }

    /** The model's value before the page has loaded is -1: no such option. */
    @Test
    fun aValueBelowZeroIsNotListed() {
        assertEquals(listOf(10L, 30L), numberChoices(listOf(10L, 30L), value = -1L))
    }

    /** A value in milliseconds is shown in seconds. */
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
        // Plain digits, also where the language has its own.
        assertEquals("30", secondsText(30000L, Locale.forLanguageTag("fa")))
    }
}
