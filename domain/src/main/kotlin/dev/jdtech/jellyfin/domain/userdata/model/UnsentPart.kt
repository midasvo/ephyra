package dev.jdtech.jellyfin.domain.userdata.model

/**
 * CE (#1355): which part of a play state changed here and still has to reach the server. The sync
 * sends that part alone, because another device may have changed the rest since.
 *
 * [stored] is what the database holds. It must never change, and does not follow the order here.
 */
enum class UnsentPart(val stored: Int) {
    /**
     * The favourite and the progress. Also what a change of an unknown kind counts as, a row marked
     * by a build before schema 29 for one, and what a row with nothing to send holds.
     */
    EVERYTHING(0),

    /** The favourite alone. */
    FAVORITE(1),

    /** The played flag, the resume position and the last played date. */
    PROGRESS(2);

    /** What is to be sent when [other] changes too: two different parts are everything. */
    operator fun plus(other: UnsentPart): UnsentPart = if (this == other) this else EVERYTHING

    companion object {
        /** The part stored as [stored]; [EVERYTHING] for a value this build does not know. */
        fun of(stored: Int): UnsentPart = entries.firstOrNull { it.stored == stored } ?: EVERYTHING
    }
}
