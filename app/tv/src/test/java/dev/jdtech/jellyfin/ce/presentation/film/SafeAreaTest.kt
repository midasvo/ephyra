package dev.jdtech.jellyfin.ce.presentation.film

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocusable
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.paging.PagingData
import dev.jdtech.jellyfin.ce.ui.TvPosterSizes
import dev.jdtech.jellyfin.ce.ui.TvSafeArea
import dev.jdtech.jellyfin.core.presentation.dummy.dummyMovie
import dev.jdtech.jellyfin.core.presentation.posters.LocalPosterSize
import dev.jdtech.jellyfin.domain.catalog.model.PosterSize
import dev.jdtech.jellyfin.domain.common.model.InterfaceSize
import dev.jdtech.jellyfin.domain.common.model.toItemId
import dev.jdtech.jellyfin.film.presentation.home.HomeState
import dev.jdtech.jellyfin.film.presentation.library.LibraryState
import dev.jdtech.jellyfin.models.HomeItem
import dev.jdtech.jellyfin.presentation.theme.FindroidTheme
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.flowOf
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.junit.jupiter.RobolectricExtension

/** #423: text stays above the bottom of the TV safe area (5 %, 27 dp) on a 960 x 540 dp screen. */
@ExtendWith(RobolectricExtension::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w960dp-h540dp")
class SafeAreaTest {
    private val safeBottom: Dp = 540.dp - TvSafeArea.vertical(InterfaceSize.LARGE)

    private val title = "The Great St. Louis Bank Robbery"
    private val movies =
        (0 until 6).map {
            dummyMovie.copy(id = UUID(0, it.toLong()).toString().toItemId(), name = "$title $it")
        }

    private fun assertAboveSafeBottom(bottom: Dp, what: String) {
        assertTrue(
            bottom <= safeBottom,
            message = "$what ends at $bottom, below the safe area ($safeBottom)",
        )
    }

    /**
     * Robolectric's text metrics are not the device's, so this checks the cause instead of pixels:
     * a Home card's title gets one line (two lines of a poster row end at 525 dp on a 1080p TV, one
     * line at 501 dp; at font scale 1.3, 534 and 507 dp).
     */
    @Test
    fun homeCardTitleIsOneLine() = runComposeUiTest {
        setContent {
            FindroidTheme {
                HomeScreenLayout(
                    state =
                        HomeState(
                            suggestionsSection =
                                HomeItem.Suggestions(
                                    id = UUID(1, 0).toString().toItemId(),
                                    items = movies,
                                ),
                            isLoading = false,
                        ),
                    refreshed = true,
                    onAction = {},
                )
            }
        }
        waitForIdle()
        val card = hasAnyAncestor(hasTestTag(homeCardTag(movies[0].id)))
        onNode(card and isFocusable()).assertIsFocused()

        // The poster without an image shows the name too: the title is the one below it.
        val title =
            onAllNodes(card and hasText("$title 0"), useUnmergedTree = true)
                .fetchSemanticsNodes()
                .maxBy { it.boundsInRoot.bottom }
        val layouts = mutableListOf<TextLayoutResult>()
        title.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        assertEquals(1, layouts.single().layoutInput.maxLines)
    }

    @Test
    fun libraryCounterStaysInTheSafeArea() = runComposeUiTest {
        setContent {
            FindroidTheme {
                LibraryScreenLayout(
                    libraryName = "Movies",
                    state = LibraryState(items = flowOf(PagingData.from(movies))),
                    onAction = {},
                )
            }
        }
        waitForIdle()
        val counter = onNodeWithText("1\n/ ${movies.size}")
        assertAboveSafeBottom(counter.getBoundsInRoot().bottom, "The position counter")
    }

    /**
     * #1453: it was over the titles of the last column when the grid had narrow columns. With real
     * text widths, which the counter's place depends on.
     */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun libraryCounterStaysOffTheLastColumn() = assertCounterOffTheLastColumn(1_200)

    /** Five digits in a larger system font are wider than the room beside the grid. */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun aWideLibraryCounterStaysOffTheLastColumn() =
        assertCounterOffTheLastColumn(12_000, fontScale = 1.3f)

    private fun assertCounterOffTheLastColumn(count: Int, fontScale: Float = 1f) =
        runComposeUiTest {
            val many =
                (0 until count).map {
                    dummyMovie.copy(
                        id = UUID(2, it.toLong()).toString().toItemId(),
                        name = "Movie $it",
                    )
                }
            setContent {
                FindroidTheme {
                    CompositionLocalProvider(
                        LocalPosterSize provides PosterSize.SMALL,
                        LocalDensity provides Density(LocalDensity.current.density, fontScale),
                    ) {
                        LibraryScreenLayout(
                            libraryName = "Movies",
                            state = LibraryState(items = flowOf(PagingData.from(many))),
                            onAction = {},
                        )
                    }
                }
            }
            waitForIdle()
            val columns = TvPosterSizes.gridColumns(PosterSize.SMALL, InterfaceSize.LARGE)
            val lastCard = onNodeWithTag(libraryCardTag(many[columns - 1].id)).getBoundsInRoot()
            val counter = onNodeWithTag(COUNTER_TAG).getBoundsInRoot()
            assertTrue(
                counter.left >= lastCard.right,
                message =
                    "the counter starts at ${counter.left}, the last card ends at ${lastCard.right}",
            )
            assertTrue(counter.right <= 960.dp - TvSafeArea.horizontal(InterfaceSize.LARGE))
        }
}
