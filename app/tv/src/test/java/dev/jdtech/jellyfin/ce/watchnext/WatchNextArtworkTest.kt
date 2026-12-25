package dev.jdtech.jellyfin.ce.watchnext

import dev.jdtech.jellyfin.core.presentation.dummy.dummyEpisode
import dev.jdtech.jellyfin.core.presentation.dummy.dummyMovie
import dev.jdtech.jellyfin.domain.catalog.model.Item
import dev.jdtech.jellyfin.domain.catalog.model.ItemImages
import dev.jdtech.jellyfin.server.jellyfin.JellyfinImages
import kotlin.test.assertEquals
import org.junit.jupiter.api.Test

/** The artwork URLs the launcher gets, which #1367 left as they were. */
class WatchNextArtworkTest {
    private val base = "https://demo.example/items/abc/Images"

    private fun Item.poster() = toWatchNextEntry(WatchNextKind.NEXT, JellyfinImages)!!.posterUri

    @Test
    fun `a landscape picture is asked for at the card's width`() {
        val images =
            ItemImages(primary = "$base/Primary?tag=p", backdrop = "$base/Backdrop/0?tag=b")
        val episode = dummyEpisode.copy(runtimeTicks = 12_000_000_000, images = images)
        val movie = dummyMovie.copy(runtimeTicks = 12_000_000_000, images = images)
        assertEquals("$base/Primary?tag=p&fillWidth=480&quality=90", episode.poster())
        assertEquals("$base/Backdrop/0?tag=b&fillWidth=480&quality=90", movie.poster())
    }

    @Test
    fun `a poster is asked for at the card's height`() {
        val episode =
            dummyEpisode.copy(
                runtimeTicks = 12_000_000_000,
                images = ItemImages(showPrimary = "$base/Primary?tag=s"),
            )
        val movie =
            dummyMovie.copy(
                runtimeTicks = 12_000_000_000,
                images = ItemImages(primary = "$base/Primary?tag=p"),
            )
        assertEquals("$base/Primary?tag=s&fillHeight=480&quality=90", episode.poster())
        assertEquals("$base/Primary?tag=p&fillHeight=480&quality=90", movie.poster())
    }
}
