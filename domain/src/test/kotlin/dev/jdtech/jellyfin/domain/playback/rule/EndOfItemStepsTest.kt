package dev.jdtech.jellyfin.domain.playback.rule

import dev.jdtech.jellyfin.domain.playback.rule.EndOfItemSteps.Advance
import dev.jdtech.jellyfin.domain.playback.rule.EndOfItemSteps.AfterAutoPlay
import dev.jdtech.jellyfin.domain.playback.rule.EndOfItemSteps.AfterOutroUpNext
import dev.jdtech.jellyfin.domain.playback.rule.EndOfItemSteps.AtEnd
import dev.jdtech.jellyfin.domain.playback.rule.EndOfItemSteps.OutroSkip
import dev.jdtech.jellyfin.domain.playback.rule.EndOfItemSteps.UpNextFacts
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

/**
 * [EndOfItemSteps] against the table of today's order under P7 in ADR 0003: one test per row, named
 * by its row (E: the end of an item, C: the prompt confirmed, U: the "Up next" card, O: the outro
 * skip, S: play after the sleep timer, A: after the prompt, #1381, which the table does not have).
 * A row that looks wrong today says so in its name.
 */
class EndOfItemStepsTest {
    private val sleepTimer = SleepTimer()
    private val upNext = UpNextCountdown()

    // Wall time and the monotonic clock far apart, so a test shows which one a step reads.
    private val wallStart = 1_700_000_000_000L
    private val monotonicNow = 5_000L

    private fun steps(
        autoAdvanceThreshold: Int = StillWatchingTracker.OFF,
        inactivityMs: Long = StillWatchingTracker.OFF_MS,
    ): Pair<EndOfItemSteps, StillWatchingTracker> {
        val tracker = StillWatchingTracker(autoAdvanceThreshold, inactivityMs)
        tracker.reset(nowMs = wallStart)
        return EndOfItemSteps(sleepTimer, upNext, tracker, PROMPT_SECONDS) to tracker
    }

    /** The advance at the end of [itemId], with the prompt on screen or not. */
    private fun EndOfItemSteps.advanceFrom(
        itemId: String,
        hasNextItem: Boolean = true,
        wallNowMs: Long = wallStart,
        monotonicNowMs: Long = monotonicNow,
        promptShown: Boolean = false,
        positionMs: Long = 100_000L,
    ) = advance(itemId, positionMs, hasNextItem, promptShown, wallNowMs, monotonicNowMs)

    /** The prompt answered, with "Yes" or a play, while the player is on [itemId]. */
    private fun EndOfItemSteps.confirmFrom(
        itemId: String,
        positionMs: Long = 100_000L,
        hasNextItem: Boolean = true,
        wallNowMs: Long = wallStart,
    ) = confirmStillWatching(itemId, positionMs, hasNextItem, wallNowMs)

    /** What the view model's ticks tell the steps while [itemId] stands or plays at a position. */
    private fun EndOfItemSteps.tick(
        itemId: String,
        positionMs: Long,
        promptShown: Boolean = false,
    ) =
        upNext(
            facts(itemId = itemId, positionMs = positionMs, stillWatchingShown = promptShown),
            autoPlay = true,
            wallNowMs = wallStart,
        )

    private val asks = Advance.AskStillWatching(monotonicNow + PROMPT_SECONDS * 1000L)

    /** An episode with a next item, 100 s long, at 90 s: inside the card's window. */
    private fun facts(
        itemId: String? = "a",
        isEpisode: Boolean = true,
        nextInQueue: Boolean = true,
        hasNextItem: Boolean = true,
        idleOrEnded: Boolean = false,
        stillWatchingShown: Boolean = false,
        positionMs: Long = 90_000L,
        durationMs: Long? = 100_000L,
        outroStartMs: Long? = null,
    ) =
        UpNextFacts(
            itemId = itemId,
            isEpisode = isEpisode,
            nextInQueue = nextInQueue,
            hasNextItem = hasNextItem,
            idleOrEnded = idleOrEnded,
            stillWatchingShown = stillWatchingShown,
            positionMs = positionMs,
            durationMs = durationMs,
            outroStartMs = outroStartMs,
        )

