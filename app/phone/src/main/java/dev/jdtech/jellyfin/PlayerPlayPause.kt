package dev.jdtech.jellyfin

import androidx.media3.ui.PlayerView

/**
 * CE (#1409): while a call has the audio, the player waits: it is set to play and starts when the
 * call is over. media3's button shows Play then, and a press asks to play once more: mpv goes on
 * waiting, ExoPlayer plays over the call. With this it shows Pause, and a press cancels the wait.
 * `PlayerMediaSessions` sets the same for the media notification.
 */
internal fun PlayerView.showPauseWhileWaiting() = setShowPlayButtonIfPlaybackIsSuppressed(false)
