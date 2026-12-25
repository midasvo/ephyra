package dev.jdtech.jellyfin.domain.catalog.port

import dev.jdtech.jellyfin.domain.catalog.model.ImageSize

/**
 * What only the server's adapter knows about the URLs of its images (#1367). Nothing here makes a
 * request or fails.
 */
interface ImagePort {
    /**
     * [url] with [size] in it. A [size] without a side, a URL that already has a size and a URL
     * that is not one of the server's images (a downloaded file, another site) give [url] itself.
     */
    fun sizedUrl(url: String, size: ImageSize): String

    /**
     * Whether [url] always gives the same picture, because new artwork gets a new URL. Such an
     * image is shown from the cache without asking the server again.
     */
    fun isUnchanging(url: String): Boolean
}
