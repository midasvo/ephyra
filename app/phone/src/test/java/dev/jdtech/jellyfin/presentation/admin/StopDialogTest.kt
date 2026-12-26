package dev.jdtech.jellyfin.presentation.admin

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.test.core.app.ApplicationProvider
import dev.jdtech.jellyfin.admin.R as AdminR
import dev.jdtech.jellyfin.presentation.theme.FindroidTheme
import kotlin.test.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.annotation.Config
import org.robolectric.junit.jupiter.RobolectricExtension

/** #1379: the question before a stream is stopped names what plays, who plays it and where. */
@ExtendWith(RobolectricExtension::class)
@Config(sdk = [34], application = Application::class)
class StopDialogTest {
    private val stop =
        ApplicationProvider.getApplicationContext<Application>()
            .getString(AdminR.string.ce_admin_stop)

    @Test
    fun `it names the stream, and stops it only when confirmed`() = runComposeUiTest {
        var confirmed = 0
        setContent {
            FindroidTheme {
                StopDialog(previewStreams.first(), onConfirm = { confirmed++ }, onDismiss = {})
            }
        }

        onNodeWithText("Example Show").assertIsDisplayed()
        onNodeWithText("S1 E1 · Pilot").assertIsDisplayed()
        onNodeWithText("Robin · Living room · Ephyra").assertIsDisplayed()
        assertEquals(0, confirmed)

        onNode(hasText(stop) and hasClickAction()).performClick()
        assertEquals(1, confirmed)
    }
}
