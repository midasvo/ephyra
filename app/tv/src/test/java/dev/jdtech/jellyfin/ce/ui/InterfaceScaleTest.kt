package dev.jdtech.jellyfin.ce.ui

import android.app.Application
import android.content.res.Configuration
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.jdtech.jellyfin.ce.presentation.player.playerOverlayPadding
import dev.jdtech.jellyfin.ce.ui.components.TvDialog
import dev.jdtech.jellyfin.domain.common.model.InterfaceSize
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.junit.jupiter.RobolectricExtension

/** CE (#1451): the density at each interface size, and what does not follow it. */
@ExtendWith(RobolectricExtension::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w960dp-h540dp-television-xhdpi")
class InterfaceScaleTest {
    private val screen = Density(density = 2f, fontScale = 1.3f)

    @Test
    fun `the factor goes over the density and the font scale passes through`() {
        assertSame(screen, interfaceDensity(screen, InterfaceSize.LARGE))
        val normal = interfaceDensity(screen, InterfaceSize.NORMAL)
        assertEquals(1.7f, normal.density, absoluteTolerance = 0.001f)
        assertEquals(1.3f, normal.fontScale)
        val compact = interfaceDensity(screen, InterfaceSize.COMPACT)
        assertEquals(1.5f, compact.density, absoluteTolerance = 0.001f)
        assertEquals(1.3f, compact.fontScale)
    }

    /**
     * Since Android 14 large text grows less than small text. The scaled density gets that from
     * Compose: `Density(density, fontScale)` looks the font scale up in the same table as
     * `Density(context)`. This fails if either of them turns linear.
     */
    @Test
    fun `text keeps the system's font scaling curve`() {
        val application = RuntimeEnvironment.getApplication()
        val configuration = Configuration(application.resources.configuration)
        configuration.fontScale = 2f
        val screen = Density(application.createConfigurationContext(configuration))
        assertEquals(2f, screen.fontScale)

        for (size in InterfaceSize.entries) {
            val scaled = interfaceDensity(screen, size)
            fun growth(text: TextUnit) = with(scaled) { text.toDp() }.value / text.value
            assertTrue(growth(30.sp) < growth(12.sp) - 0.1f, message = "$size is linear")
            for (text in listOf(12.sp, 18.sp, 30.sp, 56.sp)) {
                assertEquals(
                    with(screen) { text.toPx() } * size.factor,
                    with(scaled) { text.toPx() },
                    absoluteTolerance = 0.01f,
                    message = "$text at $size",
                )
            }
        }
    }

    /** The skip button, the "Up next" card and the controls stay out of the outer 5%. */
    @Test
    fun `the player's overlay keeps the safe area at every size`() = runComposeUiTest {
        setContent {
            for (size in InterfaceSize.entries) {
                ProvideInterfaceSize(size) {
                    Box(Modifier.fillMaxSize().padding(playerOverlayPadding).testTag(size.name))
                }
            }
        }
        // Its own 32 dp above and below, until the safe area takes more.
        val vertical =
            mapOf(
                InterfaceSize.LARGE to 64f,
                InterfaceSize.NORMAL to 54.4f,
                InterfaceSize.COMPACT to 54f,
            )
        for (size in InterfaceSize.entries) {
            val box = pixels(size.name)
            assertPixels(96f, box.left)
            assertPixels(1824f, box.right)
            assertPixels(vertical.getValue(size), box.top)
            assertPixels(1080f - vertical.getValue(size), box.bottom)
        }
    }

    /** 96 px and 54 px of 1920x1080. */
    @Test
    fun `the safe area is the same part of the screen at every size`() {
        for (size in InterfaceSize.entries) {
            val density = interfaceDensity(Density(2f), size)
            with(density) {
                assertEquals(96f, TvSafeArea.horizontal(size).toPx(), absoluteTolerance = 0.01f)
                assertEquals(54f, TvSafeArea.vertical(size).toPx(), absoluteTolerance = 0.01f)
            }
        }
    }

    @Test
    fun `the safe area in a composition follows the size`() = runComposeUiTest {
        val heights = mutableMapOf<InterfaceSize, Float>()
        setContent {
            for (size in InterfaceSize.entries) {
                ProvideInterfaceSize(size) {
                    heights[size] = with(LocalDensity.current) { TvSafeArea.height.toPx() }
                    Box(Modifier.fillMaxSize().tvSafeAreaPadding().testTag(size.name))
                }
            }
        }
        for (size in InterfaceSize.entries) {
            val box = pixels(size.name)
            assertPixels(96f, box.left)
            assertPixels(54f, box.top)
            assertPixels(1824f, box.right)
            assertPixels(1026f, box.bottom)
            assertEquals(972f, heights.getValue(size), absoluteTolerance = 0.1f)
        }
    }

    @Test
    fun `a size inside another one is not applied twice`() = runComposeUiTest {
        setContent {
            ProvideInterfaceSize(InterfaceSize.COMPACT) {
                ProvideInterfaceSize(InterfaceSize.COMPACT) {
                    Box(Modifier.size(100.dp).testTag("box"))
                }
            }
        }
        assertPixels(150f, pixels("box").width)
    }

    @Test
    fun `a dialog has the size of the screen that opens it`() = runComposeUiTest {
        setContent {
            ProvideInterfaceSize(InterfaceSize.COMPACT) {
                TvDialog(onDismissRequest = {}) { Box(Modifier.size(100.dp).testTag("dialog")) }
            }
        }
        assertPixels(150f, pixels("dialog").height)
    }

    /** In pixels: the bounds in dp are in the dp of the node itself, which are scaled. */
    private fun ComposeUiTest.pixels(tag: String): Rect =
        onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    private fun assertPixels(expected: Float, actual: Float) {
        assertEquals(expected, actual, absoluteTolerance = 1f)
    }
}
