package dev.jdtech.jellyfin.core.server

import dev.jdtech.jellyfin.domain.catalog.model.ImageSize
import dev.jdtech.jellyfin.domain.server.model.ServerType
import dev.jdtech.jellyfin.domain.server.port.ActiveServer
import dev.jdtech.jellyfin.domain.server.port.ActiveServerHolder
import dev.jdtech.jellyfin.testing.FakeContractLibrary
import dev.jdtech.jellyfin.testing.FakeMediaServer
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

/** #1367: the image port an app keeps follows the server in use. */
class CurrentImagesTest {
    @Test
    fun `it follows a switch of server`() {
        val active = ActiveServerHolder()
        val servers = mapOf(ServerType.JELLYFIN to FakeMediaServer())
        val images = CurrentImages(CurrentMediaServer(servers, active))
        val url = "${FakeContractLibrary.address}/poster?tag=t1"
        val size = ImageSize(320, null)

        assertEquals("$url&size=320xnull@90", images.sizedUrl(url, size))
        assertTrue(images.isUnchanging(url))

        // A type without an adapter: nothing is known about its URLs.
        active.switchTo(ActiveServer(type = "plex"))
        assertEquals(url, images.sizedUrl(url, size))
        assertFalse(images.isUnchanging(url))
    }
}
