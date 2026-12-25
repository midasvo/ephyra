package dev.jdtech.jellyfin.domain.userdata.model

import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.jupiter.api.Test

/**
 * #898: what the marks, a progress report and a stop write to the local play state. The repository
 * in `data` applies these; `PendingUserDataSyncTest` and `UserDataReportTest` there check the rows.
 */
class PlayStateTest {
    private val unplayed =
        PlayState(played = false, favorite = false, positionTicks = 500L, lastPlayedMillis = null)
    private val playedBefore = unplayed.copy(played = true, lastPlayedMillis = 1_000L)

    @Test
    fun `a played mark sets the date when unknown`() {
        // CE (#633): as the server does for a played mark without a date.
        assertEquals(
            unplayed.copy(played = true, positionTicks = 0L, lastPlayedMillis = 5_000L),
            unplayed.markedPlayed(at = 5_000L),
        )
    }

    @Test
    fun `a played mark takes the time of the mark and clears the position (#1358)`() {
        val state = unplayed.copy(positionTicks = 400L, lastPlayedMillis = 1_000L)
        assertEquals(
            state.copy(played = true, positionTicks = 0L, lastPlayedMillis = 5_000L),
            state.markedPlayed(at = 5_000L),
        )
    }

    @Test
    fun `an unplayed mark takes the time of the mark for the sync (#1358)`() {
        // CE (#635): the sync sees the mark is later than the play it undoes, here or elsewhere.
        val state = playedBefore.copy(positionTicks = 400L, lastPlayedMillis = 1_000L)
        assertEquals(
            // The position goes, as it does on the server for an unplayed mark.
            state.copy(played = false, positionTicks = 0L, lastPlayedMillis = 5_000L),
            state.markedUnplayed(5_000L),
        )
    }

    @Test
    fun `a mark is never dated before the state it is made over (#1358)`() {
        // A phone whose clock is behind the server's: the row has the server's later date.
        val state = playedBefore.copy(lastPlayedMillis = 9_000L)
        assertEquals(9_000L, state.markedUnplayed(5_000L).lastPlayedMillis)
        assertEquals(9_000L, state.markedPlayed(at = 5_000L).lastPlayedMillis)
    }

    @Test
    fun `after a played mark that reached the server the date is the one it had (#1358)`() {
        // The server keeps its own date for a played mark; the row says the same.
        val before = unplayed.copy(positionTicks = 400L, lastPlayedMillis = 1_000L)
        val marked = before.markedPlayed(at = 5_000L)
        assertEquals(
            marked.copy(lastPlayedMillis = 1_000L),
            marked.afterPlayedReport(reached = true, before = before, marked = marked),
        )
    }

    @Test
    fun `after a played mark nothing is written when it stays for the sync or has no old date`() {
        val before = unplayed.copy(lastPlayedMillis = 1_000L)
        val marked = before.markedPlayed(at = 5_000L)
        // Not sent: the mark's time is what the sync compares.
        assertNull(marked.afterPlayedReport(reached = false, before = before, marked = marked))
        // No date before the mark: the server set its own, about now.
        val dateless = unplayed.markedPlayed(at = 5_000L)
        assertNull(dateless.afterPlayedReport(reached = true, before = unplayed, marked = dateless))
        // The row changed since the mark (a play started): its date is that change's.
        val playing = marked.progressed(positionTicks = 9L, at = 6_000L)
        assertNull(playing.afterPlayedReport(reached = true, before = before, marked = marked))
        // Nothing was written for an item without a row.
        assertNull(marked.afterPlayedReport(reached = true, before = null, marked = null))
    }

    @Test
    fun `an unplayed mark without a date gets the time of the mark`() {
        // Or it would always count as older than the server's play.
        val state = unplayed.copy(played = true)
        assertEquals(
            state.copy(played = false, positionTicks = 0L, lastPlayedMillis = 5_000L),
            state.markedUnplayed(markedAt = 5_000L),
        )
    }

    @Test
    fun `after an unplayed mark that reached the server the date is cleared`() {
        val marked = playedBefore.markedUnplayed(5_000L)
        assertEquals(
            marked.copy(lastPlayedMillis = null),
            marked.afterUnplayedReport(reached = true),
        )
    }

    @Test
    fun `after an unplayed mark that did not reach the server nothing is written`() {
        assertNull(playedBefore.markedUnplayed(5_000L).afterUnplayedReport(reached = false))
    }

    @Test
    fun `a favourite changes nothing else`() {
        assertEquals(playedBefore.copy(favorite = true), playedBefore.withFavorite(true))
        assertEquals(playedBefore, playedBefore.withFavorite(true).withFavorite(false))
    }

    @Test
    fun `a progress report sets the position and the date, and leaves played alone`() {
        assertEquals(
            playedBefore.copy(positionTicks = 9_000L, lastPlayedMillis = 7_000L),
            playedBefore.progressed(positionTicks = 9_000L, at = 7_000L),
        )
    }

    @Test
    fun `a stop sets the position and the date`() {
        assertEquals(
            playedBefore.copy(positionTicks = 9_000L, lastPlayedMillis = 7_000L),
            playedBefore.stopped(PlayStop(positionTicks = 9_000L, played = null), at = 7_000L),
        )
    }

    @Test
    fun `a stop that plays the item to the end marks it played`() {
        assertEquals(
            unplayed.copy(played = true, positionTicks = 0L, lastPlayedMillis = 7_000L),
            unplayed.stopped(PlayStop(positionTicks = 0L, played = true), at = 7_000L),
        )
    }

    @Test
    fun `a stop without a played flag keeps the one there is`() {
        val stop = PlayStop(positionTicks = 0L, played = null)
        assertEquals(true, playedBefore.stopped(stop, at = 7_000L).played)
        assertEquals(false, unplayed.stopped(stop, at = 7_000L).played)
    }
}
