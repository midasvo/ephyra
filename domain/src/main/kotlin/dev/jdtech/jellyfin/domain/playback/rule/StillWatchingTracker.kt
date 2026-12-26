package dev.jdtech.jellyfin.domain.playback.rule

/**
 * Decides when an "Are you still watching?" prompt should fire.
 *
 * Two independent triggers:
 * - [autoAdvanceThreshold]: N consecutive episodes auto-played without a user touch
 * - [inactivityThresholdMs]: M milliseconds of wall-clock time since the last user touch
 *
 * Either threshold trips the prompt. A value of [OFF] for either disables that axis.
 *
 * Pure: no Android, no media3, no coroutines. Drives off whatever wall-clock the caller passes in
 * so tests can advance it manually.
 */
class StillWatchingTracker(val autoAdvanceThreshold: Int, val inactivityThresholdMs: Long) {
    private var autoAdvanceCount: Int = 0
    private var lastInteractionAtMs: Long = 0L

    /**
     * CE (#1381): the item the prompt last came up for, until the user confirms the prompt or seeks
     * back in the item, another item plays, or the item's next end has gone on without asking.
     */
    private var askedItemId: String? = null

    /** The furthest position seen in [askedItemId], from where the prompt came up. */
    private var askedUpToMs: Long = 0L

    /**
     * CE (#1400): the item the prompt last came up for. Unlike [askedItemId] a seek back in the
     * item keeps it; only a move to another item clears it.
     */
    private var promptItemId: String? = null

    /** Reset internal counters. Call when a fresh playback session starts. */
    fun reset(nowMs: Long) {
        forgetAsked()
        promptItemId = null
        autoAdvanceCount = 0
        lastInteractionAtMs = nowMs
    }

    /** Reset counters to "the user is here" — call on every touch, seek, pause, etc. */
    fun onUserInteraction(nowMs: Long) {
        autoAdvanceCount = 0
        lastInteractionAtMs = nowMs
    }

    /**
     * Call when the player is about to auto-advance to the next item. Returns true if the prompt
     * should fire *instead* of advancing. The caller must hold the auto-advance off until the user
     * confirms.
     */
    fun onAutoAdvance(nowMs: Long): Boolean {
        autoAdvanceCount += 1
        return shouldPrompt(nowMs)
    }

    /**
     * CE (#272): what [onAutoAdvance] would return now, without counting the advance. The "Up next"
     * card stays away when the prompt is going to take the end of the item.
     */
    fun wouldPromptOnAutoAdvance(nowMs: Long): Boolean {
        val autoAdvanceTripped =
            autoAdvanceThreshold != OFF && autoAdvanceCount + 1 >= autoAdvanceThreshold
        return autoAdvanceTripped || shouldPrompt(nowMs)
    }

    /** CE (#1381): the prompt comes up for [itemId] at [positionMs], see [alreadyAsked]. */
    fun onAsked(itemId: String?, positionMs: Long) {
        askedItemId = itemId
        promptItemId = itemId
        askedUpToMs = positionMs
    }

    /**
     * CE (#1381): the player is at [positionMs] of [itemId]; call it a few times a second. A seek
     * back of more than [SEEK_BACK_TOLERANCE_MS] in the item the prompt came up for forgets that
     * item: the user watches a part of it again and can fall asleep there, so its end may ask
     * again. Another item that plays (Next, an item picked or opened) forgets it too: the user left
     * it, and it may later resume close to its end.
     */
    fun onPosition(itemId: String?, positionMs: Long) {
        if (askedItemId == null || itemId == null) return
        onSeek(itemId, positionMs)
        askedUpToMs = maxOf(askedUpToMs, positionMs)
    }

    /**
     * CE (#1400): a seek to [positionMs] of [itemId], which forgets the item as [onPosition] does.
     * It is where the player was sent, and it may never get there (a seek past the real end of the
     * file), so it does not count as a position seen.
     */
    fun onSeek(itemId: String?, positionMs: Long) {
        if (askedItemId == null || itemId == null) return
        val left = itemId != askedItemId
        if (left || positionMs < askedUpToMs - SEEK_BACK_TOLERANCE_MS) forgetAsked()
    }

    /**
     * CE (#1400): the player moved to [itemId], or loaded it again. When that is not the item the
     * prompt came up for, that item is left and forgotten at once: the user may be back on it
     * before the next [onPosition].
     *
     * @return whether the prompt's item is left, so a prompt still on screen has to go.
     */
    fun onItemChanged(itemId: String?): Boolean {
        if (itemId != null && itemId == promptItemId) return false
        promptItemId = null
        forgetAsked()
        return true
    }

    /** CE (#1381): the prompt is dealt with, so a later end of its item may ask again. */
    fun forgetAsked() {
        askedItemId = null
    }

    /** CE (#1381): the prompt came up for [itemId] and the user neither sought back nor left it. */
    fun alreadyAsked(itemId: String?): Boolean = itemId != null && itemId == askedItemId

    /** True if either threshold has been crossed. */
    fun shouldPrompt(nowMs: Long): Boolean {
        val autoAdvanceTripped =
            autoAdvanceThreshold != OFF && autoAdvanceCount >= autoAdvanceThreshold
        val inactivityTripped =
            inactivityThresholdMs != OFF_MS &&
                (nowMs - lastInteractionAtMs) >= inactivityThresholdMs
        return autoAdvanceTripped || inactivityTripped
    }

    val currentAutoAdvanceCount: Int
        get() = autoAdvanceCount

    companion object {
        /** Sentinel value for "off" on the auto-advance axis. */
        const val OFF: Int = 0

        /** Sentinel value for "off" on the inactivity axis. */
        const val OFF_MS: Long = 0L

        /** CE (#1381): how far the position may go back before it counts as a seek back. */
        const val SEEK_BACK_TOLERANCE_MS: Long = 2_000L

        /**
         * CE (#367): the whole seconds the prompt has left before [endsAtMs], rounded up, never
         * below 0. Both times on the same clock.
         */
        fun secondsLeft(endsAtMs: Long, nowMs: Long): Int {
            val leftMs = endsAtMs - nowMs
            return if (leftMs <= 0L) 0 else ((leftMs + 999L) / 1000L).toInt()
        }
    }
}
