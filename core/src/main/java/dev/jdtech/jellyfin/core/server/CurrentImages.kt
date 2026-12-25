package dev.jdtech.jellyfin.core.server

import dev.jdtech.jellyfin.domain.catalog.model.ImageSize
import dev.jdtech.jellyfin.domain.catalog.port.ImagePort
import dev.jdtech.jellyfin.domain.server.port.MediaServer

/**
 * #1367: the [ImagePort] of the server in use, asked of [server] on each call. It can be kept for
 * as long as the app runs, where `server.images` stays the one of the server it was read on.
 */
class CurrentImages(private val server: MediaServer) : ImagePort {
    override fun sizedUrl(url: String, size: ImageSize): String = server.images.sizedUrl(url, size)

    override fun isUnchanging(url: String): Boolean = server.images.isUnchanging(url)
}
