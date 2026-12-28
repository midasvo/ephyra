package dev.jdtech.jellyfin.ce.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import dev.jdtech.jellyfin.domain.common.model.InterfaceSize

/**
 * CE (#1451, TV ADR 0009): the interface size the screens under it are drawn at. Without
 * [ProvideInterfaceSize] it is [InterfaceSize.LARGE], the screen's own density: in the screensaver
 * and its settings, in previews and in tests.
 */
val LocalInterfaceSize = staticCompositionLocalOf { InterfaceSize.LARGE }

/** Draws [content] at [size]. Views, such as the player's video and subtitles, don't follow it. */
@Composable
fun ProvideInterfaceSize(size: InterfaceSize, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalInterfaceSize provides size) { InterfaceScaled(content) }
}

/**
 * Gives [content] the density of [LocalInterfaceSize]. A dialog's window starts from the screen's
 * density again, so what it shows goes through this (`TvDialog`).
 *
 * The factor goes over the context's density, never over [LocalDensity], which may be scaled
 * already.
 */
@Composable
fun InterfaceScaled(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val size = LocalInterfaceSize.current
    val density =
        remember(context, configuration, size) { interfaceDensity(Density(context), size) }
    CompositionLocalProvider(LocalDensity provides density, content = content)
}

/** [base] at [size]. The system's font scale passes through, and Large is [base] itself. */
internal fun interfaceDensity(base: Density, size: InterfaceSize): Density =
    if (size == InterfaceSize.LARGE) base else Density(base.density * size.factor, base.fontScale)
