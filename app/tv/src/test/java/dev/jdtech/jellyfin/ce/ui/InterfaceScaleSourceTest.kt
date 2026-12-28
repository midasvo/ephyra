package dev.jdtech.jellyfin.ce.ui

import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

/**
 * CE (#1451): what the interface size does not reach by itself. A window of its own (a dialog, a
 * popup) starts from the screen's density again, and the configuration's dp are the screen's, not
 * the scaled ones.
 */
class InterfaceScaleSourceTest {
    private val sources =
        File("src/main/java")
            .walkTopDown()
            .filter { it.extension == "kt" }
            .toList()
            .also {
                assertTrue(
                    it.isNotEmpty(),
                    message = "no sources in ${File("src/main/java").absolutePath}",
                )
            }

    private fun filesWith(pattern: Regex): List<String> =
        sources
            .filter { file -> file.readLines().any { pattern.containsMatchIn(it) } }
            .map { it.name }
            .sorted()

    @Test
    fun `dialogs and popups go through TvDialog`() {
        val windows =
            Regex(
                """^import androidx\.compose\.(ui\.window\.(Dialog|Popup)|material3\.\w*""" +
                    """(AlertDialog|DropdownMenu|BottomSheet|Tooltip\w*))$""",
            )
        assertEquals(listOf("TvDialog.kt"), filesWith(windows))
    }

    /** The screensaver is a composition of its own, outside the interface size. */
    @Test
    fun `only the screensaver works out sizes from the configuration`() {
        assertEquals(
            listOf("ScreensaverScreen.kt"),
            filesWith(Regex("""\b(screenWidthDp|screenHeightDp|smallestScreenWidthDp)\b""")),
        )
        assertEquals(
            listOf("InterfaceScale.kt", "MainActivity.kt"),
            filesWith(Regex("""\bProvideInterfaceSize\b""")),
        )
    }
}