    // The end of an item: onPlayWhenReadyChanged, then advanceOrAskStillWatching.

    @Test
    fun `E1 the sleep timer at the end of the item takes the end, without the autoplay wait`() {
        val (steps, _) = steps()
        sleepTimer.set(SleepTimerOption.EndOfItem, nowMs = 0L, itemId = "a")

        assertEquals(AtEnd.SleepTimerStops(endedItemId = "a"), steps.atEnd("a", hasNextItem = true))
    }

    @Test
    fun `E2 a sleep timer that fired earlier takes the end, on the last item too`() {
        val (steps, _) = steps()
        sleepTimer.set(SleepTimerOption.Duration(15), nowMs = 0L, itemId = "a")
        sleepTimer.fire()

        assertEquals(
            AtEnd.SleepTimerStops(endedItemId = "a"),
            steps.atEnd("a", hasNextItem = false),
        )
    }

    @Test
    fun `E3 the sleep timer comes before a cancelled card`() {
        val (steps, _) = steps()
        sleepTimer.set(SleepTimerOption.EndOfItem, nowMs = 0L, itemId = "a")
        upNext.cancel("a")

        assertEquals(AtEnd.SleepTimerStops(endedItemId = "a"), steps.atEnd("a", hasNextItem = true))
    }

    @Test
    fun `E4 a cancelled card ends the item without the autoplay wait`() {
        val (steps, _) = steps()
        upNext.cancel("a")

        assertEquals(AtEnd.EndWithoutAdvancing, steps.atEnd("a", hasNextItem = true))
    }

    @Test
    fun `E5 a card cancelled for another item does not count`() {
        val (steps, _) = steps()
        upNext.cancel("b")

        assertEquals(AtEnd.NeedsAutoPlay(endedItemId = "a"), steps.atEnd("a", hasNextItem = true))
    }

    @Test
    fun `E6 a cancelled card on the last item takes the normal path`() {
        val (steps, _) = steps()
        upNext.cancel("a")

        assertEquals(AtEnd.LastItem, steps.atEnd("a", hasNextItem = false))
    }

    @Test
    fun `E7 the last item takes the normal path and counts no advance`() {
        val (steps, tracker) = steps(autoAdvanceThreshold = 1)

        assertEquals(AtEnd.LastItem, steps.atEnd("a", hasNextItem = false))
        assertEquals(0, tracker.currentAutoAdvanceCount)
    }

    @Test
    fun `E8 with a next item the autoplay setting is awaited for the ended item`() {
        val (steps, tracker) = steps()

        assertEquals(AtEnd.NeedsAutoPlay(endedItemId = "a"), steps.atEnd("a", hasNextItem = true))
        assertEquals(0, tracker.currentAutoAdvanceCount)
    }

    @Test
    fun `E9 autoplay off ends the item without advancing`() {
        val (steps, _) = steps()

        assertEquals(
            AfterAutoPlay.EndWithoutAdvancing,
            steps.afterAutoPlay(endedItemId = "a", itemId = "a", autoPlay = false),
        )
    }

    @Test
    fun `E10 autoplay on goes on to the advance`() {
        val (steps, _) = steps()

        assertEquals(
            AfterAutoPlay.GoOn,
            steps.afterAutoPlay(endedItemId = "a", itemId = "a", autoPlay = true),
        )
    }

    @Test
    fun `E11 a slow answer after the user moved on leaves nothing to do`() {
        val (steps, _) = steps()
        val ended = steps.atEnd("a", hasNextItem = true) as AtEnd.NeedsAutoPlay
        // The user pressed next while the server was slow to answer.

        for (autoPlay in listOf(true, false)) {
            assertEquals(
                AfterAutoPlay.ItemLeft,
                steps.afterAutoPlay(ended.endedItemId, itemId = "b", autoPlay = autoPlay),
            )
        }
    }

