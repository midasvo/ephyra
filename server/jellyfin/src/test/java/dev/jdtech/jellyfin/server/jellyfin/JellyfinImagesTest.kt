package dev.jdtech.jellyfin.server.jellyfin

import dev.jdtech.jellyfin.domain.catalog.model.ImageSize
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

/** The URLs the app asked a Jellyfin server for before #1367, which must stay the same. */
class JellyfinImagesTest {
    /** As the image loader and the TV hero ask for a size. */
    private fun String.withImageSize(width: Int?, height: Int?) =
        JellyfinImages.sizedUrl(this, ImageSize.forDisplay(width, height))

    private val poster = "https://demo.example/items/abc/Images/Primary?tag=t1"

    @Test
    fun `adds the size and quality to an item image`() {
        assertEquals(
            "$poster&fillWidth=320&fillHeight=480&quality=90",
            poster.withImageSize(300, 450),
        )
    }

    @Test
    fun `rounds up to a fixed size so one image has few cache entries`() {
        assertEquals(poster.withImageSize(641, 961), poster.withImageSize(900, 1200))
    }

    @Test
    fun `an exact step stays that step`() {
        assertEquals("$poster&fillWidth=640&quality=90", poster.withImageSize(640, null))
    }

    @Test
    fun `sizes above the largest step use the largest step`() {
        assertEquals("$poster&fillWidth=3840&quality=90", poster.withImageSize(7680, null))
    }

    @Test
    fun `a request with one known side only sends that side`() {
        assertEquals("$poster&fillHeight=240&quality=90", poster.withImageSize(null, 200))
    }

    @Test
    fun `a request without a size keeps the original`() {
        assertEquals(poster, poster.withImageSize(null, null))
    }

    @Test
    fun `covers backdrops, logos and chapter images and servers on a subpath`() {
        listOf(
                "https://demo.example/items/abc/Images/Backdrop/0?tag=t1",
                "https://demo.example/items/abc/Images/Logo?tag=t1",
                "http://demo.example:8096/jellyfin/Items/abc/Images/Chapter/3?tag=t1",
            )
            .forEach { assertEquals("$it&fillWidth=320&quality=90", it.withImageSize(300, null)) }
    }

    @Test
    fun `a url without a query gets one`() {
        val url = "https://demo.example/items/abc/Images/Primary"
        assertEquals("$url?fillWidth=320&quality=90", url.withImageSize(300, null))
    }

    @Test
    fun `downloaded images pass through`() {
        listOf(
                "images/abc/primary",
                "/data/user/0/nl.midasvo.findroid.ce/files/images/abc/primary",
                "file:///data/user/0/nl.midasvo.findroid.ce/files/items/abc/Images/Primary",
            )
            .forEach { assertEquals(it, it.withImageSize(300, 450)) }
    }

    @Test
    fun `adds the size to a user image`() {
        val url = "https://demo.example/Users/abc/Images/Primary?tag=t1"
        assertEquals("$url&fillWidth=160&fillHeight=160&quality=90", url.withImageSize(100, 100))
    }

    @Test
    fun `other urls pass through`() {
        listOf(
                "https://example.com/poster.jpg",
                "https://demo.example/videos/abc/Trickplay/320/0.jpg",
            )
            .forEach { assertEquals(it, it.withImageSize(300, 450)) }
    }

    @Test
    fun `a url that already has a size passes through`() {
        val url = "$poster&maxWidth=100"
        assertEquals(url, url.withImageSize(300, 450))
    }

    @Test
    fun `the Watch Next row's artwork is 480 wide, or 480 high for a poster`() {
        val still = JellyfinImages.sizedUrl(poster, ImageSize(480, null))
        val portrait = JellyfinImages.sizedUrl(poster, ImageSize(null, 480))
        assertEquals("$poster&fillWidth=480&quality=90", still)
        assertEquals("$poster&fillHeight=480&quality=90", portrait)
    }

    @Test
    fun `a receiver's artwork has the exact size and quality it is asked for`() {
        assertEquals(
            "$poster&fillWidth=1280&fillHeight=720&quality=70",
            JellyfinImages.sizedUrl(poster, ImageSize(1280, 720, quality = 70)),
        )
        assertEquals(
            "$poster&fillWidth=480&fillHeight=720&quality=70",
            JellyfinImages.sizedUrl(poster, ImageSize(480, 720, quality = 70)),
        )
    }

    @Test
    fun `an image with a tag never changes`() {
        assertTrue(JellyfinImages.isUnchanging(poster))
        assertTrue(JellyfinImages.isUnchanging("$poster&fillWidth=320&quality=90"))
        assertTrue(JellyfinImages.isUnchanging("https://demo.example/i?width=1&Tag=t1"))
        assertFalse(JellyfinImages.isUnchanging("https://demo.example/items/abc/Images/Primary"))
        assertFalse(JellyfinImages.isUnchanging("https://demo.example/i?tag=&width=1"))
    }
}
