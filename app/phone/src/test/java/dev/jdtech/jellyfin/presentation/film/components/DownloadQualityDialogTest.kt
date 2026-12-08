package dev.jdtech.jellyfin.presentation.film.components

import android.app.Application
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.test.core.app.ApplicationProvider
import dev.jdtech.jellyfin.core.R as CoreR
import dev.jdtech.jellyfin.presentation.theme.FindroidTheme
import dev.jdtech.jellyfin.settings.domain.VideoQualities
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.annotation.Config
import org.robolectric.junit.jupiter.RobolectricExtension

/** #769: the download quality dialog offers the caps only where the server can transcode to one. */
@ExtendWith(RobolectricExtension::class)
@Config(sdk = [34], application = Application::class)
class DownloadQualityDialogTest {
    private val original =
        ApplicationProvider.getApplicationContext<Application>()
            .getString(CoreR.string.download_quality_original)
    private val caps = VideoQualities.bitrates.mapNotNull { VideoQualities.label(it) }

    private fun ComposeUiTest.shown(capped: Boolean): List<String> {
        setContent {
            FindroidTheme { DownloadQualityDialog(capped = capped, onSelect = {}, onDismiss = {}) }
        }
        waitForIdle()
        return (listOf(original) + caps).filter { label ->
            onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun `a server that caps downloads gets the original and every cap`() = runComposeUiTest {
        // The list scrolls, so only check what a lazy list has composed: the first rungs.
        val shown = shown(capped = true)
        assertEquals(original, shown.first())
        assertTrue(shown.size > 1, shown.toString())
        assertEquals(caps.take(shown.size - 1), shown.drop(1))
    }

    @Test
    fun `a server that cannot gets the original only`() = runComposeUiTest {
        assertEquals(listOf(original), shown(capped = false))
    }
}
