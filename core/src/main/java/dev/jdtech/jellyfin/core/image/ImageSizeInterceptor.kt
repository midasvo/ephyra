package dev.jdtech.jellyfin.core.image

import android.net.Uri
import coil3.intercept.Interceptor
import coil3.request.ImageResult
import coil3.size.Dimension
import coil3.size.pxOrElse
import dev.jdtech.jellyfin.domain.catalog.model.ImageSize
import dev.jdtech.jellyfin.domain.catalog.port.ImagePort

/**
 * Asks the server for artwork at the size it will be shown, instead of the full-size original,
 * while [isEnabled] says so. Off by default: the server resizes each image the first time a size is
 * asked for, which costs a busy server more than the smaller download saves.
 *
 * [images] is read for each request, not when the image loader is built: its first read may open
 * the database.
 *
 * Lives in the image loader so nothing else sees the sized URLs: downloads fetch the URLs in
 * `ItemImages` directly and keep storing the original.
 */
class ImageSizeInterceptor(
    private val images: () -> ImagePort,
    private val isEnabled: () -> Boolean,
) : Interceptor {
    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        if (!isEnabled()) return chain.proceed()
        val data = chain.request.data
        if (data !is String && data !is Uri && data !is coil3.Uri) return chain.proceed()

        val url = data.toString()
        val size = ImageSize.forDisplay(chain.size.width.pxOrNull(), chain.size.height.pxOrNull())
        val sizedUrl = images().sizedUrl(url, size)
        if (sizedUrl == url) return chain.proceed()

        return chain.withRequest(chain.request.newBuilder().data(sizedUrl).build()).proceed()
    }

    private fun Dimension.pxOrNull(): Int? = pxOrElse { -1 }.takeIf { it > 0 }
}
