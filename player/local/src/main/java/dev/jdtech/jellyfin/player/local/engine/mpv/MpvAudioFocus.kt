package dev.jdtech.jellyfin.player.local.engine.mpv

/**
 * CE (#1400): remembers whether [MPVPlayer] was given the audio focus, so a file that becomes ready
 * does not start without it. [ask] asks Android for the focus and returns whether it was granted.
 *
 * Every play asks ([request]), also while a file loads: then nothing starts yet, and the file looks
 * at the answer when it is ready ([heldOrRequested]). That is the case when the listener that hears
 * of the play moves to another item, as the answer to the still-watching prompt does.
 */
internal class MpvAudioFocus(private val ask: () -> Boolean) {
    private var held = false

    /** Asks for the focus, also when it is held: a short loss (a notification) keeps it. */
    fun request(): Boolean = ask().also { held = it }

    /** Whether playback may start now: asks only when the focus was refused or lost for good. */
    fun heldOrRequested(): Boolean = held || request()

    /** The focus came back after a short loss, also when a play was refused it meanwhile. */
    fun onGained() {
        held = true
    }

    /** Another app took the focus and keeps it. A short loss suppresses playback instead. */
    fun onLost() {
        held = false
    }
}
