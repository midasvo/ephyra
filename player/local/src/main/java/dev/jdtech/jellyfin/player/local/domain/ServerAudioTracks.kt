package dev.jdtech.jellyfin.player.local.domain

import dev.jdtech.jellyfin.domain.playback.rule.StoredChoice
import dev.jdtech.jellyfin.domain.playback.rule.TrackCandidate
import dev.jdtech.jellyfin.domain.playback.rule.matchSeriesTrack
import dev.jdtech.jellyfin.models.MediaStream
import dev.jdtech.jellyfin.models.MediaStreamType
import dev.jdtech.jellyfin.player.core.domain.models.ServerAudioTrack

/**
 * CE (#580): the server's index of the audio stream in [streams] that [choice] names, or null when
 * none matches. A transcode carries one audio track, so the choice has to go to the server with the
 * request; the player cannot select it afterwards. External audio is left out: the server's
 * transcode is of the file's own streams.
 */
fun audioStreamIndex(choice: StoredChoice, streams: List<MediaStream>): Int? {
    val audio = serverAudioTracks(streams)
    val match = matchSeriesTrack(choice, audio.map { TrackCandidate(it.language, it.title) })
    return match?.let { audio[it].index }
}

/**
 * CE (#596): the audio streams in [streams] a transcode can carry, in the file's order, as the
 * audio dialog lists them while the server transcodes. External audio is left out, as in
 * [audioStreamIndex].
 */
fun serverAudioTracks(streams: List<MediaStream>): List<ServerAudioTrack> =
    streams
        .filter { it.type == MediaStreamType.AUDIO && !it.isExternal }
        .mapNotNull { stream ->
            ServerAudioTrack(
                index = stream.index ?: return@mapNotNull null,
                title = stream.title.trim().ifEmpty { null },
                language = stream.language.trim().ifEmpty { null },
                codec = stream.codec.trim().ifEmpty { null },
                channels = stream.channels,
            )
        }
