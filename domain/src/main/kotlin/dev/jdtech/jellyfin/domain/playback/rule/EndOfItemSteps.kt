package dev.jdtech.jellyfin.domain.playback.rule

/**
 * CE (ADR 0003, P7): what happens when an item ends, in steps: autoplay, the "Up next" card, "Are
 * you still watching?" and the sleep timer. It holds no state of its own; it reads and updates the
 * three trackers the player owns.
 *
 * Each step decides from what is known at that moment and returns what to do next. The caller
 * carries the result out (pause, report, seek, show a card), and awaits the autoplay setting only
 * where a step asks for it, then calls the next step. So a slow server never holds up the sleep
 * timer, and an advance that is not reached is not counted.
 *
 * The steps keep the player's order of today, row by row, as the table under P7 in ADR 0003 lists
 * it. That includes what looks wrong there ("What PR 11 found"); the tests name those rows. The
 * local player's view model calls the steps and carries their results out (step 12 of the ADR).
 *
 * Two clocks come in as parameters: wall time for the still-watching tracker, and a monotonic clock
 * for the prompt's deadline.
 *
 * @param promptTimeoutSeconds how long the still-watching prompt waits for an answer.
 */
class EndOfItemSteps(
    private val sleepTimer: SleepTimer,
    private val upNextCountdown: UpNextCountdown,
    private val stillWatching: StillWatchingTracker,
    private val promptTimeoutSeconds: Int,
) {
    /**
     * The first step at a new end of item [itemId]. The sleep timer comes first, even on the last
     * item; a cancelled "Up next" card counts only when there is a next item.
     */
    fun atEnd(itemId: String?, hasNextItem: Boolean): AtEnd =
        when {
            sleepTimer.stopsAtEndOfItem -> AtEnd.SleepTimerStops(endedItemId = itemId)
            hasNextItem && upNextCountdown.isCancelled(itemId) -> AtEnd.EndWithoutAdvancing
            hasNextItem -> AtEnd.NeedsAutoPlay(endedItemId = itemId)
            else -> AtEnd.LastItem
        }

    /**
     * After the autoplay setting came in for the item [AtEnd.NeedsAutoPlay] named. [itemId] is the
     * item that plays now: the user may have moved on during the wait. The sleep timer is not read
     * again here.
     */
    fun afterAutoPlay(endedItemId: String?, itemId: String?, autoPlay: Boolean): AfterAutoPlay =
        when {
            itemId != endedItemId -> AfterAutoPlay.ItemLeft
            !autoPlay -> AfterAutoPlay.EndWithoutAdvancing
            else -> AfterAutoPlay.GoOn
        }

    /**
     * The automatic move to the next item: ask "Are you still watching?" first, or go on. With a
     * next item this counts the advance in the tracker, at [wallNowMs]; without one nothing is
     * counted. The prompt's deadline is on the monotonic clock, from [monotonicNowMs].
     *
     * CE (#1381): the prompt pauses the player, so when [itemId] ends again after its prompt has
     * gone (Stop, or no answer), somebody pressed play. That answers it: go on without asking, and
     * start the tracker again as [confirmStillWatching] does. mpv needs this for play at the end of
     * the item, which ends the item once more; ExoPlayer moves on by itself there, and comes here
     * only after a seek back too small to count. This goes for one end: the tracker then forgets
     * the item. While the prompt is on screen ([stillWatchingShown]) it has no answer yet, and a
     * seek back in the item, from [positionMs] where the prompt came up or from further on, makes
     * its end a new one ([StillWatchingTracker.onPosition]). A play under the prompt does not come
     * here: it answers the prompt, see [confirmStillWatching].
     *
     * A prompt inside an outro is nearly impossible: [upNext] shows no countdown when the prompt is
     * due, so the minutes limit has to run out between that check and this call.
     */
    fun advance(
        itemId: String?,
        positionMs: Long,
        hasNextItem: Boolean,
        stillWatchingShown: Boolean,
        wallNowMs: Long,
        monotonicNowMs: Long,
    ): Advance {
        if (!hasNextItem) return Advance.Next
        if (!stillWatchingShown && stillWatching.alreadyAsked(itemId)) {
            stillWatching.forgetAsked()
            stillWatching.onUserInteraction(nowMs = wallNowMs)
            return Advance.Next
        }
        if (!stillWatching.onAutoAdvance(nowMs = wallNowMs)) return Advance.Next
        stillWatching.onAsked(itemId, positionMs)
        return Advance.AskStillWatching(
            promptEndsAtMs = monotonicNowMs + promptTimeoutSeconds * 1000L,
        )
    }

    /**
     * The user confirmed the prompt, with "Yes" or with a play while it was on screen (#1400: a
     * media key, a headset, the notification). The tracker starts again. [itemId] and [positionMs]
     * are what the player is on now.
     *
     * @return true to go on to the next item. False to play on where the player is: the user sought
     *   back in the item, or it is another item than the prompt came up for, whose next item was
     *   never asked for.
     */
    fun confirmStillWatching(
        itemId: String?,
        positionMs: Long,
        hasNextItem: Boolean,
        wallNowMs: Long,
    ): Boolean {
        // The item and position of this moment: the last tick may be half a second old.
        stillWatching.onPosition(itemId, positionMs)
        val atPrompt = stillWatching.alreadyAsked(itemId)
        stillWatching.forgetAsked()
        stillWatching.onUserInteraction(nowMs = wallNowMs)
        return atPrompt && hasNextItem
    }

    /**
     * CE (#1400): a seek to [positionMs] of [itemId], told at once. mpv's position still reads the
     * old place until it reports the seek, so a play right after it would look like one at the
     * prompt.
     */
    fun onSeek(itemId: String?, positionMs: Long) = stillWatching.onPosition(itemId, positionMs)

    /**
     * CE (#1400): the player moved to item [itemId], or loaded it again. The tracker forgets the
     * item the prompt came up for when it is left.
     *
     * @return true when a prompt on screen has to go, since it did not come up for this item; false
     *   for a reload of the item it came up for, also after a seek back in it.
     */
    fun leavesStillWatchingItem(itemId: String?): Boolean = stillWatching.onItemChanged(itemId)

    /**
     * The "Up next" card at the current position, a few times a second and at an outro skip. The
     * caller awaits [autoPlay] before this step, every time. On [UpNextDecision.Advance] the caller
     * hides the card and calls [advance].
     *
     * With the card turned off ([UpNextFacts.cardTurnedOn], #1222) it never shows and never counts
     * down: the item plays to its end, where [atEnd] goes on as autoplay says, and an outro skip
     * goes on through [afterOutroUpNext] as when there is no card.
     *
     * CE (#1381): it also tells the still-watching tracker the position, card or no card.
     */
    fun upNext(facts: UpNextFacts, autoPlay: Boolean, wallNowMs: Long): UpNextDecision {
        stillWatching.onPosition(facts.itemId, facts.positionMs)
        val eligible =
            facts.cardTurnedOn &&
                facts.isEpisode &&
                facts.nextInQueue &&
                facts.hasNextItem &&
                !facts.idleOrEnded &&
                !sleepTimer.stopsAtEndOfItem &&
                !facts.stillWatchingShown &&
                !(autoPlay && stillWatching.wouldPromptOnAutoAdvance(wallNowMs))
        return upNextCountdown.update(
            itemId = facts.itemId,
            positionMs = facts.positionMs,
            durationMs = facts.durationMs ?: 0L,
            outroStartMs = facts.outroStartMs,
            eligible = eligible,
            autoPlay = autoPlay,
            speed = facts.speed,
        )
    }

    /**
     * The first step of an automatic skip to [target]. Only a skip to the next item (an outro that
     * runs to the end) is about the end of the item; any other target is skipped to at once.
     */
    fun atOutroSkip(target: SkipTarget): OutroSkip =
        when {
            target != SkipTarget.NextItem -> OutroSkip.Skip(target)
            sleepTimer.stopsAtEndOfItem -> OutroSkip.SleepTimerStops
            else -> OutroSkip.UpdateUpNextFirst
        }

    /**
     * After [upNext] ran for an outro skip ([OutroSkip.UpdateUpNextFirst]), with its result
     * [upNext] and [itemId] the item that plays now.
     */
    fun afterOutroUpNext(upNext: UpNextDecision, itemId: String?): AfterOutroUpNext =
        when {
            upNext is UpNextDecision.Show && upNext.secondsLeft != null ->
                AfterOutroUpNext.CountdownTakesOver
            upNextCountdown.isCancelled(itemId) -> AfterOutroUpNext.Skip(SkipTarget.EndItem)
            else -> AfterOutroUpNext.NeedsAutoPlay
        }

    /**
     * The last step of an outro skip, once the autoplay setting came in: the next item, or the end
     * of this one. No item is checked after the wait, and the still-watching tracker is not asked.
     */
    fun outroTarget(autoPlay: Boolean): SkipTarget =
        SegmentTracker.autoSkipTarget(SkipTarget.NextItem, autoPlay)

    /**
     * Play was pressed after the sleep timer stopped at the end of [endedItemId]: go on to the next
     * item, as autoplay would have, unless the user moved to another item or seeked back. The
     * autoplay setting is not read.
     */
    fun resumeAfterSleepTimer(
        endedItemId: String,
        itemId: String?,
        positionMs: Long,
        durationMs: Long?,
        hasNextItem: Boolean,
    ): Boolean =
        itemId == endedItemId &&
            durationMs != null &&
            durationMs - positionMs <= RESUME_END_TOLERANCE_MS &&
            hasNextItem

    /**
     * What the "Up next" step needs to know about the player, read by the caller.
     *
     * @param itemId the playing item.
     * @param isEpisode the playing item is known and is an episode (it has a series or a number).
     * @param nextInQueue the queue has an item after this one.
     * @param hasNextItem the player has a next item.
     * @param idleOrEnded the player is idle or has ended.
     * @param stillWatchingShown the still-watching prompt is on screen.
     * @param durationMs the item's duration, or null when it is not known yet.
     * @param outroStartMs where an outro that runs to the end starts, or null.
     * @param speed the playback speed.
     * @param cardTurnedOn the user's setting for the "Up next" card (#1222): false hides it.
     */
    data class UpNextFacts(
        val itemId: String?,
        val isEpisode: Boolean,
        val nextInQueue: Boolean,
        val hasNextItem: Boolean,
        val idleOrEnded: Boolean,
        val stillWatchingShown: Boolean,
        val positionMs: Long,
        val durationMs: Long?,
        val outroStartMs: Long?,
        val speed: Float = 1f,
        val cardTurnedOn: Boolean = true,
    )

    /** The first step at the end of an item. */
    sealed interface AtEnd {
        /**
         * The sleep timer takes the end: fire it and stay paused on the last frame, remember
         * [endedItemId] for [resumeAfterSleepTimer], and report the pause.
         */
        data class SleepTimerStops(val endedItemId: String?) : AtEnd

        /** The "Up next" card was cancelled: report the stop and close the player. */
        data object EndWithoutAdvancing : AtEnd

        /** Await the autoplay setting, then call [afterAutoPlay] with [endedItemId]. */
        data class NeedsAutoPlay(val endedItemId: String?) : AtEnd

        /** No next item: the normal path, a play that ends the playlist. Nothing is counted. */
        data object LastItem : AtEnd
    }

    /** The step after the autoplay wait at the end of an item. */
    sealed interface AfterAutoPlay {
        /** Another item plays now: nothing left to do. */
        data object ItemLeft : AfterAutoPlay

        /** Autoplay is off: report the stop and close the player. */
        data object EndWithoutAdvancing : AfterAutoPlay

        /** Call [advance]. */
        data object GoOn : AfterAutoPlay
    }

    /** The automatic move to the next item. */
    sealed interface Advance {
        /**
         * Pause, report the stop, and ask "Are you still watching?" until [promptEndsAtMs] on the
         * monotonic clock.
         */
        data class AskStillWatching(val promptEndsAtMs: Long) : Advance

        /** Go to the next item and play (on the last item, the seek does nothing). */
        data object Next : Advance
    }

    /** The first step of an automatic skip. */
    sealed interface OutroSkip {
        /** Skip to [target] now. */
        data class Skip(val target: SkipTarget) : OutroSkip

        /**
         * The sleep timer takes the end: fire it while the outro plays. Unlike [AtEnd], no item is
         * remembered, and the pause is reported as any pause is.
         */
        data object SleepTimerStops : OutroSkip

        /** Run [upNext] (with its autoplay wait), then call [afterOutroUpNext]. */
        data object UpdateUpNextFirst : OutroSkip
    }

    /** The step of an outro skip after the "Up next" update. */
    sealed interface AfterOutroUpNext {
        /** The card counts down: leave the end to it. */
        data object CountdownTakesOver : AfterOutroUpNext

        /** Skip to [target] now. */
        data class Skip(val target: SkipTarget) : AfterOutroUpNext

        /** Await the autoplay setting, then skip to [outroTarget]. */
        data object NeedsAutoPlay : AfterOutroUpNext
    }

    companion object {
        /** How close to the end the item must still be for play to go on after the sleep timer. */
        const val RESUME_END_TOLERANCE_MS = 2_000L
    }
}
