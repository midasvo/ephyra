package dev.jdtech.jellyfin.server.jellyfin

import dev.jdtech.jellyfin.domain.catalog.model.ImageSize
import dev.jdtech.jellyfin.domain.catalog.port.ImagePort

private val JELLYFIN_IMAGE_URL =
    Regex("""^https?://.+/(?:items|users)/[^/?]+/images/[^?]+(\?.*)?$""", RegexOption.IGNORE_CASE)

private val SIZED_IMAGE_URL =
    Regex(
        """[?&](fillWidth|fillHeight|maxWidth|maxHeight|width|height)=""",
        RegexOption.IGNORE_CASE,
    )

private val IMAGE_TAG = Regex("""[?&]tag=[^&]""", RegexOption.IGNORE_CASE)

/**
 * Jellyfin's image URLs (#1367): the parameters that size one, and the tag that names its content.
 */
object JellyfinImages : ImagePort {
    /**
     * Uses `fillWidth` and `fillHeight`, which return an image that covers the box, as the web
     * client does. With `maxWidth`, a wide backdrop cropped into a tall poster would come back too
     * low to fill it.
     */
    override fun sizedUrl(url: String, size: ImageSize): String {
        if (size.width == null && size.height == null) return url
        if (!JELLYFIN_IMAGE_URL.matches(url) || SIZED_IMAGE_URL.containsMatchIn(url)) return url

        val params =
            listOfNotNull(
                size.width?.let { "fillWidth=$it" },
                size.height?.let { "fillHeight=$it" },
                "quality=${size.quality}",
            )
        return url + (if ('?' in url) "&" else "?") + params.joinToString("&")
    }

    /** The `tag` names the image's content: new artwork gets a new tag, and so a new URL. */
    override fun isUnchanging(url: String): Boolean = IMAGE_TAG.containsMatchIn(url)
}
