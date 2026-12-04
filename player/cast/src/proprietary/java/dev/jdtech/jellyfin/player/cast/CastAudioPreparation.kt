package dev.jdtech.jellyfin.player.cast

import dev.jdtech.jellyfin.player.cast.models.CastMediaItem

/** Audio rollback baseline shared only by superseded preparations that have not sent a LOAD. */
internal class CastAudioPreparation {
    private var before: CastMediaItem? = null

    fun begin(current: CastMediaItem) {
        if (before?.item?.itemId != current.item.itemId) before = current
    }

    fun rollback(fallback: CastMediaItem): CastMediaItem {
        val original = before?.takeIf { it.item.itemId == fallback.item.itemId }
        clear()
        return if (original == null || original.audioTracks == fallback.audioTracks) fallback
        else fallback.copy(audioTracks = original.audioTracks)
    }

    fun clear() {
        before = null
    }
}
