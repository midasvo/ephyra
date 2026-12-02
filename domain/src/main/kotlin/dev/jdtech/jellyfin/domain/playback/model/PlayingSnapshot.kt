package dev.jdtech.jellyfin.domain.playback.model

import dev.jdtech.jellyfin.models.ItemId
import kotlinx.coroutines.Job

/**
 * The item the server was told is playing, with the last known position and duration. Used to
 * report playback stopped for the item being left when the player's `onMediaItemTransition` fires,
 * which covers every item change (auto-advance, next/previous buttons, gestures, media-session and
 * remote controls, the outro "Next episode" button) on both backends.
 *
 * `null` before the first transition, after the player is released, and after the still-watching
 * prompt already reported the finished item (so the transition that follows does not report it
 * again).
 *
 * [startJob] is the item's playback start report, `null` until it is sent. [durationMs] is `null`
 * until the player knows it, and until then [positionMs] is the position playback was asked to
 * start at (#461).
 */
data class PlayingSnapshot(
    val itemId: ItemId,
    val positionMs: Long,
    val durationMs: Long?,
    val startJob: Job? = null,
    /** CE (#616): left from its closing outro, so the stop reports it as played to the end. */
    val finished: Boolean = false,
)
