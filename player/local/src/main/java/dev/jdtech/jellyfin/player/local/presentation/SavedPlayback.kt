package dev.jdtech.jellyfin.player.local.presentation

import androidx.lifecycle.SavedStateHandle
import dev.jdtech.jellyfin.application.playback.service.PlayQueue
import dev.jdtech.jellyfin.domain.catalog.model.ItemKind
import dev.jdtech.jellyfin.domain.common.model.ItemId
import dev.jdtech.jellyfin.domain.common.model.MediaSourceId
import dev.jdtech.jellyfin.domain.common.model.asString
import dev.jdtech.jellyfin.domain.common.model.toItemId
import dev.jdtech.jellyfin.domain.common.model.toMediaSourceId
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
     * not a restored one, and once a playback has begun in this one ([save], [onItem]).
     */
    private var restored: Played? =
        state.get<String>(ITEM)?.let {
            Played(
                it.toItemId(),
                isEpisode = state[ITEM_IS_EPISODE] ?: false,
                sourceId = state.get<String>(ITEM_SOURCE)?.toMediaSourceId(),
            )
        }

    private class Played(val itemId: ItemId, val isEpisode: Boolean, val sourceId: MediaSourceId?)

    /** The item the first start of this view model asked for: a retry asks for it again. */
    private var askedFirst: ItemId? = null

    /**
     * The item that plays and where it is. Called on every progress report. Nothing is saved while
     * no item is loaded (the TV player reports on a timer, also before a start has succeeded): what
     * is saved then is still what a retry of the start needs.
     */
    fun save(item: PlayerItem?, positionMs: Long) {
        if (item == null) return
        restored = null
        state[ITEM] = item.itemId.asString()
        state[ITEM_IS_EPISODE] = item.seriesId != null
        state[ITEM_SOURCE] = item.mediaSourceId.asString()
        state[POSITION] = positionMs
    }

    /**
     * The player is on [item]. When that is another item than the one saved, the saved position was
     * the other one's: this one is saved without a position, which a restore reads as "where the
     * server says it resumes". The player's own position is not asked here: mpv still gives the
     * position of the item it left when it says it is on the next one.
     */
    fun onItem(item: PlayerItem?) {
        if (item == null) return
        if (item.itemId.asString() != state.get<String>(ITEM)) save(item, 0L) else restored = null
    }

    /**
     * What the player starts with: what was asked, or, in a restored view model in which nothing
     * has played yet, the item that played when the playback had moved on from the one asked
     * ([PlayQueue.restoredStart]). A start that failed and is tried again asks for the same item
     * and is still the restored one. A start that asks for another item than the first one did is
     * the user's (Play on another item, also before the restored playback has begun) and starts
     * what it asks for, as does every start in a view model that plays.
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
        if (itemId != (askedFirst ?: itemId)) restored = null
        askedFirst = askedFirst ?: itemId
        val played = restored
        return PlayQueue.restoredStart(
            asked,
            played?.itemId,
            played?.isEpisode ?: false,
            played?.sourceId,
        )
    }

    private companion object {
        const val ITEM = "playingItemId"
        const val ITEM_IS_EPISODE = "playingItemIsEpisode"
        const val ITEM_SOURCE = "playingItemSourceId"
        /** The key the view model reads the start position from. */
        const val POSITION = "position"
    }
}
