package dev.jdtech.jellyfin.application.playback.service

import dev.jdtech.jellyfin.application.log.port.AppLog
import dev.jdtech.jellyfin.application.playback.port.SeriesTrackPreferences
import dev.jdtech.jellyfin.application.server.port.CurrentAccount
import dev.jdtech.jellyfin.domain.common.model.ItemId
import dev.jdtech.jellyfin.domain.common.model.UserId
import dev.jdtech.jellyfin.domain.playback.model.SeriesTrackPreference
import dev.jdtech.jellyfin.domain.playback.rule.StoredChoice
import dev.jdtech.jellyfin.domain.playback.rule.TrackCandidate
import dev.jdtech.jellyfin.domain.playback.rule.fullSubtitleTrack
import dev.jdtech.jellyfin.domain.playback.rule.matchSeriesTrack
import dev.jdtech.jellyfin.domain.playback.rule.seriesTrackChoice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async

/**
 * The kinds of track a choice is kept for.
 *
 * @property storedType the number a saved choice has for it ([SeriesTrackPreference.trackType]):
 *   media3's `C.TRACK_TYPE_AUDIO` and `C.TRACK_TYPE_TEXT`, which the rows saved before #970 hold.
 */
enum class TrackKind(val storedType: Int) {
    AUDIO(1),
    SUBTITLE(3);

    companion object {
        /** The kind a saved choice of [storedType] is for, or null for a type no choice keeps. */
        fun ofStored(storedType: Int): TrackKind? = entries.firstOrNull {
            it.storedType == storedType
        }
    }
}

/**
 * A track picked by hand, to apply again when an item's stream is loaded: the track [choice]
 * describes, or, when it is null, the [kind] turned off.
 */
data class TrackPick(val kind: TrackKind, val choice: StoredChoice?)

/** A saved choice as a pick; null for a track type no choice keeps. */
internal fun SeriesTrackPreference.toTrackPick(): TrackPick? =
    TrackKind.ofStored(trackType)?.let {
        TrackPick(it, if (disabled) null else StoredChoice(language, title, positionInLanguage))
    }

/**
 * Names the tracks a choice was applied to: the item, and how many audio and subtitle tracks it
 * had. The choice is applied once per key, so again when the item gets more tracks: mpv lists an
 * item's subtitle files after the tracks of its stream.
 */
internal fun trackPreferenceKey(itemId: String, selectableTracks: Int): String =
    "$itemId:$selectableTracks"

/**
 * CE (#596): the tracks picked by hand in items without a series, such as a movie, for as long as
 * the player is open. A series has its saved choice ([SeriesTrackPreference]); a movie had nothing,
 * so it went back to its default tracks whenever its stream was loaded again: on a quality switch,
 * and on an audio switch while the server transcodes.
 */
internal class SessionTrackPicks {
    private val picks = HashMap<ItemId, MutableMap<TrackKind, TrackPick>>()

    /** Keeps [pick] for [itemId], in place of an earlier pick of the same kind. */
    fun remember(itemId: ItemId, pick: TrackPick) {
        picks.getOrPut(itemId) { LinkedHashMap() }[pick.kind] = pick
    }

    /** Drops the pick of [kind] for [itemId]: the item's own default applies again. */
    fun forget(itemId: ItemId, kind: TrackKind) {
        picks[itemId]?.remove(kind)
    }

    fun of(itemId: ItemId): List<TrackPick> = picks[itemId]?.values?.toList().orEmpty()
}

/**
 * An item as the track choice sees it: a series' episode, or an item without one. [audioLanguage]
 * is the audio language to start it in when nothing was picked for it: with "Original language" as
 * the preferred audio language, the item's own (#1215). Null leaves it to the player's preferred
 * language and the file's defaults.
 */
data class TrackedItem(
    val itemId: ItemId,
    val seriesId: ItemId?,
    val audioLanguage: String? = null,
)

/** What the player does with the tracks of an item, see [TrackPreferences.onTracks]. */
sealed interface TracksChoice {
    /**
     * The kinds whose selection goes back to the global behaviour (no override, not off) before
     * anything is applied. Not audio while the item plays an audio pick that cannot be found again
     * ([TrackPreferences.remember], #1343).
     */
    val reset: List<TrackKind>

