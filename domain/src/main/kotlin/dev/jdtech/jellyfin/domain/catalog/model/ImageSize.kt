package dev.jdtech.jellyfin.domain.catalog.model

/**
 * The size to ask the server for an image at (#1367): one that covers [width] by [height] pixels. A
 * null side is left to the server, and with both null the image is the original. [quality] is the
 * compression, from 0 to 100.
 */
data class ImageSize(val width: Int?, val height: Int?, val quality: Int = DEFAULT_QUALITY) {
    companion object {
        const val DEFAULT_QUALITY = 90

        /**
         * Sizes that [forDisplay] rounds up to. The server caches every size it renders, and so
         * does Coil, so a fixed set keeps one image from filling both caches with near-identical
         * copies.
         */
        private val STEPS = listOf(160, 240, 320, 480, 640, 960, 1280, 1920, 2560, 3840)

        /** The size for an image shown at [width] by [height], each rounded up to a fixed step. */
        fun forDisplay(width: Int?, height: Int?): ImageSize =
            ImageSize(width?.roundedToStep(), height?.roundedToStep())

        private fun Int.roundedToStep(): Int = STEPS.firstOrNull { it >= this } ?: STEPS.last()
    }
}