    @Test
    fun `E12 looks wrong - a sleep timer set during a slow answer does not stop the advance`() {
        val (steps, _) = steps()
        val ended = steps.atEnd("a", hasNextItem = true) as AtEnd.NeedsAutoPlay
        sleepTimer.set(SleepTimerOption.EndOfItem, nowMs = 0L, itemId = "a")

        assertEquals(
            AfterAutoPlay.GoOn,
            steps.afterAutoPlay(ended.endedItemId, itemId = "a", autoPlay = true),
        )
        assertEquals(Advance.Next, steps.advanceFrom("a", true, wallStart, monotonicNow))
    }

    @Test
    fun `E13 below both thresholds the advance goes on and is counted`() {
        val (steps, tracker) = steps(autoAdvanceThreshold = 3)

        assertEquals(Advance.Next, steps.advanceFrom("a", true, wallStart, monotonicNow))
        assertEquals(1, tracker.currentAutoAdvanceCount)
    }

    @Test
    fun `E14 the count threshold asks, with the deadline on the monotonic clock`() {
        val (steps, tracker) = steps(autoAdvanceThreshold = 3)

        assertEquals(Advance.Next, steps.advanceFrom("a", true, wallStart, monotonicNow))
        assertEquals(Advance.Next, steps.advanceFrom("a", true, wallStart, monotonicNow))
        assertEquals(
            Advance.AskStillWatching(promptEndsAtMs = monotonicNow + PROMPT_SECONDS * 1000L),
            steps.advanceFrom("a", true, wallStart, monotonicNow),
        )
        assertEquals(3, tracker.currentAutoAdvanceCount)
    }

    @Test
    fun `E15 inactivity is measured on the wall clock, the deadline on the monotonic one`() {
        val (steps, _) = steps(inactivityMs = HOUR_MS)

        assertEquals(
            Advance.Next,
            steps.advanceFrom("a", true, wallStart + HOUR_MS - 1, monotonicNow),
        )
        // A slow answer: the hour ran out on the wall clock during the wait.
        assertEquals(
            Advance.AskStillWatching(promptEndsAtMs = 10_000L + PROMPT_SECONDS * 1000L),
            steps.advanceFrom("a", true, wallStart + HOUR_MS, 10_000L),
        )
    }

    @Test
    fun `E16 without a next item the advance is not counted`() {
        val (steps, tracker) = steps(autoAdvanceThreshold = 1, inactivityMs = 1L)

        assertEquals(Advance.Next, steps.advanceFrom("a", false, wallStart + HOUR_MS, monotonicNow))
        assertEquals(0, tracker.currentAutoAdvanceCount)
    }

    // The prompt confirmed: acknowledgeStillWatching.

    @Test
    fun `C1 a confirmed prompt starts the tracker again at wall time and goes on`() {
        val (steps, tracker) = steps(autoAdvanceThreshold = 1, inactivityMs = HOUR_MS)
        steps.advanceFrom("a", true, wallStart, monotonicNow)

        assertTrue(steps.confirmFrom("a", wallNowMs = wallStart + HOUR_MS))
        assertEquals(0, tracker.currentAutoAdvanceCount)
        assertFalse(tracker.shouldPrompt(wallStart + 2 * HOUR_MS - 1))
    }

    @Test
    fun `C2 a confirmed prompt without a next item does not go on`() {
        val (steps, _) = steps()

        assertFalse(steps.confirmFrom("a", hasNextItem = false))
    }

    // After the prompt (#1381). A tick stands for the view model's update every half second.

    @Test
    fun `A1 play at the end of an item whose prompt was dismissed goes on, the next item asks`() {
        val (steps, tracker) = steps(autoAdvanceThreshold = 1)
        steps.tick("a", 99_900L)
        assertEquals(asks, steps.advanceFrom("a"))
        steps.tick("a", 100_000L, promptShown = true)
        // Stop, then play: the touch counts as an interaction and mpv ends the item again.
        steps.tick("a", 100_000L)
        tracker.onUserInteraction(wallStart)

        assertEquals(Advance.Next, steps.advanceFrom("a"))
        steps.tick("b", 0L)
        steps.tick("b", 99_900L)
        assertEquals(asks, steps.advanceFrom("b"))
        // And once more: every item has a prompt of its own.
        assertEquals(Advance.Next, steps.advanceFrom("b"))
        assertEquals(asks, steps.advanceFrom("c"))
    }