    /** Nothing to apply: back to the global behaviour (no override, no track type off). */
    data object Reset : TracksChoice {
        override val reset: List<TrackKind> = TrackKind.entries
    }

    /** Nothing to apply, and the audio stays as it was picked by hand (#1343). */
    data object ResetSubtitles : TracksChoice {
        override val reset: List<TrackKind> = listOf(TrackKind.SUBTITLE)
    }

    /**
     * The picks to apply after the reset. [ready] is true when they are known now: then they go in
     * with the reset, as one track selection; otherwise the reset goes in at once and the picks
     * once [picks] returns.
     */
    class Apply
    internal constructor(
        private val series: Deferred<List<SeriesTrackPreference>>?,
        private val session: List<TrackPick>,
        private val start: List<TrackPick> = emptyList(),
        private val noAudioPickSince: () -> Boolean = { true },
        override val reset: List<TrackKind> = TrackKind.entries,
        private val subtitleLanguage: String? = null,
        private val noSubtitlePickSince: () -> Boolean = { true },
    ) : TracksChoice {
        val ready: Boolean = series?.isCompleted ?: true

        /**
         * What [picks] select among the tracks [candidates] lists per kind ([trackSelections]). CE
         * (#1444, ADR 0006): when they select no subtitle and turn none off, also the full subtitle
         * track in the preferred subtitle language, where the engine could start a partial one
         * ([fullSubtitleTrack]). So also when the series' saved subtitle is not in this file. Not
         * when a subtitle was picked by hand (or turned off) while the series' choice was read:
         * that pick is in place already.
         */
        fun selections(
            picks: List<TrackPick>,
            candidates: (TrackKind) -> List<TrackCandidate>,
        ): List<TrackSelection> {
            val selections = trackSelections(picks, candidates)
            if (
                subtitleLanguage == null ||
                    !noSubtitlePickSince() ||
                    selections.any { it.kind == TrackKind.SUBTITLE }
            ) {
                return selections
            }
            val full = fullSubtitleTrack(candidates(TrackKind.SUBTITLE), subtitleLanguage)
            return selections +
                listOfNotNull(full?.let { TrackSelection.Select(TrackKind.SUBTITLE, it) })
        }

        /**
         * The series' saved choice, read back from the store, or the picks of this session; then
         * the item's start language (#1215) for a kind neither has a pick of. When audio was picked
         * by hand (or turned off) while the series' choice was read, no audio pick: the one by hand
         * is in place already, and the choice read is the one from before it. Nor when the audio is
         * not reset ([reset]).
         */
        suspend fun picks(): List<TrackPick> {
            val picks = series?.await()?.mapNotNull { it.toTrackPick() } ?: session
            if (!noAudioPickSince() || TrackKind.AUDIO !in reset) {
                return picks.filter { it.kind != TrackKind.AUDIO }
            }
            return picks + start.filter { pick -> picks.none { it.kind == pick.kind } }
        }
    }
}

/** How a pick is applied to an item's tracks, see [trackSelections]. */
sealed interface TrackSelection {
    val kind: TrackKind

    /** Turn [kind] off. */
    data class Off(override val kind: TrackKind) : TrackSelection

    /** Select the track at [index] of the item's candidates of [kind], and turn it on. */
    data class Select(override val kind: TrackKind, val index: Int) : TrackSelection
}

/**
 * What [picks] select among the tracks [candidates] lists per kind, in the order of [picks]: a pick
 * of no track turns subtitles off (never audio); a choice selects the track it matches, and one
 * that matches none is left out. [candidates] is asked when a pick needs it.
 */
fun trackSelections(
    picks: List<TrackPick>,
    candidates: (TrackKind) -> List<TrackCandidate>,
): List<TrackSelection> = picks.mapNotNull { pick ->
    val choice = pick.choice
    if (choice == null) {
        if (pick.kind == TrackKind.SUBTITLE) TrackSelection.Off(pick.kind) else null
    } else {
        matchSeriesTrack(choice, candidates(pick.kind))?.let {
            TrackSelection.Select(pick.kind, it)
        }
    }
}

