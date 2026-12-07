package dev.jdtech.jellyfin.architecture

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Every line of `compose_stability.conf` that names our own code still names something (#1157). The
 * Compose compiler says nothing about a pattern that matches no class, so the line for the item
 * models (`dev.jdtech.jellyfin.models.Findroid*`) matched nothing from #774 on, and the models were
 * unstable again without anyone noticing.
 *
 * A line counts as alive when a top-level class, interface or object declared in a production
 * Kotlin file matches it: `*` stands for one part of a name, `**` for any number of parts, as the
 * compiler reads them. Lines for other code (`java.time.*`, `kotlin.collections.*`) are not
 * checked: their classes are not in the tree.
 */
class ComposeStabilityConfigTest {

    @Test
    fun `every pattern of the stability config for our code matches a class`() {
        val config = ProjectTree.root.resolve(CONFIG)
        assertTrue(config.isFile, "$CONFIG not found")
        val patterns = ownPatterns(config.readText())
        assertTrue(patterns.isNotEmpty(), "$CONFIG names none of our classes")
        val dead = patterns.filter { pattern -> declaredClasses.none { pattern.matches(it) } }
        assertTrue(
            dead.isEmpty(),
            dead.joinToString("\n") {
                "$CONFIG: `${it.text}` matches no class. Name the classes where they are now, " +
                    "or remove the line."
            },
        )
    }

    @Test
    fun `the check finds the pattern that went dead in #774`() {
        val patterns = ownPatterns("// models\n$OWN_PREFIX" + "models.Findroid*\n")
        assertEquals(1, patterns.size)
        assertTrue(declaredClasses.none { patterns.single().matches(it) })
        assertTrue(declaredClasses.any { it == "${OWN_PREFIX}domain.catalog.model.Movie" })
    }

    private class Pattern(val text: String) {
        private val regex =
            Regex(
                text.split("**").joinToString(".*") { part ->
                    part.split('*').joinToString("[^.]*") { Regex.escape(it) }
                }
            )

        fun matches(className: String): Boolean = regex.matches(className)
    }

    private companion object {
        const val CONFIG = "compose_stability.conf"
        const val OWN_PREFIX = "dev.jdtech.jellyfin."

        val PACKAGE = Regex("""^package\s+([\w.]+)""", RegexOption.MULTILINE)
        val TOP_LEVEL_CLASS =
            Regex(
                """^(?:(?:public|internal|private|data|sealed|enum|value|annotation|abstract|open|fun)\s+)*(?:class|interface|object)\s+(\w+)""",
                RegexOption.MULTILINE,
            )

        /** The full name of every top-level class, interface and object in production code. */
        val declaredClasses: Set<String> by lazy {
            ProjectTree.productionKotlinFiles.values
                .flatMap { file ->
                    val text = file.readText()
                    val pkg = PACKAGE.find(text)?.groupValues?.get(1) ?: return@flatMap emptyList()
                    TOP_LEVEL_CLASS.findAll(text).map { "$pkg.${it.groupValues[1]}" }.toList()
                }
                .toSet()
        }

        fun ownPatterns(config: String): List<Pattern> =
            config
                .lineSequence()
                .map { it.substringBefore("//").trim() }
                .filter { it.startsWith(OWN_PREFIX) }
                .map(::Pattern)
                .toList()
    }
}
