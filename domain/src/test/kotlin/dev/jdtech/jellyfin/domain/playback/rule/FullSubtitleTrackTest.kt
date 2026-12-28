package dev.jdtech.jellyfin.domain.playback.rule

import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.jupiter.api.Test

/** #1444 (ADR 0006): the full subtitle track before "Signs & Songs" and commentary. */
class FullSubtitleTrackTest {

    private fun track(
        language: String?,
        title: String? = null,
        forced: Boolean = false,
        default: Boolean = false,
    ) = TrackCandidate(language, title, forced, default)

    private fun content(title: String?, forced: Boolean = false) =
        subtitleContent(track("eng", title, forced))

    @Test
    fun `the full track starts before a default Signs and Songs track`() {
        val tracks =
            listOf(track("eng", "Signs & Songs", default = true), track("eng", "Full Subtitles"))

        assertEquals(1, fullSubtitleTrack(tracks, "eng"))
    }

    @Test
    fun `the full track starts before a Signs and Songs track that is first in the file`() {
        val tracks = listOf(track("eng", "Signs/Songs"), track("eng", "Dialogue"), track("jpn"))

        assertEquals(1, fullSubtitleTrack(tracks, "en"), "the setting's code is not the file's")
    }

    @Test
    fun `a track that is flagged default and forced is still partial`() {
        val tracks = listOf(track("eng", forced = true, default = true), track("eng"))

        assertEquals(1, fullSubtitleTrack(tracks, "eng"))
    }

    @Test
    fun `among the full tracks the default one starts, else the first`() {
        val partial = track("eng", "Signs")
        val first = track("eng", "English")
        val second = track("eng", "English (SDH)")

        assertEquals(1, fullSubtitleTrack(listOf(partial, first, second), "eng"))
        assertEquals(
            2,
            fullSubtitleTrack(listOf(partial, first, second.copy(default = true)), "eng"),
        )
    }

    @Test
    fun `the full track starts before commentary`() {
        val tracks = listOf(track("eng", "Director's Commentary"), track("eng"))

        assertEquals(1, fullSubtitleTrack(tracks, "eng"))
    }

    @Test
    fun `with only commentary and a partial track the partial one starts`() {
        val tracks = listOf(track("eng", "Commentary", default = true), track("eng", "Forced"))

        assertEquals(1, fullSubtitleTrack(tracks, "eng"))
    }

    @Test
    fun `tracks of one kind are left to the engine`() {
        assertNull(fullSubtitleTrack(listOf(track("eng"), track("eng", "SDH")), "eng"))
        assertNull(fullSubtitleTrack(listOf(track("eng", "Signs & Songs")), "eng"), "the only one")
        assertNull(
            fullSubtitleTrack(listOf(track("eng", "Signs"), track("eng", "Songs")), "eng"),
            "no full track to start",
        )
    }

    @Test
    fun `only the preferred language counts`() {
        val tracks =
            listOf(track("eng", "Signs & Songs"), track("jpn", "Full"), track(null, "Full"))

        assertNull(fullSubtitleTrack(tracks, "eng"), "the full tracks are in other languages")
        assertNull(fullSubtitleTrack(tracks, "ger"), "no track in the language")
    }

    @Test
    fun `a language media3 reports under its macrolanguage is the preferred one`() {
        fun tracks(language: String) =
            listOf(track(language, "Signs & Songs", default = true), track(language, "Full"))

        assertEquals(1, fullSubtitleTrack(tracks("hbs-hrv"), "hrv"), "Croatian, on ExoPlayer")
        assertEquals(1, fullSubtitleTrack(tracks("hrv"), "hbs-hrv"), "mpv's files")
        assertEquals(1, fullSubtitleTrack(tracks("no-nob"), "nob"))
        assertEquals(1, fullSubtitleTrack(tracks("ms-ind"), "ind"))
        assertEquals(1, fullSubtitleTrack(tracks("pt-BR"), "por"), "a region is no language")
        assertNull(fullSubtitleTrack(tracks("hbs-srp"), "hrv"), "Serbian is not Croatian")
        assertNull(fullSubtitleTrack(tracks("pt-BR"), "bre"), "nor is Brazil Breton")
    }

    @Test
    fun `without a preferred language the engine chooses`() {
        val tracks = listOf(track("eng", "Signs & Songs"), track("eng", "Full"))

        assertNull(fullSubtitleTrack(tracks, null))
        assertNull(fullSubtitleTrack(tracks, ""))
    }

    @Test
    fun `titles of partial tracks`() {
        for (title in
            listOf(
                "Signs & Songs",
                "Signs&Songs",
                "signs/songs",
                "Signs and Songs [Group]",
                "English (Signs)",
                "Songs",
                "S&S",
                "English S & S",
                "Forced",
            )) {
            assertEquals(SubtitleContent.PARTIAL, content(title), title)
        }
    }

    @Test
    fun `titles of full tracks`() {
        for (title in
            listOf(
                null,
                "",
                "English",
                "Full Subtitles",
                "Full Subtitles + Songs",
                "Dialogue + Signs/Songs",
                "Designs",
                "Songbook",
                "Unforced",
                "SDH",
                "BS&S",
                "English + Karaoke",
            )) {
            assertEquals(SubtitleContent.FULL, content(title), title.toString())
        }
    }

    @Test
    fun `the forced flag makes a track partial whatever its title`() {
        assertEquals(SubtitleContent.PARTIAL, content("English", forced = true))
        assertEquals(SubtitleContent.PARTIAL, content("Full", forced = true))
    }

    @Test
    fun `commentary is its own kind, also when forced or full by name`() {
        assertEquals(SubtitleContent.COMMENTARY, content("Commentary"))
        assertEquals(SubtitleContent.COMMENTARY, content("Full Commentary", forced = true))
        assertEquals(SubtitleContent.COMMENTARY, content("Cast commentaries"))
    }
}
