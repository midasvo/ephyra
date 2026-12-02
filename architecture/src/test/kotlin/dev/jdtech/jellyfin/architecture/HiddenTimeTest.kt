package dev.jdtech.jellyfin.architecture

import com.lemonappdev.konsist.api.Konsist
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * R26 (#1104, ADR 0003). No hidden time in the pure modules: no production file of `domain` names
 * `Dispatchers` or reads a clock (`System.currentTimeMillis`, `System.nanoTime`, the `now()` of the
 * `java.time` types, `Clock.system…`, `TimeSource.Monotonic`), and a file of `application` names
 * them only as the default value of a constructor parameter. So every service takes its dispatcher
 * and its clock from the one who builds it, and a test runs it under `runTest`, in virtual time,
 * with a clock of its own. `delay` and `withTimeout` are fine: virtual time covers them. Imports,
 * comments and strings do not count. No baseline: it starts at zero.
 *
 * `MediaRepositoryImpl` named `Dispatchers.IO` and the system clock itself until #1104; it takes
 * both now, and `MediaRepositoryModule` in `core` passes them.
 */
class HiddenTimeTest {

    @Test
    fun `R26 domain names no dispatcher and no clock, application only as a constructor default`() {
        val violations = MODULES.flatMap { (module, defaultsAllowed) ->
            val files =
                ProjectTree.productionKotlinFiles.filterKeys { it.startsWith("$module/src/") }
            assertTrue(files.isNotEmpty(), "No production Kotlin file under $module")
            violationsIn(files, defaultsAllowed).map { (path, name) -> "$path names $name" }
        }
        assertTrue(
            violations.isEmpty(),
            violations.joinToString("\n") +
                "\nNo hidden time in domain and application (R26): take the dispatcher or the " +
                "clock (`() -> Long`) as a constructor parameter, and let the composition root " +
                "(a Hilt module) pass Dispatchers.IO or System::currentTimeMillis. In " +
                "application the parameter may default to it; in domain it may not.",
        )
    }

    /**
     * The rule reads the code, not its imports, comments or strings, and in `application` it passes
     * a name in a constructor default and nothing else.
     */
    @Test
    fun `R26 finds a dispatcher and a clock outside a constructor default`() {
        val tripleQuote = "\"\"\""
        val text =
            """
            package dev.jdtech.jellyfin.fixture

            import kotlinx.coroutines.Dispatchers
            import java.time.LocalDateTime

            // Dispatchers.IO in a comment
            /* System.currentTimeMillis() in a block comment */
            class Service(
                private val io: CoroutineDispatcher = Dispatchers.IO,
                private val clock: () -> Long = System::currentTimeMillis,
                private val ticks: () -> Long = System.nanoTime(),
            ) {
                constructor(other: Int, at: () -> Long = { Instant.now().toEpochMilli() }) : this()

                val label = "Dispatchers.Default"
                val raw = ${tripleQuote}LocalDateTime.now()${tripleQuote}

                suspend fun load() = withContext(Dispatchers.IO) { delay(10) }

                val default = kotlinx.coroutines.Dispatchers.Default

                fun stamp(at: Long = System.currentTimeMillis()) = at

                fun today() = java.time.LocalDate.now()

                fun zoned() = ZonedDateTime .now(ZoneId.of("UTC"))

                val clocks = listOf(Clock.systemUTC(), TimeSource.Monotonic, System :: nanoTime)
            }
            """
                .trimIndent()
        // Under build/, which no rule reads.
        val file =
            ProjectTree.root.resolve("architecture/build/r26-scanner/Fixture.kt").apply {
                parentFile.mkdirs()
                writeText(text)
            }
        val outsideDefaults =
            listOf(
                "Dispatchers",
                "Dispatchers",
                "System.currentTimeMillis",
                "LocalDate.now",
                "ZonedDateTime.now",
                "Clock.systemUTC",
                "TimeSource.Monotonic",
                "System.nanoTime",
            )
        assertEquals(
            outsideDefaults,
            violationsIn(mapOf("fixture" to file), defaultsAllowed = true).map { it.second },
        )
        // In domain the constructor defaults count too.
        assertEquals(
            listOf("Dispatchers", "System.currentTimeMillis", "System.nanoTime", "Instant.now") +
                outsideDefaults,
            violationsIn(mapOf("fixture" to file), defaultsAllowed = false).map { it.second },
        )
    }

    private companion object {
        /** Each module, and whether a constructor parameter's default may name hidden time. */
        val MODULES = listOf("domain" to false, "application" to true)

        /**
         * A dispatcher or a clock, as written in code: `Dispatchers`, `System.nanoTime` and
         * `System::currentTimeMillis`, `now` of a `java.time` type (`Instant.now()`,
         * `LocalDateTime::now`), `Clock.systemUTC()` and the like, `TimeSource.Monotonic`, also
         * fully qualified. Each alternative has two groups, the type and the member (none for
         * `Dispatchers`).
         */
        val HIDDEN_TIME =
            Regex(
                """(?<!\w)(Dispatchers)\b()|""" +
                    """(?<!\w)(System)\s*(?:\.|::)\s*(currentTimeMillis|nanoTime)\b|""" +
                    """(?<!\w)(Instant|LocalDateTime|LocalDate|LocalTime|ZonedDateTime|""" +
                    """OffsetDateTime|OffsetTime|Year|YearMonth|MonthDay)\s*(?:\.|::)\s*(now)\b|""" +
                    """(?<!\w)(Clock)\s*\.\s*(system\w*|System)\b|""" +
                    """(?<!\w)(TimeSource)\s*\.\s*(Monotonic)\b"""
            )

        /** A triple-quoted string, which may span lines. */
        val RAW_STRING = Regex("\"\"\"[\\s\\S]*?\"\"\"")

        val STRING = Regex(""""(?:[^"\\\n]|\\.)*"""")

        val IMPORT_OR_PACKAGE = Regex("""(?m)^\s*(?:import|package)\s.*$""")

        /** The names of hidden time in [code], as `Type.member` (`Dispatchers` alone). */
        fun hiddenTimeIn(code: String): List<String> =
            HIDDEN_TIME.findAll(sanitized(code))
                .map { match ->
                    val parts = match.groupValues.drop(1).filter { it.isNotEmpty() }
                    parts.joinToString(".")
                }
                .toList()

        /** [source] without comments, strings, imports and the package line. */
        fun sanitized(source: String): String =
            UuidBoundaryTest.withoutComments(source)
                .replace(RAW_STRING, "\"\"")
                .replace(STRING, "\"\"")
                .replace(IMPORT_OR_PACKAGE, "")

        /**
         * (path, name) for each hidden time in [files]. With [defaultsAllowed], a name that a
         * constructor parameter's default holds is taken off once per default that holds it.
         */
        fun violationsIn(
            files: Map<String, File>,
            defaultsAllowed: Boolean,
        ): List<Pair<String, String>> {
            // Konsist resolves the paths against the root it finds itself.
            val konsistRoot = File(Konsist.projectRootPath)
            return files.flatMap { (path, file) ->
                val found = hiddenTimeIn(file.readText()).toMutableList()
                if (defaultsAllowed) {
                    constructorDefaults(file, konsistRoot).flatMap(::hiddenTimeIn).forEach {
                        found.remove(it)
                    }
                }
                found.map { path to it }
            }
        }

        /** The default values of the parameters of every constructor of every class in [file]. */
        fun constructorDefaults(file: File, konsistRoot: File): List<String> =
            Konsist.scopeFromFiles(listOf(file.relativeTo(konsistRoot).path))
                .classes(includeNested = true, includeLocal = true)
                .flatMap { it.constructors }
                .flatMap { it.parameters }
                .mapNotNull { it.defaultValue }
    }
}
