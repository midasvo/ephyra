package dev.jdtech.jellyfin.ce.ui

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.jdtech.jellyfin.domain.catalog.model.PosterSize
import dev.jdtech.jellyfin.domain.common.model.InterfaceSize
import dev.jdtech.jellyfin.ui.components.Direction
import kotlin.math.roundToInt

/**
 * CE (#1240): the card widths and grid columns of the TV app for each [PosterSize]. Medium is the
 * size the app always had.
 *
 * The numbers here are for a 1080p TV at the Large interface size: 960×540 dp, an 80 dp rail and a
 * 48 dp safe area on each side. Small then fits about 8 posters in a Home row, and Home's hero and
 * row titles get smaller too ([TvHomeSizes]), so the posters of the row below the focused one are
 * in view as well. There is no Large: a row of Medium posters already just fits under the 200 dp
 * hero. At a smaller [InterfaceSize] (#1451) the screen has more dp and everything here fits with
 * room to spare.
 */
object TvPosterSizes {
    /** The width of a card of [direction] at [size]. */
    fun cardWidth(direction: Direction, size: PosterSize): Dp =
        when (size) {
            PosterSize.SMALL ->
                when (direction) {
                    Direction.HORIZONTAL -> 160.dp
                    Direction.VERTICAL -> 90.dp
                }
            PosterSize.MEDIUM ->
                when (direction) {
                    Direction.HORIZONTAL -> 260.dp
                    Direction.VERTICAL -> 150.dp
                }
        }

    /** The width of a card's image over its height. */
    fun aspectRatio(direction: Direction): Float =
        when (direction) {
            Direction.HORIZONTAL -> 1.77f
            Direction.VERTICAL -> 0.66f
        }

    /**
     * The number of columns of a library or collection grid at [size]. The grid fills the width of
     * the screen, so the cards only get smaller with [interfaceSize] when there are more of them
     * (#1451): 5, 6 and 7 at Medium, 7, 8 and 9 at Small.
     */
    fun gridColumns(size: PosterSize, interfaceSize: InterfaceSize): Int {
        val atLarge =
            when (size) {
                PosterSize.SMALL -> 7
                PosterSize.MEDIUM -> 5
            }
        return (atLarge / interfaceSize.factor).roundToInt()
    }
}

/**
 * CE (#1240): the hero and row title sizes of TV Home for each [PosterSize]. Medium is the Home the
 * app always had.
 *
 * At Small, the focused row and the posters of the row below it fit between the hero and the bottom
 * safe area of a 1080p TV, also at the Large interface size, where there is least room (540 dp
 * high, 27 dp safe area at the bottom). From the top of the screen, that takes the hero, two row
 * titles with their 8 dp gap, the focused row (a 1.5× poster, 8 dp, one title line of about 22 dp),
 * the 16 dp between rows and the next row's poster: [SMALL_HOME_FITS] checks the sum. The hero
 * drops its overview and shows the title on one line.
 */
object TvHomeSizes {
    /**
     * The height of the hero at the top of Home; the rows start below it. The safe area at its top
     * takes more dp at a smaller [interfaceSize] (#1451), and the hero gets those on top, so its
     * text keeps its room.
     */
    fun heroHeight(size: PosterSize, interfaceSize: InterfaceSize): Dp {
        val atLarge =
            when (size) {
                PosterSize.SMALL -> 120.dp
                PosterSize.MEDIUM -> 200.dp
            }
        return atLarge + TvSafeArea.vertical(interfaceSize) -
            TvSafeArea.vertical(InterfaceSize.LARGE)
    }

    /** The space under the hero's text, above the first row. */
    fun heroBottomPadding(size: PosterSize): Dp =
        when (size) {
            PosterSize.SMALL -> 8.dp
            PosterSize.MEDIUM -> 16.dp
        }

    /** The height the hero's logo or title may take. */
    fun heroTitleMaxHeight(size: PosterSize): Dp =
        when (size) {
            PosterSize.SMALL -> 36.dp
            PosterSize.MEDIUM -> 80.dp
        }

    /** The lines the hero's title may take when there's no logo. */
    fun heroTitleMaxLines(size: PosterSize): Int =
        when (size) {
            PosterSize.SMALL -> 1
            PosterSize.MEDIUM -> 2
        }

    /** Whether the hero shows the overview of the focused item. */
    fun heroShowsOverview(size: PosterSize): Boolean = size == PosterSize.MEDIUM

    /** The height of a row's title. */
    fun rowTitleHeight(size: PosterSize): Dp =
        when (size) {
            PosterSize.SMALL -> 28.dp
            PosterSize.MEDIUM -> 36.dp
        }

    /**
     * The padding under the last row of Home on a screen [screenHeight] high, so that row can
     * scroll up to the hero like the others (#1453). [lastRow] is the direction of its cards.
     *
     * It leaves out the text under the cards, whose height follows the font. The padding is that
     * much more than needed, which does not show: the list stops where the focused row meets the
     * hero.
     */
    fun rowsBottomPadding(
        screenHeight: Dp,
        size: PosterSize,
        interfaceSize: InterfaceSize,
        lastRow: Direction,
    ): Dp {
        val poster = TvPosterSizes.cardWidth(lastRow, size) / TvPosterSizes.aspectRatio(lastRow)
        val rows =
            screenHeight - heroHeight(size, interfaceSize) - TvSafeArea.vertical(interfaceSize)
        return (rows - rowTitleHeight(size) - ROW_TITLE_GAP - poster).coerceAtLeast(0.dp)
    }

    private val ROW_TITLE_GAP = 8.dp

    /**
     * What the hero, two row titles and two posters may take together at Small, in dp, at the Large
     * interface size: 540 high, less the 27 dp bottom safe area, the gaps (8 dp under each row
     * title, 16 dp between rows) and the title line under a poster (8 dp and about 22 dp). The
     * other interface sizes have more dp for the same rows.
     */
    internal const val SMALL_HOME_FITS = 540 - 27 - 8 - 8 - 16 - 8 - 22
}
