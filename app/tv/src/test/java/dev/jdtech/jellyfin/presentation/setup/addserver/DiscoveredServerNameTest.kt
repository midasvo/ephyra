package dev.jdtech.jellyfin.presentation.setup.addserver

import android.app.Application
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.v2.runComposeUiTest
import dev.jdtech.jellyfin.presentation.setup.components.DiscoveredServerItem
import dev.jdtech.jellyfin.presentation.theme.FindroidTheme
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.annotation.Config
import org.robolectric.junit.jupiter.RobolectricExtension

/** #1399: the card of a server found on the network says its name, and says it once. */
@ExtendWith(RobolectricExtension::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w960dp-h540dp")
class DiscoveredServerNameTest {
    @Test
    fun `the card carries the server's name`() = runComposeUiTest {
        setContent { FindroidTheme { DiscoveredServerItem(name = "Living room") } }

        onNodeWithContentDescription("Living room").assertHasClickAction()
        onAllNodesWithText("Living room").assertCountEquals(0)
    }
}