/**
 * #970 (step 16): the audio and subtitle tracks a player chooses on its own, and what it remembers
 * of a track picked by hand: for the rest of a series, saved per user (#296, #580), or, in an item
 * without a series, for as long as the player is open (#596). The player resets its track selection
 * and applies the picks ([onTracks], [trackSelections]); matching media3's track groups to
 * candidates stays in the player. The audio a transcode is asked for is [TranscodeAudio]'s.
 *
 * Called on the main thread only, like the player: its state has no lock. [scope] is the player's;
 * the saves and reads run in it on [io].
 */
class TrackPreferences(
    private val saved: SeriesTrackPreferences,
    private val account: CurrentAccount,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val log: AppLog,
    /** CE (#1444): the preferred subtitle language as the settings have it now, or null. */
    private val subtitleLanguage: () -> String? = { null },
) {
    /**
     * The item whose audio and subtitle choice was last applied, and how many audio and subtitle
     * tracks it had then ([trackPreferenceKey]), so it happens once per set of tracks. CE (#596):
     * mpv lists the subtitle files of an item after the tracks of the stream, and a choice for one
     * of those found nothing to select when it was applied to the first list only.
     */
    private var appliedKey: String? = null

    /**
     * CE (#296): the playing series' saved audio and subtitle choice, read from the store while its
     * first item buffers. See [seriesChoice].
     */
    private var series: Pair<ItemId, Deferred<List<SeriesTrackPreference>>>? = null

    /** CE (#596): the tracks picked by hand in an item without a series, such as a movie. */
    private val sessionPicks = SessionTrackPicks()

    /** CE (#1215): how many audio tracks were picked by hand, see [TracksChoice.Apply.picks]. */
    private var audioPicks = 0

    /** CE (#1444): how many subtitles were picked by hand, see [TracksChoice.Apply.selections]. */
    private var subtitlePicks = 0

    /**
     * CE (#1343): the item whose audio was picked by hand in a way that cannot be applied again: a
     * track with neither a language nor a title, or audio off. Until its streams are replaced
     * ([tracksReplaced]) or another item plays, new tracks of that item leave its audio alone: mpv
     * adds a subtitle file from the device to the file that plays, and the track list that follows
     * put the audio back on the default track.
     */
    private var audioKeptFor: ItemId? = null

    /**
     * Reads the saved choice of [seriesId] alongside buffering, so it is there when the tracks are.
     */
    fun readAhead(seriesId: ItemId) {
        seriesChoice(seriesId)
    }

    /**
     * The tracks of the item [mediaId] changed, to [selectableTracks] audio and subtitle tracks;
     * [item] is the player's item for it, if it has one. Null when these tracks had their choice
     * applied already. Otherwise the player resets the track selection to the global behaviour
     * first, so a choice made in an earlier episode or series does not carry over, and then applies
     * what the result says.
     */
    fun onTracks(mediaId: String, selectableTracks: Int, item: TrackedItem?): TracksChoice? {
        val key = trackPreferenceKey(mediaId, selectableTracks)
        if (key == appliedKey) return null
        // CE (#1343): more tracks for the streams that play. Not the item's first tracks, and not
        // fewer: the item was started again, and mpv lists the stream's own tracks first.
        val sameStreams =
            appliedKey?.let {
                it.substringBeforeLast(':') == mediaId &&
                    (it.substringAfterLast(':').toIntOrNull() ?: Int.MAX_VALUE) < selectableTracks
            } == true
        appliedKey = key
        val keepAudio = sameStreams && item != null && item.itemId == audioKeptFor
        if (!keepAudio) audioKeptFor = null
        val reset = if (keepAudio) listOf(TrackKind.SUBTITLE) else TrackKind.entries
        val preferences = item?.seriesId?.let { seriesChoice(it) }
        // CE (#596): an item without a series has the picks of this session instead.
        val session =
            if (item != null && item.seriesId == null) sessionPicks.of(item.itemId) else emptyList()
        // CE (#1215): the item's own audio language, when nothing was picked for it.
        val start =
            item?.audioLanguage?.let {
                listOf(TrackPick(TrackKind.AUDIO, StoredChoice(it, null, null)))
            } ?: emptyList()
        // CE (#1444): the full subtitle track of the preferred language, when nothing was picked.
        val subtitleLanguage = subtitleLanguage()
        if (
            preferences == null && session.isEmpty() && start.isEmpty() && subtitleLanguage == null
        ) {
            return if (keepAudio) TracksChoice.ResetSubtitles else TracksChoice.Reset
        }
        val audioPicksNow = audioPicks
        val subtitlePicksNow = subtitlePicks
        return TracksChoice.Apply(
            preferences,
            session,
            start,
            { audioPicks == audioPicksNow },
            reset,
            subtitleLanguage,
            { subtitlePicks == subtitlePicksNow },
        )
    }

    /**
     * The player lists no audio or subtitle track: nothing plays, or an item without either, which
     * gets no [onTracks]. An audio pick kept for the item before it (#1343) ends here, so it is not
     * there again when that item comes back with more tracks.
     */
    fun noTracks() {
        audioKeptFor = null
    }

    /**
     * The player's items have new streams: their choice is applied again when their tracks come.
     */
    fun tracksReplaced() {
        appliedKey = null
        audioKeptFor = null
    }

    /**
     * Remembers the track of [kind] at [index] of [candidates], picked by hand in [item]: for the
     * rest of the series, or, in an item without a series (CE, #596), for as long as the player is
     * open. Without that a movie fell back to its default tracks on every reload of the stream: a
     * quality switch, or an audio switch while the server transcodes. -1 is the kind turned off.
     */
    fun remember(item: TrackedItem, kind: TrackKind, candidates: List<TrackCandidate>, index: Int) {
        // CE (#1215): also audio turned off, which is not remembered but is still a pick.
        if (kind == TrackKind.AUDIO) audioPicks++ else subtitlePicks++
        val choice = if (index == -1) null else seriesTrackChoice(candidates, index)
        // CE (#1343): an audio pick that is not remembered stays while the item's streams do.
        if (kind == TrackKind.AUDIO) audioKeptFor = item.itemId.takeIf { choice == null }
        // Only subtitles can be remembered as off. Silent audio for a whole series is never wanted.
        if (index == -1 && kind != TrackKind.SUBTITLE) return
        val seriesId = item.seriesId
        if (seriesId == null) {
            // A track with neither a language nor a title cannot be found again after a reload.
            if (index != -1 && choice == null) {
                sessionPicks.forget(item.itemId, kind)
            } else {
                sessionPicks.remember(item.itemId, TrackPick(kind, choice))
            }
            return
        }
        val userId = signedInUserId() ?: return
        val preference =
            if (index == -1) {
                SeriesTrackPreference(userId, seriesId, kind.storedType, disabled = true)
            } else {
                if (choice == null) return
                SeriesTrackPreference(
                    userId,
                    seriesId,
                    kind.storedType,
                    disabled = false,
                    language = choice.language,
                    title = choice.title,
                    positionInLanguage = choice.positionInLanguage,
                )
            }
        // Also the choice for the series' next items, read back once written (#296).
        series =
            seriesId to
                scope.async(io) {
                    try {
                        saved.saveSeriesTrackPreference(preference)
                    } catch (e: Exception) {
                        log.error(e)
                    }
                    read(seriesId)
                }
    }

    /**
     * Waits until the series' choice of [item] is written and read back, so a request made after it
     * finds it. An item without a series has nothing to wait for.
     */
    suspend fun awaitSaved(item: TrackedItem) {
        if (item.seriesId != null) series?.second?.await()
    }

    /**
     * The saved choice for [seriesId], read on [io] once per series and kept for its next items.
     * Null without a logged-in user. A read error gives no choice, as if none was saved.
     */
    private fun seriesChoice(seriesId: ItemId): Deferred<List<SeriesTrackPreference>>? {
        series?.let { (id, preferences) -> if (id == seriesId) return preferences }
        if (signedInUserId() == null) return null
        val preferences = scope.async(io) { read(seriesId) }
        series = seriesId to preferences
        return preferences
    }

    /**
     * The signed-in user, or null without one: the repository throws then, and the player keeps no
     * track choice.
     */
    private fun signedInUserId(): UserId? =
        try {
            account.getUserId()
        } catch (_: IllegalStateException) {
            null
        }

    private suspend fun read(seriesId: ItemId): List<SeriesTrackPreference> =
        try {
            saved.getSeriesTrackPreferences(seriesId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.error(e)
            emptyList()
        }
}
