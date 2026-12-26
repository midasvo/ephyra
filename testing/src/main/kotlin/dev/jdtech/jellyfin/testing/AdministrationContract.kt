package dev.jdtech.jellyfin.testing

import dev.jdtech.jellyfin.domain.common.model.ServerStreamId
import dev.jdtech.jellyfin.domain.server.model.ServerException
import dev.jdtech.jellyfin.domain.server.port.MediaServer
import dev.jdtech.jellyfin.domain.server.port.ServerAdministration
import dev.jdtech.jellyfin.domain.server.port.UserPermissionsPort
import dev.jdtech.jellyfin.testing.ContractLibrary.Part
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assumptions.assumeFalse
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test

/**
 * The contract of [UserPermissionsPort] and [ServerAdministration] (#1379), written like
 * [ItemContract]. The user of [server] is an administrator here, where the server has them.
 *
 * A live run skips the restart by [Part.RESTART]: the test server is shared.
 */
abstract class AdministrationContract : MediaServerContract() {
    /** The server of [server] for a user who is no administrator. */
    abstract fun ordinaryUsersServer(): MediaServer

    /** The server, for a test that needs its administration and [parts]. */
    private fun administered(vararg parts: Part): MediaServer {
        assumeOnServer(Part.ADMINISTRATOR)
        parts.forEach(::assumeOnServer)
        return server().also { assumeTrue(it.capabilities.administration) }
    }

    /** Every request of the administration but the restart, by its name. */
    private fun requests(admin: ServerAdministration): Map<String, suspend () -> Any?> =
        mapOf(
            "status" to { admin.status.status() },
            "storage" to { admin.status.storage() },
            "mediaCounts" to { admin.status.mediaCounts() },
            "streams" to { admin.streams.streams() },
            "userOf" to { admin.streams.userOf(library.stream.id) },
            "stop" to { admin.streams.stop(library.stream.id) },
            "sendMessage" to { admin.streams.sendMessage(library.stream.id, "Title", "Text") },
            "startScan" to { admin.libraryScan.start() },
            "currentScan" to { admin.libraryScan.current() },
            "refreshMetadata" to { admin.metadata.refresh(library.movieWithResume.id) },
        )

    @Test
    fun `an administrator is one, and the answer names the user`() = runTest {
        val granted = administered().permissions.permissions()

        assertEquals(library.userId, granted.userId)
        assertTrue(granted.permissions.administrator)
    }

    @Test
    fun `an ordinary user is no administrator`() = runTest {
        assumeOnServer(Part.ORDINARY_USER)

        val granted = ordinaryUsersServer().permissions.permissions()

        assertEquals(library.userId, granted.userId)
        assertFalse(granted.permissions.administrator)
    }

    @Test
    fun `the server refuses an ordinary user as not allowed`() = runTest {
        assumeOnServer(Part.ORDINARY_USER)
        val admin = ordinaryUsersServer().administration

        // Not all: a server may answer the rest to anyone (see ServerAdministration).
        for (name in listOf("storage", "startScan", "currentScan", "refreshMetadata")) {
            assertFailsWith<ServerException.NotAllowed>(name) { requests(admin).getValue(name)() }
        }
    }

    @Test
    fun `without the capability nobody is an administrator and nothing is allowed`() = runTest {
        val server = server()
        assumeFalse(server.capabilities.administration)

        assertFalse(server.permissions.permissions().permissions.administrator)
        assertNull(server.administration.status.dashboardUrl())
        for ((name, request) in requests(server.administration)) {
            assertFailsWith<ServerException.NotAllowed>(name) { request() }
        }
    }

    @Test
    fun `the status names the server and its version`() = runTest {
        val status = administered().administration.status.status()

        assertEquals(library.server.name, status.name)
        assertEquals(library.server.version, status.version)
    }

    @Test
    fun `the free space is part of the whole`() = runTest {
        val storage = assertNotNull(administered().administration.status.storage())

        assertTrue(storage.freeBytes in 0..storage.totalBytes, "$storage")
    }

    @Test
    fun `the counts have the library's movies and episodes`() = runTest {
        val counts = administered().administration.status.mediaCounts()

        assertTrue(counts.movies >= library.movies.size, "$counts")
        assertTrue(counts.shows >= 1, "$counts")
        assertTrue(counts.episodes >= library.episodes.size, "$counts")
    }

    @Test
    fun `the dashboard is on the server's address`() {
        val url =
            assertNotNull(administered().let { it to it.administration.status.dashboardUrl() })

        assertTrue(assertNotNull(url.second).startsWith("${url.first.session.baseUrl}/"))
    }

    @Test
    fun `what plays is listed with who plays it, where and how`() = runTest {
        val streams = administered(Part.STREAM).administration.streams.streams()

        assertEquals(listOf(library.stream), streams.map { it.copy(posterUrl = null) })
    }

    @Test
    fun `the user of a device is known, also when it plays nothing`() = runTest {
        val streams = administered(Part.STREAM).administration.streams

        assertEquals(library.userId, streams.userOf(library.stream.id))
        assertEquals(library.userId, streams.userOf(library.idleDevice))
        assertNull(streams.userOf(ServerStreamId("unknown")))
    }

    @Test
    fun `a stopped stream is gone`() = runTest {
        val streams = administered(Part.STREAM).administration.streams

        streams.stop(library.stream.id)

        assertEquals(emptyList(), streams.streams())
    }

    @Test
    fun `a message to a stream is accepted`() = runTest {
        administered(Part.STREAM)
            .administration
            .streams
            .sendMessage(library.stream.id, library.server.name, "Dinner is ready")
    }

    @Test
    fun `a scan is accepted, and its progress is a fraction`() = runTest {
        val scan = administered().administration.libraryScan

        scan.start()

        val current = scan.current()
        assertTrue(current.progress.let { it == null || it in 0f..1f }, "$current")
    }

    @Test
    fun `a refresh of an item's metadata is accepted, of an unknown item it is an error status`() =
        runTest {
            val metadata = administered().administration.metadata

            metadata.refresh(library.movieWithResume.id)

            assertErrorStatus { metadata.refresh(library.unknownId) }
        }

    @Test
    fun `a restart is accepted`() = runTest {
        administered(Part.RESTART).administration.status.restart()
    }

    @Test
    fun `an error of the server is an error status`() = runTest {
        val server = failingServer()

        assertErrorStatus { server.permissions.permissions() }
        for (request in requests(server.administration).values) assertErrorStatus { request() }
        assertErrorStatus { server.administration.status.restart() }
    }

    @Test
    fun `an unreachable server is unanswered`() = runTest {
        val server = unreachableServer()

        assertUnanswered { server.permissions.permissions() }
        assertUnanswered { server.administration.streams.streams() }
        assertUnanswered { server.administration.status.status() }
    }

    @Test
    fun `a cancelled request ends as cancelled`() = runTest {
        val server = stallingServer()

        assertCancellable { server.administration.streams.streams() }
    }
}