    @Test
    fun `A2 with a limit of three the count starts again after the answer, as after Yes`() {
        // A media key is no touch, so nothing but the play itself resets the count.
        val (steps, tracker) = steps(autoAdvanceThreshold = 3)
        assertEquals(Advance.Next, steps.advanceFrom("a"))
        assertEquals(Advance.Next, steps.advanceFrom("b"))
        assertEquals(asks, steps.advanceFrom("c"))

        assertEquals(Advance.Next, steps.advanceFrom("c"))
        assertEquals(0, tracker.currentAutoAdvanceCount)
        assertEquals(Advance.Next, steps.advanceFrom("d"))
        assertEquals(Advance.Next, steps.advanceFrom("e"))
        assertEquals(asks, steps.advanceFrom("f"))
    }

    @Test
    fun `A3 a seek back after the prompt makes the end of the item a new one, which asks`() {
        val (steps, tracker) = steps(autoAdvanceThreshold = 1)
        assertEquals(asks, steps.advanceFrom("a"))
        steps.tick("a", 100_000L)
        tracker.onUserInteraction(wallStart)
        steps.tick("a", 40_000L)
        steps.tick("a", 99_900L)

        assertEquals(asks, steps.advanceFrom("a"))
        // That prompt is dismissed too: play at the end goes on.
        assertEquals(Advance.Next, steps.advanceFrom("a"))
    }

    @Test
    fun `A4 a position up to two seconds back is no seek back`() {
        val (steps, _) = steps(autoAdvanceThreshold = 1)
        assertEquals(asks, steps.advanceFrom("a"))
        steps.tick("a", 100_000L)
        steps.tick("a", 98_000L)

        assertEquals(Advance.Next, steps.advanceFrom("a"))
    }

    /**
     * The rule only: the hour runs out between the card's check and the advance. In the player
     * these come right after each other, and the card stays away once the prompt is due (U8).
     */
    @Test
    fun `A5 a prompt in an outro is not asked again when the outro has played out`() {
        val (steps, _) = steps(inactivityMs = HOUR_MS)
        val outro = facts(outroStartMs = 60_000L)
        steps.upNext(outro.copy(positionMs = 60_000L), true, wallStart)
        assertEquals(
            UpNextDecision.Advance,
            steps.upNext(outro.copy(positionMs = 75_000L), true, wallStart),
        )
        assertEquals(
            asks,
            steps.advanceFrom("a", wallNowMs = wallStart + HOUR_MS, positionMs = 75_000L),
        )
        // Stop, then play with a media key: the rest of the outro plays, without a new countdown.
        for (position in listOf(75_000L, 85_000L, 99_900L)) {
            assertEquals(
                UpNextDecision.Hidden,
                steps.upNext(outro.copy(positionMs = position), true, wallStart + HOUR_MS),
            )
        }

        assertEquals(Advance.Next, steps.advanceFrom("a", wallNowMs = wallStart + HOUR_MS))
        // The hour counts from here.
        assertEquals(Advance.Next, steps.advanceFrom("b", wallNowMs = wallStart + 2 * HOUR_MS - 1))
        assertEquals(asks, steps.advanceFrom("c", wallNowMs = wallStart + 2 * HOUR_MS))
    }

    @Test
    fun `A6 a seek back out of the outro after its prompt asks again at the end`() {
        val (steps, _) = steps(autoAdvanceThreshold = 1)
        steps.tick("a", 75_000L)
        assertEquals(asks, steps.advanceFrom("a", positionMs = 75_000L))
        steps.tick("a", 75_000L)
        steps.tick("a", 30_000L)

        assertEquals(asks, steps.advanceFrom("a"))
    }

    @Test
    fun `A7 an item that ends again while its prompt is on screen keeps asking`() {
        val (steps, _) = steps(autoAdvanceThreshold = 1)
        assertEquals(asks, steps.advanceFrom("a"))

        assertEquals(asks, steps.advanceFrom("a", promptShown = true))
    }

