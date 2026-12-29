package dev.jdtech.jellyfin.ce.ui.focus

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec

/**
 * CE (#1453): keeps the focused item about a third down the list, as the TV default does, but on
 * the place of a whole item, so the item at the top of the list is not cut. For a list of items of
 * one height, [gap] pixels apart.
 */
@OptIn(ExperimentalFoundationApi::class)
internal fun wholeItemsSpec(gap: Int) =
    object : BringIntoViewSpec {
        override fun calculateScrollDistance(
            offset: Float,
            size: Float,
            containerSize: Float,
        ): Float {
            val step = size + gap
            return offset - (containerSize * .3f / step).toInt() * step
        }
    }
