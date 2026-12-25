package dev.jdtech.jellyfin.ce.presentation.film

import android.app.Application
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import dev.jdtech.jellyfin.ce.ui.components.TV_LOAD_ERROR_RETRY_TAG
import dev.jdtech.jellyfin.ce.ui.components.TV_LOAD_ERROR_TAG
import dev.jdtech.jellyfin.film.presentation.collection.CollectionState
import dev.jdtech.jellyfin.presentation.theme.FindroidTheme
import java.io.IOException
import kotlin.test.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.annotation.Config
import org.robolectric.junit.jupiter.RobolectricExtension

/**
 * #1352: a collection that failed to load said "This collection does not contain any media". It
 * shows the error with Retry, as the other TV pages do; an empty collection still says it is empty.
 */
@ExtendWith(RobolectricExtension::class)
@Config(sdk = [34], application = Application::class)
class CollectionLoadErrorTest {
    private val empty = "This collection does not contain any media"

    @Test
    fun aFailedLoadShowsTheErrorWithRetry() = runComposeUiTest {
        var retries = 0
        setContent {
            FindroidTheme {
                CollectionScreenLayout(
                    collectionName = "Marvel",
                    state = CollectionState(isLoading = false, error = IOException("no route")),
                    onItemClick = {},
                    onRetry = { retries++ },
                )
            }
        }
        waitForIdle()

        onNode(hasTestTag(TV_LOAD_ERROR_TAG)).assertExists()
        onNode(hasText(empty, substring = true)).assertDoesNotExist()
        onNode(hasTestTag(TV_LOAD_ERROR_RETRY_TAG)).assertIsFocused()
        onNode(hasTestTag(TV_LOAD_ERROR_RETRY_TAG)).performKeyInput {
            pressKey(Key.DirectionCenter)
        }
        assertEquals(1, retries)
    }

    @Test
    fun anEmptyCollectionStillSaysItIsEmpty() = runComposeUiTest {
        setContent {
            FindroidTheme {
                CollectionScreenLayout(
                    collectionName = "Marvel",
                    state = CollectionState(isLoading = false),
                    onItemClick = {},
                    onRetry = {},
                )
            }
        }
        waitForIdle()

        onNode(hasText(empty, substring = true)).assertExists()
        onNode(hasTestTag(TV_LOAD_ERROR_TAG)).assertDoesNotExist()
    }
}