    @Test
    fun `A8 an item the user left after its prompt asks at its end when it plays again`() {
        val (steps, _) = steps(autoAdvanceThreshold = 1)
        assertEquals(asks, steps.advanceFrom("a"))
        steps.tick("a", 100_000L)
        // Next, then back to the item, which resumes close to its end.
        steps.tick("b", 5_000L)
        steps.tick("a", 99_000L)

        assertEquals(asks, steps.advanceFrom("a"))
    }

    @Test
    fun `A9 the answer counts for one end of the item, also when no tick saw it play again`() {
        val (steps, _) = steps(autoAdvanceThreshold = 1)
        assertEquals(asks, steps.advanceFrom("a"))
        steps.tick("a", 100_000L)
        assertEquals(Advance.Next, steps.advanceFrom("a"))

        assertEquals(asks, steps.advanceFrom("a"))
    }

    @Test
    fun `A10 a seek back before the first tick after the prompt counts too`() {
        val (steps, _) = steps(autoAdvanceThreshold = 1)
        assertEquals(asks, steps.advanceFrom("a"))
        // Stop and a seek back within half a second: the first tick is already at the new place.
        steps.tick("a", 40_000L)
        steps.tick("a", 99_900L)

        assertEquals(asks, steps.advanceFrom("a"))
    }

    @Test
    fun `A11 after Yes the item asks again when it ends once more`() {
        val (steps, _) = steps(autoAdvanceThreshold = 1)
        assertEquals(asks, steps.advanceFrom("a"))
        assertTrue(steps.confirmFrom("a"))

        // Played again later, resumed close to its end, with no tick in between.
        assertEquals(asks, steps.advanceFrom("a"))
    }

    // A play while the prompt is on screen (#1400), which answers it as "Yes" does.

    @Test
    fun `A12 a play under the prompt goes on once and counts the user as there`() {
        val (steps, tracker) = steps(autoAdvanceThreshold = 2)
        assertEquals(Advance.Next, steps.advanceFrom("a"))
        assertEquals(asks, steps.advanceFrom("b"))
        steps.tick("b", 100_000L, promptShown = true)

        assertTrue(steps.confirmFrom("b"))
        assertEquals(0, tracker.currentAutoAdvanceCount)
        // A tap on "Yes" that comes after it, on the next item: that item plays on.
        assertFalse(steps.confirmFrom("c", positionMs = 0L))
        // The next item is below the limit again, and the one after it asks.
        assertEquals(Advance.Next, steps.advanceFrom("c"))
        assertEquals(asks, steps.advanceFrom("d"))
    }

    @Test
    fun `A13 an answer after the player moved on by itself does not go on once more`() {
        val (steps, _) = steps(autoAdvanceThreshold = 1)
        assertEquals(asks, steps.advanceFrom("a"))

        assertFalse(steps.confirmFrom("b", positionMs = 0L))
    }

    @Test
    fun `A14 an answer after a seek back under the prompt plays on in the item`() {
        val (steps, _) = steps(autoAdvanceThreshold = 1)
        assertEquals(asks, steps.advanceFrom("a"))
        // No tick between the seek and the play.
        assertFalse(steps.confirmFrom("a", positionMs = 90_000L))
        // Its end is a new one.
        assertEquals(asks, steps.advanceFrom("a"))
    }

    @Test
    fun `A15 the prompt closes when another item plays, not when its own item is loaded again`() {
        val (steps, _) = steps(autoAdvanceThreshold = 1)
        assertEquals(asks, steps.advanceFrom("a"))

        assertFalse(steps.leavesStillWatchingItem("a"))
        assertTrue(steps.leavesStillWatchingItem("b"))
        assertEquals(asks, steps.advanceFrom("a"))
        assertTrue(steps.leavesStillWatchingItem(null))
    }

    @Test
    fun `A16 the item left and played again before a tick asks at its end`() {
        val (steps, _) = steps(autoAdvanceThreshold = 1)
        assertEquals(asks, steps.advanceFrom("a"))
        steps.leavesStillWatchingItem("b")
        steps.leavesStillWatchingItem("a")

        assertEquals(asks, steps.advanceFrom("a"))
    }

