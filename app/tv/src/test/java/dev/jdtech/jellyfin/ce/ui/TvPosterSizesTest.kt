package dev.jdtech.jellyfin.ce.ui

import androidx.compose.ui.unit.dp
import dev.jdtech.jellyfin.domain.catalog.model.PosterSize
import dev.jdtech.jellyfin.domain.common.model.InterfaceSize
import dev.jdtech.jellyfin.ui.components.Direction
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

/** CE (#1240): Medium keeps the sizes the TV app always had; Small fits more. */
class TvPosterSizesTest {

    @Test
    fun `Medium keeps the card widths and columns from before the setting`() {
        assertEquals(260.dp, TvPosterSizes.cardWidth(Direction.HORIZONTAL, PosterSize.MEDIUM))
        assertEquals(150.dp, TvPosterSizes.cardWidth(Direction.VERTICAL, PosterSize.MEDIUM))
        assertEquals(5, TvPosterSizes.gridColumns(PosterSize.MEDIUM, InterfaceSize.LARGE))
    }

    @Test
    fun `Small cards are narrower and its grids have more columns`() {
        for (direction in Direction.entries) {
            assertTrue(
                TvPosterSizes.cardWidth(direction, PosterSize.SMALL) <
                    TvPosterSizes.cardWidth(direction, PosterSize.MEDIUM),
                message = "$direction",
            )
        }
        assertTrue(
            TvPosterSizes.gridColumns(PosterSize.SMALL, InterfaceSize.LARGE) >
                TvPosterSizes.gridColumns(PosterSize.MEDIUM, InterfaceSize.LARGE),
        )
    }

    /** CE (#1451) */
    @Test
    fun `a smaller interface size gives the grids more columns`() {
        fun columns(size: PosterSize) =
            InterfaceSize.entries.associateWith { TvPosterSizes.gridColumns(size, it) }

        assertEquals(
            mapOf(
                InterfaceSize.LARGE to 5,
                InterfaceSize.NORMAL to 6,
                InterfaceSize.COMPACT to 7,
            ),
            columns(PosterSize.MEDIUM),
        )
        assertEquals(
            mapOf(
                InterfaceSize.LARGE to 7,
                InterfaceSize.NORMAL to 8,
                InterfaceSize.COMPACT to 9,
            ),
            columns(PosterSize.SMALL),
        )
    }

    @Test
    fun `Medium keeps the Home hero and row titles from before the setting`() {
        assertEquals(200.dp, TvHomeSizes.heroHeight(PosterSize.MEDIUM, InterfaceSize.LARGE))
        assertEquals(16.dp, TvHomeSizes.heroBottomPadding(PosterSize.MEDIUM))
        assertEquals(80.dp, TvHomeSizes.heroTitleMaxHeight(PosterSize.MEDIUM))
        assertEquals(2, TvHomeSizes.heroTitleMaxLines(PosterSize.MEDIUM))
        assertTrue(TvHomeSizes.heroShowsOverview(PosterSize.MEDIUM))
        assertEquals(36.dp, TvHomeSizes.rowTitleHeight(PosterSize.MEDIUM))
    }

    /** CE (#1451): the hero without the safe area above it. */
    @Test
    fun `the Home hero's text keeps its room at every interface size`() {
        for (size in InterfaceSize.entries) {
            val room = TvHomeSizes.heroHeight(PosterSize.MEDIUM, size) - TvSafeArea.vertical(size)
            assertEquals(173f, room.value, absoluteTolerance = 0.01f, message = "$size")
        }
    }

    /** CE (#1453) */
    @Test
    fun `the last Home row can move up to the hero at every size`() {
        for (interfaceSize in InterfaceSize.entries) {
            for (size in PosterSize.entries) {
                for (direction in Direction.entries) {
                    val screen = 540.dp / interfaceSize.factor
                    val rows =
                        screen -
                            TvHomeSizes.heroHeight(size, interfaceSize) -
                            TvSafeArea.vertical(interfaceSize)
                    val ratio = if (direction == Direction.VERTICAL) 0.66f else 1.77f
                    // The title, its gap and the poster: the least a row is high.
                    val row =
                        TvHomeSizes.rowTitleHeight(size) +
                            8.dp +
                            TvPosterSizes.cardWidth(direction, size) / ratio
                    val padding =
                        TvHomeSizes.rowsBottomPadding(screen, size, interfaceSize, direction)
                    assertEquals(
                        maxOf(rows, row).value,
                        (row + padding).value,
                        absoluteTolerance = 0.01f,
                        message = "$interfaceSize $size $direction",
                    )
                }
            }
        }
    }

    @Test
    fun `a screen without room under the hero gets no negative padding`() {
        assertEquals(
            0.dp,
            TvHomeSizes.rowsBottomPadding(
                screenHeight = 270.dp,
                size = PosterSize.MEDIUM,
                interfaceSize = InterfaceSize.LARGE,
                lastRow = Direction.VERTICAL,
            ),
        )
    }

    @Test
    fun `at Small the posters of the next row fit under the focused row on a 1080p TV`() {
        val size = PosterSize.SMALL
        val poster = TvPosterSizes.cardWidth(Direction.VERTICAL, size) * 1.5f
        val used =
            TvHomeSizes.heroHeight(size, InterfaceSize.LARGE) +
                TvHomeSizes.rowTitleHeight(size) * 2 +
                poster * 2
        assertTrue(used <= TvHomeSizes.SMALL_HOME_FITS.dp, message = "$used")
        assertFalse(TvHomeSizes.heroShowsOverview(size))
    }
}
