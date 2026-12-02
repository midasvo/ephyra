package dev.jdtech.jellyfin.settings.ports

import dev.jdtech.jellyfin.domain.playback.model.AutoPlayNextSetting

/**
 * #969: what the player reads of the user's player settings. Every member is read again on each
 * call; a caller that wants a value for a whole player session reads it once and keeps it. `core`
 * implements it over the saved preferences.
 */
interface PlayerSettings {
    /** The engine to play with: `exoplayer` or `mpv`. */
    val backend: String

    /** Whether playback goes on in the background, with a media notification. */
    val backgroundAudio: Boolean

    /** "Play next episode automatically". */
    val autoPlayNext: AutoPlayNextSetting

    /** Whether the player loads the trickplay images. */
    val trickplay: Boolean

    /** Whether the TV switches the display's refresh rate to the video's frame rate. */
    val matchRefreshRate: Boolean

    /** Whether ExoPlayer direct-plays the Dolby Vision profiles the device says it supports. */
    val directPlayDolbyVision: Boolean
}
