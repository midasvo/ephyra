package dev.jdtech.jellyfin.player.local.engine.mpv

import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

class MpvSeekCompletionTest {
    private val completion = MpvSeekCompletion(timeoutMs = 100L)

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
}
