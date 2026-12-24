package dev.jdtech.jellyfin.player.local.presentation

import androidx.lifecycle.SavedStateHandle
import dev.jdtech.jellyfin.application.playback.service.PlayQueue
import dev.jdtech.jellyfin.domain.catalog.model.ItemKind
import dev.jdtech.jellyfin.domain.common.model.ItemId
import dev.jdtech.jellyfin.domain.common.model.MediaSourceId
import dev.jdtech.jellyfin.domain.common.model.toItemId
import dev.jdtech.jellyfin.player.core.domain.models.PlayerItem

/**
 * CE (#1345): what the player keeps in the saved state for a player restored after a process death:
 * the item that plays next to its position. The position alone was applied to the item the playback
 * began with, also when the playback had moved on to another one.
 */
internal class SavedPlayback(private val state: SavedStateHandle) {
    /** The item that plays and where it is. Called on every progress report and item change. */
    fun save(item: PlayerItem?, positionMs: Long) {
        state[ITEM] = item?.itemId?.asString()
        state[ITEM_IS_EPISODE] = item?.seriesId != null
        state[POSITION] = positionMs
    }

    /**
     * What the player starts with: what was asked, or the item that played when a restored player
     * had moved on from it ([PlayQueue.restoredStart]).
     */
    fun start(
        itemId: ItemId,
        itemKind: String,
        mediaSourceId: MediaSourceId?,
        startFromBeginning: Boolean,
    ): PlayQueue.StartRequest =
        PlayQueue.restoredStart(
            PlayQueue.StartRequest(
                itemId,
                ItemKind.fromName(itemKind),
                mediaSourceId,
                startFromBeginning,
            ),
            playingId = state.get<String>(ITEM)?.toItemId(),
            playingIsEpisode = state[ITEM_IS_EPISODE] ?: false,
        )

    private companion object {
        const val ITEM = "playingItemId"
        const val ITEM_IS_EPISODE = "playingItemIsEpisode"
        /** The key the view model reads the start position from. */
        const val POSITION = "position"
    }
}
