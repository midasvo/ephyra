package dev.jdtech.jellyfin.testing

import dev.jdtech.jellyfin.domain.catalog.model.ImageSize
import dev.jdtech.jellyfin.domain.catalog.model.localImagePath
import dev.jdtech.jellyfin.domain.catalog.port.ImagePort
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

/**
 * The contract of [ImagePort] (#1367), written like [ItemContract]. The port makes no request, so
 * there are no failure tests.
 */
abstract class ImageContract : MediaServerContract() {
    /** The URLs the server itself gives for a user's picture and a chapter's. */
    private fun urls(): List<String> {
        val server = server()
        return listOf(
            assertNotNull(server.session.userImageUrl(library.userId, "tag")),
            assertNotNull(
                server.playback.chapterImageUrl(library.movieWithResume.id, 0, "tag"),
            ),
        )
    }

    @Test
    fun `an image has another url at each size and quality`() {
        val images = server().images
        for (url in urls()) {
            val sizes =
                listOf(
                    ImageSize(320, null),
                    ImageSize(null, 320),
                    ImageSize(320, 480),
                    ImageSize(320, 480, quality = 70),
                )
            val sized = sizes.map { images.sizedUrl(url, it) }
            assertEquals(sized.size + 1, (sized + url).toSet().size, "$sized")
        }
    }

    @Test
    fun `without a size it is the original`() {
        for (url in urls()) assertEquals(url, server().images.sizedUrl(url, ImageSize(null, null)))
    }

    @Test
    fun `an image that has a size keeps it`() {
        val images = server().images
        for (url in urls()) {
            val sized = images.sizedUrl(url, ImageSize(320, null))
            assertNotEquals(url, sized)
            assertEquals(sized, images.sizedUrl(sized, ImageSize(640, 640)))
        }
    }

    @Test
    fun `a url that is not the server's image is left alone`() {
        val urls =
            listOf(
                "https://example.com/poster.jpg",
                localImagePath(library.movieWithResume.id, "primary"),
            )
        for (url in urls) {
            assertEquals(url, server().images.sizedUrl(url, ImageSize(320, 480)))
            assertFalse(server().images.isUnchanging(url))
        }
    }

    @Test
    fun `a tagged image never changes, at any size`() {
        val images = server().images
        for (url in urls()) {
            assertTrue(images.isUnchanging(url))
            assertTrue(images.isUnchanging(images.sizedUrl(url, ImageSize(320, null))))
        }
    }
}
