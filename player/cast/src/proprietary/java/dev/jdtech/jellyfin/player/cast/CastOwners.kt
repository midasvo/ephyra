package dev.jdtech.jellyfin.player.cast

import dev.jdtech.jellyfin.application.playback.service.PlaybackOrigin
import dev.jdtech.jellyfin.domain.common.model.ItemId
import dev.jdtech.jellyfin.domain.server.port.ActiveServerHolder
import java.util.concurrent.ConcurrentHashMap

/**
 * CE (#1437): whose account each stream on the receiver was asked for as. Its reports go to that
 * account and no other. One queue can have streams of two accounts: another user of the server can
 * pick a running cast up, and what the app adds to it then is theirs while it has no login of the
 * first user.
 */
internal class CastOwners(active: ActiveServerHolder) {
    private val byItem = ConcurrentHashMap<ItemId, PlaybackOrigin>()

    /**
     * The owner of what the receiver was last seen to play. It is behind while a load is on its
     * way, so a new stream is asked for as the owner [of] its item.
     */
    private var current = PlaybackOrigin(active)

    /** The stream of [itemId] was asked for as [owner]. */
    fun put(itemId: ItemId, owner: PlaybackOrigin) {
        byItem[itemId] = owner
    }

    fun of(itemId: ItemId): PlaybackOrigin = byItem[itemId] ?: current

    /** [itemId] is what plays now. */
    fun playing(itemId: ItemId) {
        current = of(itemId)
    }

    fun clear() = byItem.clear()
}
