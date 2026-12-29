package dev.jdtech.jellyfin.ce.presentation.film

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import dev.jdtech.jellyfin.ce.ui.ProvideInterfaceSize
import dev.jdtech.jellyfin.core.presentation.dummy.dummyMovie
import dev.jdtech.jellyfin.core.presentation.posters.LocalPosterSize
import dev.jdtech.jellyfin.domain.catalog.model.PosterSize
import dev.jdtech.jellyfin.domain.common.model.InterfaceSize
import dev.jdtech.jellyfin.domain.common.model.toItemId
import dev.jdtech.jellyfin.film.presentation.home.HomeState
import dev.jdtech.jellyfin.models.HomeItem
import dev.jdtech.jellyfin.presentation.theme.FindroidTheme
import java.util.UUID
import kotlin.math.roundToInt
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.junit.jupiter.RobolectricExtension

/** #1456: Home's hero title shows the whole "y" of "Chernobyl", which Small posters cut off. */
@ExtendWith(RobolectricExtension::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class, qualifiers = "w960dp-h540dp-xhdpi")
class HeroTitleTest {
    private val movie = dummyMovie.copy(id = UUID(0, 0).toString().toItemId(), name = "Chernobyl")

    @Test fun `whole letters at every size`() = assertWholeLetters(PosterSize.entries)

    /** The letters stay as large as they are. At 1.3 a 36 sp title does not grow, at 2 it would. */
    @Test
    fun `whole letters at Small with a larger system font`() {
        RuntimeEnvironment.setFontScale(2f)
        assertWholeLetters(listOf(PosterSize.SMALL))
    }

    private fun assertWholeLetters(posterSizes: List<PosterSize>) = runComposeUiTest {
        var sizes by mutableStateOf(InterfaceSize.LARGE to posterSizes.first())
        setContent {
            key(sizes) {
                FindroidTheme {
                    ProvideInterfaceSize(sizes.first) {
                        CompositionLocalProvider(LocalPosterSize provides sizes.second) {
                            HomeScreenLayout(
                                state =
                                    HomeState(
                                        suggestionsSection =
                                            HomeItem.Suggestions(
                                                id = UUID(1, 0).toString().toItemId(),
                                                items = listOf(movie),
                                            ),
                                        isLoading = false,
                                    ),
                                refreshed = true,
                                onAction = {},
                            )
                        }
                    }
                }
            }
        }
        for (interfaceSize in InterfaceSize.entries) {
            for (posterSize in posterSizes) {
                sizes = interfaceSize to posterSize
                waitForIdle()
                val title =
                    onNode(
                        hasText(movie.name) and hasAnyAncestor(hasTestTag("ce_home_hero")),
                        useUnmergedTree = true,
                    )
                val layouts = mutableListOf<TextLayoutResult>()
                title
                    .fetchSemanticsNode()
                    .config[SemanticsActions.GetTextLayoutResult]
                    .action
                    ?.invoke(layouts)
                if (posterSize == PosterSize.SMALL) {
                    // One line of 36 dp letters, however large the system font is.
                    val density =
                        RuntimeEnvironment.getApplication().resources.displayMetrics.density
                    val line = 1.26f * 36 * density * interfaceSize.factor
                    val height = layouts.single().size.height
                    assertTrue(
                        height <= line + 1,
                        message = "$interfaceSize: the line is $height px, more than $line",
                    )
                }
                val baseline = layouts.single().firstBaseline.roundToInt()
                val pixels = title.captureToImage().toPixelMap()

                // The tail of the "y" is about a fifth of the font size, and the capital "C" is
                // 0.7 of it: a tail that is cut off is shorter than a quarter of the capital.
                val capital = baseline - pixels.inkRows().first()
                val tail = pixels.inkRows().last() - baseline
                assertTrue(
                    tail >= capital / 4 && pixels.inkRows().last() < pixels.height - 1,
                    message =
                        "$interfaceSize $posterSize: the tail is $tail px, the capital $capital " +
                            "px, the title ${pixels.height} px",
                )
            }
        }
    }

    /** The rows of the title with a letter in them. */
    private fun PixelMap.inkRows(): List<Int> =
        (0 until height).filter { y -> (0 until width).any { x -> this[x, y].luminance() > 0.5f } }
}
