package dev.jdtech.jellyfin.domain.userdata.model

/**
 * The play state of one item for one user (#898): whether it was played, whether it is a favourite,
 * where to resume and when it was last played. The rules that change it are here and nowhere else;
 * the repository and the sync read a row, ask this class what to write and what to send, and do the
 * I/O. Times are parameters, in epoch milliseconds: nothing here reads a clock.
 *
 * Every method returns the state to write. The local database holds one for each downloaded item
 * (`UserDataEntity` in `data`); for an item without a row there is nothing to write.
 */
data class PlayState(
    val played: Boolean,
    val favorite: Boolean,
    val positionTicks: Long,
    /** When the item was last played, in epoch milliseconds; null when unknown. */
    val lastPlayedMillis: Long?,
) {
    /**
     * CE (#1054): whether there is a position to resume from, which is what puts an item in
     * Continue Watching. A stop that counts as played leaves none ([PlayStop.of]).
     */
    val hasResumePosition: Boolean
        get() = positionTicks > 0

    /**
     * A played mark made at [at] clears the resume position (#1169) and takes [at] as its date.
     *
     * CE (#1358): the date is what the sync compares (`mergeWithServer`), so it has to say when the
     * mark was made. Until #1358 a mark kept the date the row had, as Jellyfin does for a mark it
     * gets itself, and a mark that could not be sent lost to any play elsewhere since that old
     * date, also one from before the mark. See [markedAt] for a date later than [at], and
     * [afterPlayedReport] for what follows the request.
     */
    fun markedPlayed(at: Long): PlayState =
        copy(played = true, positionTicks = 0L, lastPlayedMillis = markedAt(at))

    /**
     * After the request of a played mark that wrote [marked] over [before]: when it [reached] the
     * server and [before] had a date, that date is back, as the server keeps its own date for a
     * played mark (CE #633), so the row says what the server says. Nothing is written (null) when
     * the mark did not get there (its time stays for the sync), when there was no date, or when the
     * row changed since the mark.
     */
    fun afterPlayedReport(reached: Boolean, before: PlayState?, marked: PlayState?): PlayState? {
        val date = before?.lastPlayedMillis
        return if (reached && this == marked && date != null) copy(lastPlayedMillis = date)
        else null
    }

    /**
     * An unplayed mark taken at [markedAt], the time before the request is sent (CE #635): a
     * request that fails only after a timeout must not make the mark look later than a play
     * elsewhere meanwhile.
     *
     * The date is the mark's own time (#1358) until the server has the mark: the sync sends the
     * mark, which cannot clear the server's date, and with its date the sync sees the mark is later
     * than the play it undoes, here or elsewhere. See [afterUnplayedReport] for what follows the
     * request.
     *
     * The resume position is cleared, as the server clears its own for an unplayed mark (#1358):
     * kept, a mark sent by the sync put this device's old position over a later one from another
     * device.
     */
    fun markedUnplayed(markedAt: Long): PlayState =
        copy(played = false, positionTicks = 0L, lastPlayedMillis = markedAt(markedAt))

    /**
     * CE (#1358): the date of a mark made at [at]. Never earlier than the date the row has: a mark
     * is made over the state it changes, and a phone whose clock is behind the server's must not
     * lose its mark to that very state.
     */
    private fun markedAt(at: Long): Long = maxOf(at, lastPlayedMillis ?: at)

    /**
     * After the request of an unplayed mark: when it [reached] the server, the last-played date is
     * cleared, as the server clears its own for an unplayed mark (CE #633). Otherwise nothing is
     * written (null): the date stays for the sync.
     */
    fun afterUnplayedReport(reached: Boolean): PlayState? =
        if (reached) copy(lastPlayedMillis = null) else null

    /** A favourite mark, or its removal. Nothing else changes. */
    fun withFavorite(favorite: Boolean): PlayState = copy(favorite = favorite)

    /**
     * A progress report at [positionTicks], made at [at]. CE (#633): the date is sent along if this
     * progress has to be synced later.
     */
    fun progressed(positionTicks: Long, at: Long): PlayState =
        copy(positionTicks = positionTicks, lastPlayedMillis = at)

    /**
     * A playback stop at [at] that writes [stop] (see [PlayStop.of]): its position, its played flag
     * when it has one, and the date (CE #633), which is sent along if the stop has to be synced
     * later.
     */
    fun stopped(stop: PlayStop, at: Long): PlayState =
        copy(
            positionTicks = stop.positionTicks,
            played = stop.played ?: played,
            lastPlayedMillis = at,
        )
}
