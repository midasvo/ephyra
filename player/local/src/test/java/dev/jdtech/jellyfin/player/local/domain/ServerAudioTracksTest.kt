package dev.jdtech.jellyfin.player.local.domain

import dev.jdtech.jellyfin.domain.playback.rule.StoredChoice
import dev.jdtech.jellyfin.domain.playback.rule.TrackCandidate
import dev.jdtech.jellyfin.domain.playback.rule.matchSeriesTrack
import dev.jdtech.jellyfin.domain.playback.rule.seriesTrackChoice
import dev.jdtech.jellyfin.models.MediaStream
import dev.jdtech.jellyfin.models.MediaStreamType
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.jupiter.api.Test

/** CE (#580, #596): the server's audio streams of a file, and a remembered choice among them. */
class ServerAudioTracksTest {

    private fun track(language: String?, title: String? = null) = TrackCandidate(language, title)

    private fun stream(
        index: Int?,
        language: String,
        title: String = "",
        type: MediaStreamType = MediaStreamType.AUDIO,
        external: Boolean = false,
    ) =
        MediaStream(
            title = title,
            displayTitle = null,
            language = language,
            type = type,
            codec = "aac",
            profile = null,
            isExternal = external,
            path = null,
            channelLayout = null,
            videoRangeType = null,
            height = null,
            width = null,
            videoDoViTitle = null,
            index = index,
        )

    @Test
    fun `a choice gives the server's index of the audio stream`() {
        val streams =
            listOf(
                stream(0, "", type = MediaStreamType.VIDEO),
                stream(1, "eng", "English"),
                stream(2, "eng", "Commentary"),
                stream(3, "nld", "Nederlands"),
                stream(4, "nld", type = MediaStreamType.SUBTITLE),
            )
        // The position is among the audio streams of the language, not among all streams.
        assertEquals(3, audioStreamIndex(StoredChoice("dut", "Gone", 0), streams))
        assertEquals(2, audioStreamIndex(StoredChoice("en", "commentary", 0), streams))
        assertEquals(2, audioStreamIndex(StoredChoice("eng", null, 1), streams))
        assertNull(audioStreamIndex(StoredChoice("jpn", null, 0), streams))
    }

    @Test
    fun `the audio dialog of a transcode lists the file's own audio streams in order`() {
        val streams =
            listOf(
                stream(0, "", type = MediaStreamType.VIDEO),
                stream(1, "eng", "English"),
                stream(2, "nld", external = true),
                stream(null, "deu"),
                stream(3, "nld", ""),
                stream(4, "nld", type = MediaStreamType.SUBTITLE),
            )
        val tracks = serverAudioTracks(streams)
        assertEquals(listOf(1, 3), tracks.map { it.index })
        assertEquals(listOf("English", null), tracks.map { it.title })
        assertEquals(listOf("eng", "nld"), tracks.map { it.language })
    }

    @Test
    fun `a pick made in the audio dialog of a transcode is found among the player's tracks`() {
        // #596: the server says "nld", ExoPlayer "nl", mpv "dut".
        val server =
            serverAudioTracks(listOf(stream(1, "eng", "English"), stream(2, "nld", "Dutch")))
        val pick = seriesTrackChoice(server.map { TrackCandidate(it.language, it.title) }, 1)!!
        assertEquals(
            1,
            matchSeriesTrack(pick, listOf(track("en", "English"), track("nl", "Dutch"))),
        )
        assertEquals(1, matchSeriesTrack(pick, listOf(track("eng"), track("dut"))))
    }

    @Test
    fun `external audio and streams without an index are not requested`() {
        val streams =
            listOf(stream(1, "eng"), stream(2, "nld", external = true), stream(null, "deu"))
        assertNull(audioStreamIndex(StoredChoice("nld", null, 0), streams))
        assertNull(audioStreamIndex(StoredChoice("deu", null, 0), streams))
        assertEquals(1, audioStreamIndex(StoredChoice("eng", null, 0), streams))
    }
}
