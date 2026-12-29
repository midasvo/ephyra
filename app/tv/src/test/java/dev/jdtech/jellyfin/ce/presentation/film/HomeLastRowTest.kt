package dev.jdtech.jellyfin.ce.presentation.film

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isFocusable
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.Density
import dev.jdtech.jellyfin.ce.ui.ProvideInterfaceSize
import dev.jdtech.jellyfin.ce.ui.TvHomeSizes
import dev.jdtech.jellyfin.ce.ui.interfaceDensity
import dev.jdtech.jellyfin.core.presentation.dummy.dummyHomeView
import dev.jdtech.jellyfin.core.presentation.dummy.dummyMovie
import dev.jdtech.jellyfin.core.presentation.posters.LocalPosterSize
import dev.jdtech.jellyfin.domain.catalog.model.PosterSize
import dev.jdtech.jellyfin.domain.common.model.InterfaceSize
import dev.jdtech.jellyfin.domain.common.model.toItemId
import dev.jdtech.jellyfin.film.presentation.home.HomeState
import dev.jdtech.jellyfin.presentation.theme.FindroidTheme
import java.util.UUID
import kotlin.test.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.annotation.Config
import org.robolectric.junit.jupiter.RobolectricExtension

/** #1453: the last row of Home moves up to the hero when it has focus, like the rows above it. */
@ExtendWith(RobolectricExtension::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w960dp-h540dp")
class HomeLastRowTest {
    private fun id(high: Long, low: Int) = UUID(high, low.toLong()).toString().toItemId()

    private fun rows(count: Int) =
        List(count) { row ->
            dummyHomeView.copy(
                view =
                    dummyHomeView.view.copy(
                        id = id(1, row),
                        name = "Library $row",
                        items = listOf(dummyMovie.copy(id = id(2, row), name = "Movie $row")),
                    ),
            )
        }

    @Test fun `with four rows`() = assertLastRowUnderTheHero(4)

    @Test fun `with two rows`() = assertLastRowUnderTheHero(2)

    @Test fun `with one row`() = assertLastRowUnderTheHero(1)

    private fun assertLastRowUnderTheHero(count: Int) = runComposeUiTest {
        var sizes by mutableStateOf(InterfaceSize.LARGE to PosterSize.MEDIUM)
        setContent {
            key(sizes) {
                FindroidTheme {
                    ProvideInterfaceSize(sizes.first) {
                        CompositionLocalProvider(LocalPosterSize provides sizes.second) {
                            HomeScreenLayout(
                                state = HomeState(views = rows(count), isLoading = false),
                                refreshed = true,
                                onAction = {},
                            )
                        }
                    }
                }
            }
        }
        val card = hasAnyAncestor(hasTestTag(homeCardTag(id(2, count - 1)))) and isFocusable()
        for (interfaceSize in InterfaceSize.entries) {
            for (posterSize in PosterSize.entries) {
                sizes = interfaceSize to posterSize
                waitForIdle()
                onNodeWithTag("ce_home_rows").performScrollToIndex(count - 1)
                onNode(card).requestFocus()
                waitForIdle()
                onNode(card).assertIsFocused()

                val hero =
                    with(interfaceDensity(Density(1f), interfaceSize)) {
                        TvHomeSizes.heroHeight(posterSize, interfaceSize).toPx()
                    }
                val title =
                    onNodeWithText("Library ${count - 1}", substring = true)
                        .fetchSemanticsNode()
                        .positionInRoot
                assertEquals(
                    hero,
                    title.y,
                    absoluteTolerance = 1.5f,
                    message = "$interfaceSize $posterSize",
                )
            }
        }
    }
}
