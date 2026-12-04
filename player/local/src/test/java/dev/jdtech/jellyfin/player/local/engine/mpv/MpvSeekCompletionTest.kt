package dev.jdtech.jellyfin.player.local.engine.mpv

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class MpvSeekCompletionTest {
    private val completion = MpvSeekCompletion(timeoutMs = 100L)

    @Test
    fun `explicit seek while a correction is pending replaces its deadline and retry target`() {
        completion.awaitRestart(10L)
        assertTrue(completion.supersede(80L, 45_000L))
        assertFalse(completion.timedOut(110L))
        assertTrue(completion.timedOut(180L))
        completion.clear()
        assertEquals(45_000L, completion.retryPositionMs(378_542L))
    }

    @Test
    fun `ordinary explicit seek does not acquire a correction deadline or retry override`() {
        assertFalse(completion.supersede(80L, 45_000L))
        assertFalse(completion.timedOut(180L))
        assertEquals(378_542L, completion.retryPositionMs(378_542L))
    }

    @Test
    fun `missing restart expires once even without playback position updates`() {
        completion.awaitRestart(10L)
        assertFalse(completion.timedOut(109L))
        assertTrue(completion.timedOut(110L))
        assertFalse(completion.timedOut(200L))
    }

    @Test
    fun `completed restart cancels recovery`() {
        completion.awaitRestart(10L)
        completion.clear()
        assertFalse(completion.timedOut(200L))
    }

    @Test
    fun `a replacement load gets its own deadline`() {
        completion.awaitRestart(10L)
        completion.clear()
        completion.awaitRestart(80L)
        assertFalse(completion.timedOut(110L))
        assertTrue(completion.timedOut(180L))
    }

    @Test
    fun `a load without corrective seek does not expire`() {
        assertFalse(completion.timedOut(200L))
    }

    @Test
    fun `retry after a rejected correction opens at zero instead of the retained start`() {
        completion.awaitRestart(10L)
        assertTrue(completion.timedOut(110L))
        // failPlayback clears the pending callback while keeping the actual playback position.
        completion.clear()
        assertEquals(0L, completion.retryPositionMs(378_542L))
    }

    @Test
    fun `ordinary retry keeps its position and a new load forgets the correction failure`() {
        assertEquals(120_000L, completion.retryPositionMs(120_000L))
        completion.awaitRestart(10L)
        assertTrue(completion.timedOut(110L))
        completion.newLoad()
        assertEquals(120_000L, completion.retryPositionMs(120_000L))
    }

    @Test
    fun `a completed correction does not change a later retry position`() {
        completion.awaitRestart(10L)
        completion.clear()
        assertFalse(completion.timedOut(110L))
        assertEquals(30_000L, completion.retryPositionMs(30_000L))
    }
}
