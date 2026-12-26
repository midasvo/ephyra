package dev.jdtech.jellyfin.player.local.engine.mpv

import android.media.AudioManager
import dev.jdtech.jellyfin.player.local.engine.mpv.MpvAudioFocus.Answer
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

/** CE (#1400): when mpv's player asks Android for the audio focus, and what the answer means. */
class MpvAudioFocusTest {
    private var result = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    private var asked = 0
    private var abandoned = 0
    private val focus =
        MpvAudioFocus(
            ask = {
                asked++
                result
            },
            abandon = { abandoned++ },
        )

    @Test
    fun `a focus that is held is not asked for again`() {
        assertEquals(Answer.GRANTED, focus.request(suppressed = false))

        assertEquals(Answer.GRANTED, focus.request(suppressed = false))
        assertEquals(1, asked)
    }

    @Test
    fun `a play while another app has the focus for a short time asks for it back`() {
        focus.request(suppressed = false)

        focus.request(suppressed = true)

        assertEquals(2, asked)
    }

    @Test
    fun `after a loss for good or a refusal the next play asks`() {
        focus.request(suppressed = false)
        focus.onLost()
        result = AudioManager.AUDIOFOCUS_REQUEST_FAILED
        assertEquals(Answer.REFUSED, focus.request(suppressed = false))

        result = AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        assertEquals(Answer.GRANTED, focus.request(suppressed = false))
        assertEquals(3, asked)
    }

    @Test
    fun `only a request that waits is withdrawn, once`() {
        focus.request(suppressed = false)
        assertFalse(focus.cancelWait())
        focus.onLost()

        result = AudioManager.AUDIOFOCUS_REQUEST_DELAYED
        assertEquals(Answer.WAITING, focus.request(suppressed = false))

        assertTrue(focus.cancelWait())
        assertFalse(focus.cancelWait())
        assertEquals(1, abandoned)
    }

    @Test
    fun `a gain after the request was withdrawn counts for nothing`() {
        result = AudioManager.AUDIOFOCUS_REQUEST_DELAYED
        focus.request(suppressed = false)
        focus.cancelWait()

        focus.onGained(suppressed = false)
        focus.request(suppressed = false)

        assertEquals(2, asked)
    }

    @Test
    fun `a gain ends the wait`() {
        result = AudioManager.AUDIOFOCUS_REQUEST_DELAYED
        focus.request(suppressed = false)

        focus.onGained(suppressed = true)

        assertFalse(focus.cancelWait())
        assertEquals(Answer.GRANTED, focus.request(suppressed = false))
        assertEquals(1, asked)
    }
}
