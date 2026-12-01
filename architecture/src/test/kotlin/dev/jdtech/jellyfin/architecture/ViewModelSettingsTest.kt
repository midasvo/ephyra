package dev.jdtech.jellyfin.architecture

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * R23 (#969). A view model says in its constructor which settings it reads: no view model outside
 * `settings` names `AppPreferences`, and none takes a `Context` (`Context`, `Application`,
 * `@ApplicationContext` or `AndroidViewModel`). Settings come through the ports of `application`
 * (`PlayerSettings`, `DetailPageSettings`, `HomeSettings`, `CurrentServerSelection`, …), which
 * `core` implements over the preferences (`AppPreferencesPorts.kt`). What a view model used a
 * `Context` for becomes a port of its own: a string or a message (`PlayerTexts`), a file
 * (`StorageVolumes`, `PlayerDevice`), a permission (`RuntimePermissions`).
 *
 * `settings` is the one place that knows every preference: its screens edit them. Before #969, 14
 * view models outside it took `AppPreferences` and 4 of them a `Context`.
 *
 * A view model file is a production file that declares a class annotated `@HiltViewModel` or
 * extending `ViewModel()`. The whole file is checked, so a `Context` passed to one function counts
 * too. A text check, as R17: an import, the full name and the simple name all count; comments do
 * not. No baseline.
 */
class ViewModelSettingsTest {

    @Test
    fun `R23 no view model outside settings takes AppPreferences or a Context`() {
        val viewModels =
            ProjectTree.productionKotlinFiles
                .mapValues { (_, file) -> UuidBoundaryTest.withoutComments(file.readText()) }
                .filterValues(::declaresViewModel)
        assertTrue(
            viewModels.keys.any { it.endsWith("/PlayerViewModel.kt") } &&
                viewModels.keys.any { it.endsWith("/SettingsViewModel.kt") },
            "R23 does not see PlayerViewModel and SettingsViewModel, so it looks for view models " +
                "the wrong way: ${viewModels.keys}",
        )
        assertTrue(
            viewModels.any { (path, code) ->
                path.startsWith("$ALLOWED/") && forbiddenNames(code).isNotEmpty()
            },
            "No view model of settings names AppPreferences or a Context, so the rule looks for " +
                "the wrong text",
        )

        val violations =
            viewModels
                .filterKeys { !it.startsWith("$ALLOWED/") }
                .mapValues { (_, code) -> forbiddenNames(code) }
                .filterValues { it.isNotEmpty() }
        assertTrue(
            violations.isEmpty(),
            violations.entries.joinToString("\n") { (path, names) ->
                "$path names ${names.joinToString()}. A view model outside settings reads the " +
                    "settings through a port of application (PlayerSettings, HomeSettings, …, " +
                    "implemented in core's AppPreferencesPorts.kt) and asks Android through a " +
                    "port for what it needs (a string, a file, a permission), never a Context (R23)."
            },
        )
    }

    /** The scanner finds a view model and each forbidden name in code only. */
    @Test
    fun `R23 finds view models and the names they must not use`() {
        val hilt =
            """
            @HiltViewModel
            class AViewModel @Inject constructor(private val prefs: AppPreferences) : ViewModel()
            """
                .trimIndent()
        val plain = "class B(private val app: Application) : ViewModel() {}\n"
        val android = "class C(app: Application) : AndroidViewModel(app)\n"
        val notOne = "class Helper(private val context: Context)\n"

        assertEquals(
            listOf(true, true, true, false),
            listOf(hilt, plain, android, notOne).map(::declaresViewModel),
        )
        assertEquals(listOf("AppPreferences"), forbiddenNames(hilt))
        assertEquals(listOf("Application"), forbiddenNames(plain))
        assertEquals(listOf("Application", "AndroidViewModel"), forbiddenNames(android))
        assertEquals(
            listOf("Context", "ApplicationContext"),
            forbiddenNames(
                "import android.content.Context\n" +
                    "class D(@ApplicationContext private val context: Context) : ViewModel()\n"
            ),
        )
        assertEquals(
            emptyList(),
            forbiddenNames(
                "// AppPreferences and Context in a comment\n" +
                    "/** Read from [AppPreferences] before #969. */\n" +
                    "val a = withContext(Dispatchers.IO) { CoroutineContext.Key }\n" +
                    "class AppPreferencesHomeSettings\nval flags = ApplicationInfo.FLAG_DEBUGGABLE\n"
            ),
        )
    }

    private companion object {
        /** The module whose view models edit the preferences. */
        const val ALLOWED = "settings"

        val VIEW_MODEL = Regex("""@HiltViewModel\b|:\s*(Android)?ViewModel\s*\(""")

        val NAMES =
            listOf(
                "AppPreferences",
                "Context",
                "Application",
                "ApplicationContext",
                "AndroidViewModel",
            )

        fun declaresViewModel(code: String): Boolean = VIEW_MODEL.containsMatchIn(code)

        /** The names of [NAMES] that [code] uses, in the order of [NAMES]. */
        fun forbiddenNames(code: String): List<String> {
            val withoutComments = UuidBoundaryTest.withoutComments(code)
            return NAMES.filter { Regex("""\b$it\b""").containsMatchIn(withoutComments) }
        }
    }
}
