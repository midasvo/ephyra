package dev.jdtech.jellyfin.player.cast

import dev.jdtech.jellyfin.player.cast.models.CastMediaItem
import dev.jdtech.jellyfin.player.core.domain.models.Track

/** Audio rollback baseline shared only by superseded preparations that have not sent a LOAD. */
internal class CastAudioPreparation {
    private var before: CastMediaItem? = null

    fun begin(current: CastMediaItem): List<Track> {
        if (before?.item?.itemId != current.item.itemId) before = current
        return checkNotNull(before).audioTracks.toList()
    }

    fun rollback(latest: CastMediaItem, tracks: List<Track>): CastMediaItem {
        clear()
        return if (latest.audioTracks == tracks) latest else latest.copy(audioTracks = tracks)
    }

    fun clear() {
        before = null
    }
}