    @Test
    fun `A17 a reload of the item after a seek back under the prompt keeps the prompt`() {
        val (steps, _) = steps(autoAdvanceThreshold = 1)
        assertEquals(asks, steps.advanceFrom("a"))
        steps.tick("a", 40_000L, promptShown = true)

        assertFalse(steps.leavesStillWatchingItem("a"))
        // The seek back still counts: a play goes on in the item.
        assertFalse(steps.confirmFrom("a", positionMs = 40_000L))
    }

    @Test
    fun `A18 a seek back counts at once, while the position still reads the old place`() {
        val (steps, _) = steps(autoAdvanceThreshold = 1)
        assertEquals(asks, steps.advanceFrom("a"))
        steps.onSeek("a", 90_000L)

        assertFalse(steps.confirmFrom("a", positionMs = 100_000L))
    }

    @Test
    fun `A19 a seek past the real end after the prompt is no seek back when the player stands there`() {
        val (steps, _) = steps(autoAdvanceThreshold = 1)
        assertEquals(asks, steps.advanceFrom("a"))
        // Stop, then a seek to the container's duration, 5 s past where the file ends.
        steps.onSeek("a", 105_000L)
        steps.tick("a", 100_000L)

        assertEquals(Advance.Next, steps.advanceFrom("a"))
    }

    // The "Up next" card: updateUpNext.

    @Test
    fun `U1 an episode with a next item counts down in the window with autoplay`() {
        val (steps, _) = steps()

        assertEquals(
            UpNextDecision.Show(secondsLeft = 10, fractionLeft = 10_000f / 15_000f),
            steps.upNext(facts(), autoPlay = true, wallNowMs = wallStart),
        )
    }

    @Test
    fun `U2 without autoplay the card shows without a countdown`() {
        val (steps, _) = steps()

        assertEquals(
            UpNextDecision.Show(secondsLeft = null, fractionLeft = null),
            steps.upNext(facts(), autoPlay = false, wallNowMs = wallStart),
        )
    }

    @Test
    fun `U3 not an episode, no card`() {
        val (steps, _) = steps()

        assertEquals(UpNextDecision.Hidden, steps.upNext(facts(isEpisode = false), true, wallStart))
    }

    @Test
    fun `U4 no next item in the queue or in the player, no card`() {
        val (steps, _) = steps()

        assertEquals(
            UpNextDecision.Hidden,
            steps.upNext(facts(nextInQueue = false), true, wallStart),
        )
        assertEquals(
            UpNextDecision.Hidden,
            steps.upNext(facts(hasNextItem = false), true, wallStart),
        )
    }

    @Test
    fun `U5 an idle or ended player, no card`() {
        val (steps, _) = steps()

        assertEquals(
            UpNextDecision.Hidden,
            steps.upNext(facts(idleOrEnded = true), true, wallStart),
        )
    }

    @Test
    fun `U6 the sleep timer at the end of the item, no card`() {
        val (steps, _) = steps()
        sleepTimer.set(SleepTimerOption.EndOfItem, nowMs = 0L, itemId = "a")

        assertEquals(UpNextDecision.Hidden, steps.upNext(facts(), true, wallStart))
    }

    @Test
    fun `U7 the still-watching prompt on screen, no card`() {
        val (steps, _) = steps()

        assertEquals(
            UpNextDecision.Hidden,
            steps.upNext(facts(stillWatchingShown = true), true, wallStart),
        )
    }

    @Test
    fun `U8 with autoplay, a prompt due at the next advance hides the card, on the wall clock`() {
        val (steps, tracker) = steps(inactivityMs = HOUR_MS)

        assertEquals(UpNextDecision.Hidden, steps.upNext(facts(), true, wallStart + HOUR_MS))
        assertEquals(0, tracker.currentAutoAdvanceCount)
        val (fresh, _) = steps(inactivityMs = HOUR_MS)
        assertTrue(fresh.upNext(facts(), true, wallStart + HOUR_MS - 1) is UpNextDecision.Show)
    }

