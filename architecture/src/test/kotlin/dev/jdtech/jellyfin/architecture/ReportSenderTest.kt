package dev.jdtech.jellyfin.architecture

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * R25 (#970, step 14 of ADR 0003). One sender of playback reports: in production code only the
 * reports service, `PlaybackReporter` in `application.playback.service`, calls the report
 * operations of the `PlaybackReports` role (`postPlaybackStart`, `postPlaybackProgress`,
 * `postPlaybackStop`), as R16 holds the server switch to one place. The local player tells the
 * service what happened, and Cast sends what its own decider returns through it
 * (`sendDecidedStart`, `sendDecidedProgress`, `sendDecidedStop`), so a rule of the reports is not
 * written twice.
 *
 * A text check: a call or a function reference counts, a declaration (`fun postPlaybackStop(`, as
 * `MediaRepositoryImpl` and the role itself have) does not, nor a comment. Tests are not production
 * files. No baseline: it starts at zero.
 *
 * Until step 14, `CastPlayerControllerImpl` called the three operations itself.
 */
class ReportSenderTest {

    @Test
    fun `R25 only the reports service calls the report operations`() {
        val files = ProjectTree.productionKotlinFiles
        assertTrue(SERVICE in files, "$SERVICE not found, so the rule looks at the wrong file")
        assertEquals(
            OPERATIONS,
            reportCalls(files.getValue(SERVICE).readText()),
            "The reports service does not call every report operation, so the rule looks for " +
                "the wrong names",
        )

        val violations =
            files
                .filterKeys { it != SERVICE }
                .mapValues { (_, file) -> reportCalls(file.readText()) }
                .filterValues { it.isNotEmpty() }
        assertTrue(
            violations.isEmpty(),
            violations.entries.joinToString("\n") { (path, names) ->
                "$path calls ${names.joinToString()}. Send playback reports through the reports " +
                    "service, PlaybackReporter (R25): the local player through its events, a " +
                    "player that decides its reports itself (Cast) through sendDecidedStart, " +
                    "sendDecidedProgress and sendDecidedStop."
            },
        )
    }

    /** The rule finds a call and a reference, and not a declaration, a comment or a longer name. */
    @Test
    fun `R25 finds each call in code only`() {
        val text =
            """
            // reports.postPlaybackStart(itemId, null, false) in a comment
            /** [PlaybackReports.postPlaybackStop] in KDoc. */
            override suspend fun postPlaybackStart(itemId: ItemId, positionTicks: Long?, t: Boolean) {}
            suspend fun postPlaybackStop(
                itemId: ItemId,
                positionTicks: Long,
                playedPercentage: Int?,
            ) {}
            val a = playbackReports.postPlaybackProgress(itemId, 0L, false, false)
            val b = postPlaybackProgressLater(itemId)
            """
                .trimIndent()

        assertEquals(listOf("postPlaybackProgress"), reportCalls(text))
        assertEquals(
            listOf("postPlaybackStart", "postPlaybackStop"),
            reportCalls(
                "scope.launch { repository.postPlaybackStop(id, 0L, null) }\n" +
                    "val send = reports::postPlaybackStart\n" +
                    "postPlaybackStop (id, 0L, 1)"
            ),
        )
        assertEquals(emptyList(), reportCalls("override suspend fun  postPlaybackStop(i: ItemId)"))
    }

    private companion object {
        const val SERVICE =
            "application/src/main/kotlin/dev/jdtech/jellyfin/application/playback/service/" +
                "PlaybackReporter.kt"

        val OPERATIONS = listOf("postPlaybackStart", "postPlaybackProgress", "postPlaybackStop")

        /** The operations of [OPERATIONS] that [source] calls or refers to, in that order. */
        fun reportCalls(source: String): List<String> {
            val code = UuidBoundaryTest.withoutComments(source)
            return OPERATIONS.filter { name ->
                Regex("""\b$name\b""").findAll(code).any { match ->
                    !DECLARATION.containsMatchIn(code.substring(0, match.range.first))
                }
            }
        }

        /** The text before a name that makes it a declaration: `fun` and spaces. */
        val DECLARATION = Regex("""\bfun\s+$""")
    }
}
