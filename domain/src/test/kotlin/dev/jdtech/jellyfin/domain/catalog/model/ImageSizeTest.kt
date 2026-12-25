package dev.jdtech.jellyfin.domain.catalog.model

import kotlin.test.assertEquals
import org.junit.jupiter.api.Test

class ImageSizeTest {
    @Test
    fun `a display size is rounded up to a step`() {
        assertEquals(ImageSize(320, 480), ImageSize.forDisplay(300, 450))
        assertEquals(ImageSize(640, null), ImageSize.forDisplay(640, null))
        assertEquals(ImageSize(null, 3840), ImageSize.forDisplay(null, 7680))
    }

    @Test
    fun `an exact size stays as it is`() {
        assertEquals(720, ImageSize(1280, 720, quality = 70).height)
    }
}
