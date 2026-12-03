package dev.jdtech.jellyfin.player.local.domain

import dev.jdtech.jellyfin.player.core.domain.models.PlayerItem
import dev.jdtech.jellyfin.repository.PlaybackEvents
import kotlin.properties.Delegates

/** Publishes downloads the resolved playlist can still open, including earlier items. */
internal fun playlistItems(events: PlaybackEvents) =
    Delegates.observable<List<PlayerItem>>(emptyList()) { _, _, items ->
        events.onQueuedDownloads(items.filter { it.streamCap == null }.map { it.itemId }.toSet())
    }
