package dev.jdtech.jellyfin.player.local.mapping

import androidx.media3.common.C
import androidx.media3.common.Format
import dev.jdtech.jellyfin.application.playback.service.TrackKind
import dev.jdtech.jellyfin.domain.playback.rule.TrackCandidate

/**
 * CE (#596): what a track dialog lists: the [names] of the tracks in order, and the position of the
 * one that plays, -1 when the track type is off.
 */
data class TrackChoices(val names: List<String>, val selected: Int)

/** media3's track type of [TrackKind] (#970, step 16). */
val TrackKind.trackType: @C.TrackType Int
    get() =
        when (this) {
            TrackKind.AUDIO -> C.TRACK_TYPE_AUDIO
            TrackKind.SUBTITLE -> C.TRACK_TYPE_TEXT
        }

/** The kind of media3's [trackType], or null for a type the track choice does not keep. */
fun trackKindOf(trackType: @C.TrackType Int): TrackKind? =
    when (trackType) {
        C.TRACK_TYPE_AUDIO -> TrackKind.AUDIO
        C.TRACK_TYPE_TEXT -> TrackKind.SUBTITLE
        else -> null
    }

/** A track as the track choice sees it: its language, its title and the file's flags (#1444). */
fun Format.toTrackCandidate(): TrackCandidate =
    TrackCandidate(
        language = language,
        title = label,
        forced = selectionFlags and C.SELECTION_FLAG_FORCED != 0,
        default = selectionFlags and C.SELECTION_FLAG_DEFAULT != 0,
    )
