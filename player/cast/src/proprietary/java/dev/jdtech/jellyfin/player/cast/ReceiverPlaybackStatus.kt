package dev.jdtech.jellyfin.player.cast

import com.google.android.gms.cast.MediaStatus
import com.google.android.gms.cast.framework.media.RemoteMediaClient
import dev.jdtech.jellyfin.player.cast.models.CastPlaybackStatus

/** The receiver's player state, and why it is idle, as the app's own status. */
internal fun RemoteMediaClient.playbackStatus(): CastPlaybackStatus =
    when (playerState) {
        MediaStatus.PLAYER_STATE_BUFFERING,
        MediaStatus.PLAYER_STATE_LOADING -> CastPlaybackStatus.BUFFERING
        MediaStatus.PLAYER_STATE_PLAYING -> CastPlaybackStatus.PLAYING
        MediaStatus.PLAYER_STATE_PAUSED -> CastPlaybackStatus.PAUSED
        MediaStatus.PLAYER_STATE_IDLE ->
            when (idleReason) {
                MediaStatus.IDLE_REASON_FINISHED -> CastPlaybackStatus.ENDED
                MediaStatus.IDLE_REASON_ERROR -> CastPlaybackStatus.ERROR
                else -> CastPlaybackStatus.IDLE
            }
        else -> CastPlaybackStatus.IDLE
    }
