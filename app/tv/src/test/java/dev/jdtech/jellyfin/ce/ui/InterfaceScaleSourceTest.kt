package dev.jdtech.jellyfin.ce.ui

import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test

/**
 * CE (#1451): what the interface size does not reach by itself. A window of its own (a dialog, a
 * popup) starts from the screen's density again, and the configuration's dp are the screen's, not
 * the scaled ones.
 *
 * It reads the lines of the TV app's sources, so it does not see a window that a composable of
 * another module or library opens, one under a name that [WINDOW] does not list, a qualified name
 * split over two lines, or an Android `Dialog` made without Compose.
 */
class InterfaceScaleSourceTest {
    private val root = File("src/main")
    private val sources =
        root
            .walkTopDown()
            .filter { it.extension == "kt" }
            .toList()
            .also {
                assertTrue(it.isNotEmpty(), message = "no sources in ${root.absolutePath}")
            }

    /** The files with a line that matches, as paths from the package `dev.jdtech.jellyfin`. */
    private fun filesWith(pattern: Regex): List<String> =
        sources
            .filter { file -> file.readLines().any { pattern.containsMatchIn(it) } }
            .map { it.relativeTo(root).invariantSeparatorsPath.removePrefix(PACKAGE) }
            .sorted()

    @Test
    fun `dialogs and popups go through TvDialog`() {
        assertEquals(listOf("ce/ui/components/TvDialog.kt"), filesWith(WINDOW))
    }

    @Test
    fun `the pattern sees every way to name a window`() {
        val windows =
            listOf(
                "import androidx.compose.ui.window.Dialog",
                "import androidx.compose.ui.window.Dialog as PlainDialog",
                "import androidx.compose.ui.window.Popup",
                "import androidx.compose.ui.window.*",
                "import androidx.compose.material3.*",
                "import androidx.compose.material.AlertDialog",
                "import androidx.compose.material3.BasicAlertDialog",
                "import androidx.compose.material3.DatePickerDialog",
                "import androidx.compose.material3.TimePickerDialog",
                "import androidx.compose.material3.DropdownMenu",
                "import androidx.compose.material3.ExposedDropdownMenuBox",
                "import androidx.compose.material3.ModalBottomSheet",
                "import androidx.compose.material3.TooltipBox",
                "    androidx.compose.ui.window.Dialog(onDismissRequest = {}) {}",
            )
        for (line in windows) assertTrue(WINDOW.containsMatchIn(line), message = line)

        val others =
            listOf(
                "import androidx.compose.ui.window.DialogProperties",
                "import androidx.compose.ui.window.PopupProperties",
                "import androidx.compose.material3.RadioButton",
                "import androidx.tv.material3.MaterialTheme",
                "import dev.jdtech.jellyfin.ce.ui.components.TvDialog",
            )
        for (line in others) assertFalse(WINDOW.containsMatchIn(line), message = line)
    }

    /** The screensaver is a composition of its own, outside the interface size. */
    @Test
    fun `only the screensaver works out sizes from the configuration`() {
        assertEquals(
            listOf("ce/presentation/screensaver/ScreensaverScreen.kt"),
            filesWith(Regex("""\b(screenWidthDp|screenHeightDp|smallestScreenWidthDp)\b""")),
        )
        assertEquals(
            listOf("MainActivity.kt", "ce/ui/InterfaceScale.kt"),
            filesWith(Regex("""\bProvideInterfaceSize\b""")),
        )
    }

    private companion object {
        const val PACKAGE = "java/dev/jdtech/jellyfin/"

        /**
         * A Compose window by its full name, in an import (also with `as`) or in the code, or an
         * import of everything in a package that has them.
         */
        val WINDOW =
            Regex(
                """androidx\.compose\.(ui\.window|material3?)\.""" +
                    """(\*|(?!(Dialog|Popup)Properties\b)""" +
                    """\w*(Dialog|Popup|DropdownMenu|BottomSheet|Tooltip)\w*)""",
            )
    }
}
