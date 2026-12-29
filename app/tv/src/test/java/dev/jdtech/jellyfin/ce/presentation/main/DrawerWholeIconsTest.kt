package dev.jdtech.jellyfin.ce.presentation.main

import androidx.compose.foundation.ExperimentalFoundationApi
import dev.jdtech.jellyfin.ce.ui.focus.wholeItemsSpec
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

/** #1453: the drawer's list ends, at its top and its bottom, without a cut icon. */
@OptIn(ExperimentalFoundationApi::class)
class DrawerWholeIconsTest {
    // The Normal interface size on a 1080p TV: 48, 4 and 12 dp at a density of 1.7.
    private val item = 82
    private val gap = 7
    private val inset = 20

    private fun height(available: Int) = wholeIconsHeight(available, item, gap, inset)

    @Test
    fun `an item that would show a part of its icon is left out`() {
        val seven = 7 * item + 6 * gap
        assertEquals(seven, height(seven + gap + inset + 1))
        assertEquals(seven, height(seven + gap + item - inset - 1))
    }

    @Test
    fun `an item that shows its whole icon, or nothing of it, takes the room there is`() {
        val seven = 7 * item + 6 * gap
        for (available in
            listOf(seven, seven + gap, seven + gap + inset, seven + gap + item - inset)) {
            assertEquals(available, height(available))
        }
    }

    @Test
    fun `a list without room stays empty instead of getting a negative height`() {
        assertEquals(0, height(item / 2))
        assertEquals(0, height(0))
    }

    /** Scrolled anywhere, to the end too, both edges of the list cut no icon. */
    @Test
    fun `no icon is cut at any height or place`() {
        val count = 12
        val step = item + gap
        for (available in 4 * item..8 * item) {
            val height = height(available)
            val spec = wholeItemsSpec(gap)
            val end = count * step - gap - height
            for (focused in 0 until count) {
                val scroll =
                    spec
                        .calculateScrollDistance(
                            offset = (focused * step).toFloat(),
                            size = item.toFloat(),
                            containerSize = height.toFloat(),
                        )
                        .toInt()
                        .coerceIn(0, end)
                for (i in 0 until count) {
                    val top = i * step + inset - scroll
                    val bottom = i * step + item - inset - scroll
                    val whole = top >= 0 && bottom <= height
                    val hidden = bottom <= 0 || top >= height
                    assertTrue(
                        whole || hidden,
                        message = "icon $i at $top..$bottom of $height, focus on $focused",
                    )
                }
                val focusedTop = focused * step - scroll
                assertTrue(focusedTop >= 0 && focusedTop + item <= height, "focus on $focused")
            }
        }
    }
}