    @Test
    fun `U9 without autoplay, a prompt due at the next advance does not hide the card`() {
        val (steps, _) = steps(autoAdvanceThreshold = 1)

        assertEquals(
            UpNextDecision.Show(secondsLeft = null, fractionLeft = null),
            steps.upNext(facts(), autoPlay = false, wallNowMs = wallStart),
        )
    }

    @Test
    fun `U10 an unknown duration, no card`() {
        val (steps, _) = steps()

        assertEquals(UpNextDecision.Hidden, steps.upNext(facts(durationMs = null), true, wallStart))
    }

    @Test
    fun `U11 a countdown that runs out in an outro advances once, through the prompt`() {
        val (steps, tracker) = steps(inactivityMs = HOUR_MS)
        // An outro from 60 s, while the prompt is not due yet.
        val outro = facts(outroStartMs = 60_000L)

        assertEquals(
            UpNextDecision.Show(secondsLeft = 15, fractionLeft = 1f),
            steps.upNext(outro.copy(positionMs = 60_000L), true, wallStart),
        )
        assertEquals(
            UpNextDecision.Advance,
            steps.upNext(outro.copy(positionMs = 75_000L), true, wallStart),
        )
        assertEquals(
            UpNextDecision.Hidden,
            steps.upNext(outro.copy(positionMs = 76_000L), true, wallStart),
        )
        // The caller then calls advance, which may ask: here the hour ran out meanwhile.
        assertEquals(
            Advance.AskStillWatching(monotonicNow + PROMPT_SECONDS * 1000L),
            steps.advanceFrom("a", true, wallStart + HOUR_MS, monotonicNow),
        )
        assertEquals(1, tracker.currentAutoAdvanceCount)
    }

    @Test
    fun `U12 with the card turned off, no card and no countdown, with or without autoplay`() {
        val (steps, _) = steps()
        val outro = facts(outroStartMs = 60_000L)

        for (autoPlay in listOf(true, false)) {
            assertEquals(
                UpNextDecision.Hidden,
                steps.upNext(facts().copy(cardTurnedOn = false), autoPlay, wallStart),
            )
        }
        // In an outro the countdown would have run out here; turned off, it never advances.
        assertEquals(
            UpNextDecision.Hidden,
            steps.upNext(outro.copy(positionMs = 75_000L, cardTurnedOn = false), true, wallStart),
        )
        // The end of the item goes on as autoplay says.
        assertEquals(AtEnd.NeedsAutoPlay(endedItemId = "a"), steps.atEnd("a", hasNextItem = true))
    }

    @Test
    fun `O8 with the card turned off, an outro skip to the next item follows autoplay`() {
        val (steps, _) = steps()
        val card =
            steps.upNext(
                facts(outroStartMs = 60_000L, positionMs = 60_000L).copy(cardTurnedOn = false),
                true,
                wallStart,
            )

        assertEquals(AfterOutroUpNext.NeedsAutoPlay, steps.afterOutroUpNext(card, "a"))
        assertEquals(SkipTarget.NextItem, steps.outroTarget(autoPlay = true))
    }

    // The outro skip: updateCurrentSegment's AutoSkip.

    @Test
    fun `O1 a skip to a position is done at once, whatever the sleep timer`() {
        val (steps, _) = steps()
        sleepTimer.set(SleepTimerOption.EndOfItem, nowMs = 0L, itemId = "a")

        assertEquals(
            OutroSkip.Skip(SkipTarget.SeekTo(30_000L)),
            steps.atOutroSkip(SkipTarget.SeekTo(30_000L)),
        )
    }

    @Test
    fun `O2 the sleep timer takes an outro skip to the next item`() {
        val (steps, _) = steps()
        sleepTimer.set(SleepTimerOption.EndOfItem, nowMs = 0L, itemId = "a")

        assertEquals(OutroSkip.SleepTimerStops, steps.atOutroSkip(SkipTarget.NextItem))
    }

    @Test
    fun `O3 an outro skip to the next item updates the card first`() {
        val (steps, _) = steps()

        assertEquals(OutroSkip.UpdateUpNextFirst, steps.atOutroSkip(SkipTarget.NextItem))
    }

