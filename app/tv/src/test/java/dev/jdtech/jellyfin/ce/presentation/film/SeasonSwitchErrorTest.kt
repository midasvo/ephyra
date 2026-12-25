package dev.jdtech.jellyfin.ce.presentation.film

import android.app.Application
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import dev.jdtech.jellyfin.ce.ui.components.TV_LOAD_ERROR_RETRY_TAG
import dev.jdtech.jellyfin.ce.ui.components.TV_LOAD_ERROR_TAG
import dev.jdtech.jellyfin.core.presentation.dummy.dummyEpisodes
import dev.jdtech.jellyfin.core.presentation.dummy.dummySeason
import dev.jdtech.jellyfin.domain.catalog.model.Season
import dev.jdtech.jellyfin.domain.common.model.toItemId
import dev.jdtech.jellyfin.film.presentation.episode.EpisodeState
import dev.jdtech.jellyfin.film.presentation.season.SeasonState
import dev.jdtech.jellyfin.presentation.theme.FindroidTheme
import java.io.IOException
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.annotation.Config
import org.robolectric.junit.jupiter.RobolectricExtension

/**
 * #1354: another season picked on the TV season page that failed to load left the old season on
 * screen with no message, and its chip did nothing on a second press. The page now shows the error
 * with Retry. A failed reload of the season that is shown changes nothing.
 */
@ExtendWith(RobolectricExtension::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w960dp-h540dp-television")
class SeasonSwitchErrorTest {
    private val seasons: List<Season> =
        (1..3).map {
            dummySeason.copy(id = UUID(4, it.toLong()).toString().toItemId(), name = "Season $it")
        }
    private val error = IOException("no route")
    private var retries = 0

    private fun ComposeUiTest.setSeason(switchFailed: Boolean) {
        val state =
            SeasonState(
                season = seasons[0],
                seriesSeasons = seasons,
                episodes = dummyEpisodes,
                isLoading = false,
                error = error,
            )
        setContent {
            FindroidTheme {
                SeasonScreenLayout(
                    state = state,
                    loadError = state.error,
                    onRetry = { retries++ },
                    episodes = state.episodes,
                    selection = EpisodeSelection(null),
                    episodeState = { EpisodeState() },
                    onSelectSeason = {},
                    onPlay = { _, _, _ -> },
                    onAction = {},
                    switchFailed = switchFailed,
                )
            }
        }
        waitForIdle()
    }

    @Test
    fun `a season switch that failed shows the error with Retry`() = runComposeUiTest {
        setSeason(switchFailed = true)

        onNodeWithTag(TV_LOAD_ERROR_TAG).assertExists()
        onNodeWithText("Season 1").assertDoesNotExist()
        onNodeWithTag(TV_LOAD_ERROR_RETRY_TAG).assertIsFocused()
        onNodeWithTag(TV_LOAD_ERROR_RETRY_TAG).performKeyInput { pressKey(Key.DirectionCenter) }
        assertEquals(1, retries)
    }

    @Test
    fun `a failed reload of the season that is shown keeps the page`() = runComposeUiTest {
        setSeason(switchFailed = false)

        onNodeWithTag(TV_LOAD_ERROR_TAG).assertDoesNotExist()
        onNodeWithText("Season 1").assertExists()
    }

    @Test
    fun `only another season than the one shown counts as a failed switch`() {
        fun failed(error: Throwable?, errorFor: String?, shown: String?, asked: String?) =
            seasonSwitchFailed(error, errorFor, shown, asked)

        assertTrue(failed(error, errorFor = "b", shown = "a", asked = "b"))
        assertFalse(failed(error, errorFor = "a", shown = "a", asked = "a"))
        assertFalse(failed(null, errorFor = "b", shown = "a", asked = "b"))
        // Opened from an episode: no season asked for yet, or none shown yet.
        assertFalse(failed(error, errorFor = null, shown = "a", asked = null))
        assertFalse(failed(error, errorFor = "b", shown = null, asked = "b"))
    }

    @Test
    fun `an error left by an earlier load is not the next chip's`() {
        // A reload of the season that is shown failed; then another chip is pressed, and its load
        // has not started yet.
        assertFalse(
            seasonSwitchFailed(
                error,
                errorSeasonId = "a",
                shownSeasonId = "a",
                askedSeasonId = "b",
            ),
        )
        // A switch to b failed; then c is pressed.
        assertFalse(
            seasonSwitchFailed(
                error,
                errorSeasonId = "b",
                shownSeasonId = "a",
                askedSeasonId = "c",
            ),
        )
    }

    @Test
    fun `the Retry of a failed switch keeps the page until the season is there`() {
        // Loading b after its switch failed, a still shown: the spinner, not season a again.
        assertTrue(retryingSwitch("b", shownSeasonId = "a", askedSeasonId = "b", isLoading = true))
        // b is there.
        assertFalse(retryingSwitch("b", shownSeasonId = "b", askedSeasonId = "b", isLoading = true))
        // Nothing loads: the error page or the season that is shown, never a spinner that stays.
        assertFalse(
            retryingSwitch("b", shownSeasonId = "a", askedSeasonId = "b", isLoading = false),
        )
        // No failed switch, or another season asked for since.
        assertFalse(
            retryingSwitch(null, shownSeasonId = "a", askedSeasonId = "b", isLoading = true),
        )
        assertFalse(retryingSwitch("b", shownSeasonId = "a", askedSeasonId = "c", isLoading = true))
    }
}
