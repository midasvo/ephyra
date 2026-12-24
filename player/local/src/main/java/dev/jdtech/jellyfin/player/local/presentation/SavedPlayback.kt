package dev.jdtech.jellyfin.player.local.presentation

import androidx.lifecycle.SavedStateHandle
import dev.jdtech.jellyfin.application.playback.service.PlayQueue
import dev.jdtech.jellyfin.domain.catalog.model.ItemKind
import dev.jdtech.jellyfin.domain.common.model.ItemId
import dev.jdtech.jellyfin.domain.common.model.MediaSourceId
import dev.jdtech.jellyfin.domain.common.model.asString
import dev.jdtech.jellyfin.domain.common.model.toItemId
import dev.jdtech.jellyfin.player.core.domain.models.PlayerItem

/**
 * CE (#1345): what the player keeps in the saved state for a player restored after a process death:
 * the item that plays next to its position. The position alone was applied to the item the playback
 * began with, also when the playback had moved on to another one.
 */
internal class SavedPlayback(private val state: SavedStateHandle) {
    /**
     * The item that played in the process this view model is restored from, read once, when the
     * view model is made: later the keys name what plays in this one. Null in a view model that is
     * not a restored one, and once the first start has taken it ([start]).
     */
    private var restored: Pair<ItemId, Boolean>? =
        state.get<String>(ITEM)?.let { it.toItemId() to (state[ITEM_IS_EPISODE] ?: false) }

    /** The item that plays and where it is. Called on every progress report and item change. */
    fun save(item: PlayerItem?, positionMs: Long) {
        state[ITEM] = item?.itemId?.asString()
        state[ITEM_IS_EPISODE] = item?.seriesId != null
        state[POSITION] = positionMs
    }

    /**
     * What the player starts with: what was asked, or, for the first start of a restored view
     * model, the item that played when the playback had moved on from the one asked
     * ([PlayQueue.restoredStart]). Only the first start: a later one in the same view model (Play
     * on another item while this player is in picture-in-picture or plays in the background) is the
     * user's, and starts what it asks for.
     */
    fun start(
        itemId: ItemId,
        itemKind: String,
        mediaSourceId: MediaSourceId?,
        startFromBeginning: Boolean,
        shuffle: Boolean,
    ): PlayQueue.StartRequest {
        val asked =
            PlayQueue.StartRequest(
                itemId,
                ItemKind.fromName(itemKind),
                mediaSourceId,
                startFromBeginning,
                shuffle,
            )
        val played = restored
        restored = null
        return PlayQueue.restoredStart(asked, played?.first, played?.second ?: false)
    }

    private companion object {
        const val ITEM = "playingItemId"
        const val ITEM_IS_EPISODE = "playingItemIsEpisode"
        /** The key the view model reads the start position from. */
        const val POSITION = "position"
    }
}