    @Test
    fun `O4 a card that counts down takes the outro over`() {
        val (steps, _) = steps()
        val card =
            steps.upNext(facts(outroStartMs = 60_000L, positionMs = 60_000L), true, wallStart)

        assertEquals(AfterOutroUpNext.CountdownTakesOver, steps.afterOutroUpNext(card, "a"))
    }

    @Test
    fun `O5 a card without a countdown leaves the skip to autoplay, which is off`() {
        val (steps, _) = steps()
        val card =
            steps.upNext(facts(outroStartMs = 60_000L, positionMs = 60_000L), false, wallStart)

        assertEquals(AfterOutroUpNext.NeedsAutoPlay, steps.afterOutroUpNext(card, "a"))
        assertEquals(SkipTarget.EndItem, steps.outroTarget(autoPlay = false))
    }

    @Test
    fun `O6 a cancelled card ends the item`() {
        val (steps, _) = steps()
        upNext.cancel("a")
        val card =
            steps.upNext(facts(outroStartMs = 60_000L, positionMs = 60_000L), true, wallStart)

        assertEquals(UpNextDecision.Hidden, card)
        assertEquals(
            AfterOutroUpNext.Skip(SkipTarget.EndItem),
            steps.afterOutroUpNext(card, itemId = "a"),
        )
    }

    @Test
    fun `O7 looks wrong - a prompt due at the next advance lets the outro skip go on unasked`() {
        val (steps, tracker) = steps(autoAdvanceThreshold = 1)
        val card =
            steps.upNext(facts(outroStartMs = 60_000L, positionMs = 60_000L), true, wallStart)

        assertEquals(UpNextDecision.Hidden, card)
        assertEquals(AfterOutroUpNext.NeedsAutoPlay, steps.afterOutroUpNext(card, "a"))
        assertEquals(SkipTarget.NextItem, steps.outroTarget(autoPlay = true))
        assertEquals(0, tracker.currentAutoAdvanceCount)
    }

    @Test
    fun `O8 looks wrong - a countdown that ran out at the outro skip's tick skips again`() {
        val (steps, _) = steps()

        assertEquals(
            AfterOutroUpNext.NeedsAutoPlay,
            steps.afterOutroUpNext(UpNextDecision.Advance, "a"),
        )
        assertEquals(SkipTarget.NextItem, steps.outroTarget(autoPlay = true))
    }

    @Test
    fun `O9 the outro target is the next item with autoplay and the end of the item without`() {
        val (steps, _) = steps()

        assertEquals(SkipTarget.NextItem, steps.outroTarget(autoPlay = true))
        assertEquals(SkipTarget.EndItem, steps.outroTarget(autoPlay = false))
    }

    // Play after the sleep timer stopped at the end: continueAfterSleepTimerEnd.

    @Test
    fun `S1 play at the end of the same item goes on to the next one, autoplay unread`() {
        val (steps, _) = steps()

        assertTrue(steps.resumeAfterSleepTimer("a", "a", 98_000L, 100_000L, hasNextItem = true))
    }

    @Test
    fun `S2 play after a seek back of more than two seconds plays on`() {
        val (steps, _) = steps()

        assertFalse(steps.resumeAfterSleepTimer("a", "a", 97_999L, 100_000L, hasNextItem = true))
    }

    @Test
    fun `S3 play on another item plays on`() {
        val (steps, _) = steps()

        assertFalse(steps.resumeAfterSleepTimer("a", "b", 100_000L, 100_000L, hasNextItem = true))
    }

    @Test
    fun `S4 play at the end of the last item plays on`() {
        val (steps, _) = steps()

        assertFalse(steps.resumeAfterSleepTimer("a", "a", 100_000L, 100_000L, hasNextItem = false))
    }

    @Test
    fun `S5 play with an unknown duration plays on`() {
        val (steps, _) = steps()

        assertFalse(steps.resumeAfterSleepTimer("a", "a", 100_000L, null, hasNextItem = true))
    }

    private companion object {
        const val PROMPT_SECONDS = 30
        const val HOUR_MS = 3_600_000L
    }
}
