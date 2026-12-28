package dev.jdtech.jellyfin.ce.ui

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.jdtech.jellyfin.domain.common.model.InterfaceSize

/**
 * CE (G10, Rule 3): Android TV 10-foot UI safe-area spacing tokens.
 *
 * Android TV specifies a 5% overscan safety margin, which translates to 48 dp left and right and 27
 * dp top and bottom on 1080p displays.
 *
 * It stays 5% of the screen at every interface size (#1451): a dp is smaller on screen at a smaller
 * size, so the margin takes more of them. In a composition, read the properties; the functions give
 * the margin for a given size.
 */
object TvSafeArea {
    val horizontal: Dp
        @Composable @ReadOnlyComposable get() = horizontal(LocalInterfaceSize.current)

    val vertical: Dp
        @Composable @ReadOnlyComposable get() = vertical(LocalInterfaceSize.current)

    /** The height of a TV's screen without the margins above and below. */
    val height: Dp
        @Composable
        @ReadOnlyComposable
        get() = 540.dp / LocalInterfaceSize.current.factor - vertical * 2

    val paddingValues: PaddingValues
        @Composable
        @ReadOnlyComposable
        get() = PaddingValues(horizontal = horizontal, vertical = vertical)

    fun horizontal(size: InterfaceSize): Dp = 48.dp / size.factor

    fun vertical(size: InterfaceSize): Dp = 27.dp / size.factor
}

/** Applies TV safe area padding (5% of the screen on each side) to the composable. */
@Composable
@ReadOnlyComposable
fun Modifier.tvSafeAreaPadding(): Modifier = this.padding(TvSafeArea.paddingValues)
