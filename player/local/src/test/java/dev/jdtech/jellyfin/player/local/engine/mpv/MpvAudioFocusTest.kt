package dev.jdtech.jellyfin.player.local.engine.mpv

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

/** CE (#1400): a file that becomes ready starts only with the audio focus. */
class MpvAudioFocusTest {
    private var granted = true
    private var asked = 0
    private val focus = MpvAudioFocus {
        asked++
        granted
    }

    @Test
    fun `a file that is ready does not ask again for a focus that is held`() {
        assertTrue(focus.request())

        assertTrue(focus.heldOrRequested())
        assertEquals(1, asked)
    }

    @Test
    fun `after a loss for good the next file asks before it starts`() {
        focus.request()
        focus.onLost()

        assertTrue(focus.heldOrRequested())
        assertEquals(2, asked)
    }

    @Test
    fun `a file does not start when the focus is refused, and the next one asks again`() {
        focus.request()
        focus.onLost()
        granted = false

        assertFalse(focus.heldOrRequested())

        granted = true
        assertTrue(focus.heldOrRequested())
        assertEquals(3, asked)
    }

    @Test
    fun `a play asks also when the focus is held, and a refusal counts`() {
        focus.request()
        granted = false

        assertFalse(focus.request())
        assertFalse(focus.heldOrRequested())
        assertEquals(3, asked)
    }
}
