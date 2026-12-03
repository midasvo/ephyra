package dev.jdtech.jellyfin.player.local.domain

import dev.jdtech.jellyfin.models.toItemId
import dev.jdtech.jellyfin.models.toMediaSourceId
import dev.jdtech.jellyfin.player.core.domain.models.PlayerItem
import dev.jdtech.jellyfin.repository.PlaybackEvents
import kotlin.test.assertEquals
import org.junit.jupiter.api.Test

class QueuedDownloadsTest {
    @Test
    fun `only local downloads are protected including earlier playlist items`() {
        val previous = item("previous", cap = null)
        val current = item("current", cap = 0)
        val next = item("next", cap = null)
        val transcoded = item("transcoded", cap = 1_000_000)
        val events = PlaybackEvents()
        var items by playlistItems(events)

        items = listOf(previous, current, next, transcoded)

        assertEquals(setOf(previous.itemId, next.itemId), events.queuedDownloadIds.value)
        items = listOf(next)
        assertEquals(setOf(next.itemId), events.queuedDownloadIds.value)
        items = emptyList()
        assertEquals(emptySet(), events.queuedDownloadIds.value)
    }

    private fun item(id: String, cap: Int?) =
        PlayerItem(
            name = id,
            itemId = id.toItemId(),
            mediaSourceId = id.toMediaSourceId(),
            playbackPosition = 0L,
            streamCap = cap,
        )
}
