package dev.jdtech.jellyfin.player.local.engine.mpv

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class MpvSeekCompletionTest {
    private val completion = MpvSeekCompletion<Any>(timeoutMs = 100L)
    private val item = Any()

    @Test
    fun `retry finds the corrective item after an earlier entry was inserted`() {
        val target = Any()
        completion.awaitRestart(10L, target)
        assertTrue(completion.timedOut(110L))
        completion.clear()
        assertEquals(2, completion.retryIndex(listOf(Any(), Any(), target), standardIndex = 1))
        assertEquals(0L, completion.retryPositionMs(378_542L))
    }

    @Test
    fun `retry finds the corrective item after an earlier entry was removed`() {
        val target = Any()
        completion.awaitRestart(10L, target)
        assertTrue(completion.supersede(20L, 45_000L))
        assertTrue(completion.timedOut(120L))
        assertEquals(0, completion.retryIndex(listOf(target, Any()), standardIndex = 1))
        assertEquals(45_000L, completion.retryPositionMs(378_542L))
    }

    @Test
    fun `a removed corrective item cannot lend its retry position to another entry`() {
        completion.awaitRestart(10L, Any())
        assertTrue(completion.timedOut(110L))
        assertNull(completion.retryIndex(listOf(Any(), Any()), standardIndex = 1))
        completion.newLoad()
        assertEquals(378_542L, completion.retryPositionMs(378_542L))
    }

    @Test
    fun `ordinary recovery keeps its existing index`() {
        assertEquals(1, completion.retryIndex(listOf(Any(), Any()), standardIndex = 1))
        assertNull(completion.retryIndex(listOf(Any(), Any()), standardIndex = null))
    }

    @Test
    fun `explicit seek after correction failure changes its position without losing its item`() {
        val target = Any()
        completion.awaitRestart(10L, target)
        assertTrue(completion.timedOut(110L))
        completion.overrideRetryPosition(90_000L)
        assertEquals(2, completion.retryIndex(listOf(Any(), Any(), target), standardIndex = 1))
        assertEquals(90_000L, completion.retryPositionMs(378_542L))
    }

    @Test
    fun `explicit seek while a correction is pending replaces its deadline and retry target`() {
        completion.awaitRestart(10L, item)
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
        completion.awaitRestart(10L, item)
        assertFalse(completion.timedOut(109L))
        assertTrue(completion.timedOut(110L))
        assertFalse(completion.timedOut(200L))
    }

    @Test
    fun `completed restart cancels recovery`() {
        completion.awaitRestart(10L, item)
        completion.clear()
        assertFalse(completion.timedOut(200L))
    }

    @Test
    fun `a replacement load gets its own deadline`() {
        completion.awaitRestart(10L, item)
        completion.clear()
        completion.awaitRestart(80L, item)
        assertFalse(completion.timedOut(110L))
        assertTrue(completion.timedOut(180L))
    }

    @Test
    fun `a load without corrective seek does not expire`() {
        assertFalse(completion.timedOut(200L))
    }

    @Test
    fun `retry after a rejected correction opens at zero instead of the retained start`() {
        completion.awaitRestart(10L, item)
        assertTrue(completion.timedOut(110L))
        // failPlayback clears the pending callback while keeping the actual playback position.
        completion.clear()
        assertEquals(0L, completion.retryPositionMs(378_542L))
    }

    @Test
    fun `ordinary retry keeps its position and a new load forgets the correction failure`() {
        assertEquals(120_000L, completion.retryPositionMs(120_000L))
        completion.awaitRestart(10L, item)
        assertTrue(completion.timedOut(110L))
        completion.newLoad()
        assertEquals(120_000L, completion.retryPositionMs(120_000L))
    }

    @Test
    fun `a completed correction does not change a later retry position`() {
        completion.awaitRestart(10L, item)
        completion.clear()
        assertFalse(completion.timedOut(110L))
        assertEquals(30_000L, completion.retryPositionMs(30_000L))
    }
}
