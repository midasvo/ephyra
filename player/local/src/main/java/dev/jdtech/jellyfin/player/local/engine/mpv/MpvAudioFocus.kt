package dev.jdtech.jellyfin.player.local.engine.mpv

import android.media.AudioManager

/**
 * CE (#1400): what Android last answered [MPVPlayer]'s request for the audio focus. [ask] sends the
 * request and returns AudioManager's result; [abandon] withdraws it.
 *
 * Every play asks, also while a file loads: then nothing starts yet, and the file asks again when
 * it is ready. That is the case when the listener that hears of the play moves to another item, as
 * the answer to the still-watching prompt does.
 */
internal class MpvAudioFocus(private val ask: () -> Int, private val abandon: () -> Unit) {
    enum class Answer {
        GRANTED,
        /** Another app holds the focus for now (a call). Android sends the gain after it. */
        WAITING,
        REFUSED,
    }

    private var answer = Answer.REFUSED

    /**
     * Asks, unless the focus is held: each item's end pauses the player, and Android 15 can refuse
     * a request from the background. [suppressed] is whether another app has the focus for a short
     * time; then a play asks for it back.
     */
    fun request(suppressed: Boolean): Answer {
        if (answer == Answer.GRANTED && !suppressed) return answer
        answer =
            when (ask()) {
                AudioManager.AUDIOFOCUS_REQUEST_GRANTED -> Answer.GRANTED
                AudioManager.AUDIOFOCUS_REQUEST_DELAYED -> Answer.WAITING
                else -> Answer.REFUSED
            }
        return answer
    }

    /** Withdraws a request that waits, so no gain comes for it. Returns whether one waited. */
    fun cancelWait(): Boolean {
        if (answer != Answer.WAITING) return false
        abandon()
        answer = Answer.REFUSED
        return true
    }

    /**
     * The focus came, or came back after a short loss ([suppressed]). A gain that was on its way
     * when its request was withdrawn counts for nothing.
     */
    fun onGained(suppressed: Boolean) {
        if (answer == Answer.WAITING || suppressed) answer = Answer.GRANTED
    }

    /** Another app took the focus and keeps it. A short loss suppresses playback instead. */
    fun onLost() {
        answer = Answer.REFUSED
    }
}
