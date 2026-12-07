package dev.jdtech.jellyfin.baselineprofile

import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.test.uiautomator.By
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until

const val PACKAGE_NAME = "nl.midasvo.findroid.ce"

private const val SCREEN_TIMEOUT_MS = 5_000L

/** The show screen's seasons row (`ShowScreen.kt`), seen as a resource id. */
private const val SEASONS_TAG = "ce_show_seasons"

/** How many Home cards the journey opens at most to find a show. */
private const val MAX_CARDS = 8

/**
 * Starts the app and drives it as far as the device's state allows.
 *
 * Text is translated and changes with the server, so this finds things by structure (the scrollable
 * list, the clickable cards in it) and by the one test tag it needs: the show screen's seasons row.
 * - Logged in: Home rows, scroll, then open Home's cards one by one until one is a show (its screen
 *   has a seasons row), open the first season, and back to Home. When no card is a show the run
 *   still ends on Home; it just profiles less.
 * - Not logged in: the setup screens are on screen instead; scroll what scrolls.
 *
 * Returns true when the logged-in journey ran, false when only the setup screens were seen.
 */
fun MacrobenchmarkScope.appJourney(): Boolean {
    pressHome()
    startActivityAndWait()

    val home = device.wait(Until.findObject(By.scrollable(true)), SCREEN_TIMEOUT_MS)
    if (home == null) {
        // Welcome / server setup: short screens. Let them settle and nudge them.
        device.waitForIdle()
        val x = device.displayWidth / 2
        repeat(2) { device.swipe(x, device.displayHeight * 3 / 4, x, device.displayHeight / 4, 20) }
        device.waitForIdle()
        return false
    }

    // Swipe the screen instead of flinging the found list: Home recomposes while its rows load
    // and a held UiObject2 goes stale.
    device.waitForIdle()
    repeat(2) { swipeVertical(up = true) }
    device.waitForIdle()
    repeat(2) { swipeVertical(up = false) }
    device.waitForIdle()

    // Home's cards in turn (a movie, an episode or a show) until one opens a show, then its first
    // season. Every other card's screen is profiled on the way.
    for (index in 0 until MAX_CARDS) {
        if (!openHomeCard(index)) break
        if (openFirstSeason()) {
            device.pressBack()
            device.waitForIdle()
            device.pressBack()
            device.waitForIdle()
            break
        }
        device.pressBack()
        device.waitForIdle()
    }
    return true
}

private fun MacrobenchmarkScope.swipeVertical(up: Boolean) {
    val x = device.displayWidth / 2
    val high = device.displayHeight / 4
    val low = device.displayHeight * 3 / 4
    if (up) device.swipe(x, low, x, high, 25) else device.swipe(x, high, x, low, 25)
    device.waitForIdle()
}

/**
 * Opens Home's card number [index] (in the order the screen lists them); false if there is none.
 */
private fun MacrobenchmarkScope.openHomeCard(index: Int): Boolean = clickRetrying {
    val list =
        device.wait(Until.findObject(By.scrollable(true)), SCREEN_TIMEOUT_MS)
            ?: return@clickRetrying null
    list.findObjects(By.clickable(true)).filter { it.isCard() }.getOrNull(index)
}

/**
 * On a show screen: scrolls the seasons row into view and opens its first season. False, without
 * leaving the screen, when it has no seasons row (not a show, or a show without seasons).
 */
private fun MacrobenchmarkScope.openFirstSeason(): Boolean {
    // The row is below the header and the buttons: scroll until it is on screen.
    var seen = device.wait(Until.hasObject(By.res(SEASONS_TAG)), SCREEN_TIMEOUT_MS)
    var swipes = 0
    while (!seasonsOnScreen() && swipes < 4) {
        swipeVertical(up = true)
        swipes++
        seen = seen || device.hasObject(By.res(SEASONS_TAG))
    }
    if (!seen) return false
    return clickRetrying {
        device.findObject(By.res(SEASONS_TAG))?.findObjects(By.clickable(true))?.firstOrNull {
            it.isCard()
        }
    }
}

private fun MacrobenchmarkScope.seasonsOnScreen(): Boolean =
    try {
        val row = device.findObject(By.res(SEASONS_TAG))
        row != null && row.visibleBounds.height() > device.displayHeight / 6
    } catch (_: StaleObjectException) {
        false
    }

/** A card, not a button or a line of text: tall enough. */
private fun UiObject2.isCard(): Boolean = visibleBounds.height() > 100

/**
 * Clicks what [find] returns, again when the tree changed under it. False when it found nothing.
 */
private fun MacrobenchmarkScope.clickRetrying(find: () -> UiObject2?): Boolean {
    repeat(3) {
        try {
            val target = find() ?: return false
            target.click()
            device.waitForIdle()
            return true
        } catch (_: StaleObjectException) {
            device.waitForIdle()
        }
    }
    return false
}
