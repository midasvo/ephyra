package dev.jdtech.jellyfin.core.image

import androidx.compose.runtime.staticCompositionLocalOf
import dev.jdtech.jellyfin.domain.catalog.model.ImageSize
import dev.jdtech.jellyfin.domain.catalog.port.ImagePort

/**
 * #1367: the image URLs of the server in use, for composables that ask for a size themselves (the
 * TV's hero, detail pages and screensaver). Previews and UI tests that do not provide it get
 * [OriginalImages].
 */
val LocalImagePort = staticCompositionLocalOf<ImagePort> { OriginalImages }

/**
 * No server whose URLs it knows: every image is the original, and none is known to stay the same.
 */
object OriginalImages : ImagePort {
    override fun sizedUrl(url: String, size: ImageSize): String = url

    override fun isUnchanging(url: String): Boolean = false
}
