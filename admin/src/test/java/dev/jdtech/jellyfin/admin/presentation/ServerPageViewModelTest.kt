package dev.jdtech.jellyfin.admin.presentation

import dev.jdtech.jellyfin.admin.R
import dev.jdtech.jellyfin.core.R as CoreR
import dev.jdtech.jellyfin.domain.common.model.ServerStreamId
import dev.jdtech.jellyfin.domain.common.model.toUserId
import dev.jdtech.jellyfin.domain.server.model.LibraryScan
import dev.jdtech.jellyfin.domain.server.model.ServerException
import dev.jdtech.jellyfin.domain.server.model.UserPermissions
import dev.jdtech.jellyfin.testing.FakeContractLibrary
import dev.jdtech.jellyfin.testing.FakeMediaServer
import java.io.IOException
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import org.junit.jupiter.api.Test

/** #1379: the Server page over [FakeMediaServer]. The restart is only ever tested here. */
class ServerPageViewModelTest {
    private val server = FakeMediaServer()
    private val admin = server.administration
    private val stream = FakeContractLibrary.stream
    private val events = mutableListOf<ServerPageEvent>()

    /** The page on screen, after its first look at the server. */
    private suspend fun TestScope.openPage(): Pair<ServerPageViewModel, Job> {
        val viewModel = ServerPageViewModel(server, permissionsOf(server))
        backgroundScope.launch { viewModel.events.collect { events += it } }
        val polling = backgroundScope.launch { viewModel.poll() }
        runCurrent()
        return viewModel to polling
    }

    private val messages: List<Int>
        get() = events.filterIsInstance<ServerPageEvent.ShowMessage>().map { it.text.resource }

    private fun count(call: String) = server.calls.count { it == call }

    @Test
    fun `the page shows the status, the space, the counts and what plays`() = runViewModelTest {
        val (viewModel) = openPage()

        val state = viewModel.state.value
        assertEquals(admin.systemStatus, state.status)
        assertEquals(admin.serverStorage, state.storage)
        assertNotNull(state.counts)
        assertEquals(listOf(stream), state.streams)
        assertEquals("${FakeContractLibrary.address}/dashboard", state.dashboardUrl)
        assertNull(state.error)
    }

    @Test
    fun `it looks every five seconds while on screen, and at the slow parts once`() =
        runViewModelTest {
            val (_, polling) = openPage()

            advanceTimeBy(10_001)
            assertEquals(3, count("streams"))
            assertEquals(1, count("storage"))

            polling.cancel()
            advanceTimeBy(60_000)
            assertEquals(3, count("streams"))
        }

    @Test
    fun `a server without storage and counts still shows the rest`() = runViewModelTest {
        server.failWith(ServerException.HttpStatus(500), only = setOf("storage", "mediaCounts"))
        val (viewModel) = openPage()

        assertEquals(admin.systemStatus, viewModel.state.value.status)
        assertNull(viewModel.state.value.storage)
        assertNull(viewModel.state.value.error)
    }

    @Test
    fun `a connection that drops while the slow parts load leaves only them out`() =
        runViewModelTest {
            // No ServerException, as the adapter passes on what it cannot name.
            server.failWith(IOException("reset"), only = setOf("storage", "mediaCounts"))
            val (viewModel, polling) = openPage()

            assertEquals(admin.systemStatus, viewModel.state.value.status)
            assertTrue(polling.isActive)
        }

    @Test
    fun `streams that cannot be read leave the rest of the page`() = runViewModelTest {
        server.failWith(IOException("unreadable"), only = setOf("streams"))
        val (viewModel) = openPage()

        assertEquals(admin.systemStatus, viewModel.state.value.status)
        assertNotNull(viewModel.state.value.error)
    }

    @Test
    fun `a look that fails keeps what was there and says why, until the next one`() =
        runViewModelTest {
            val (viewModel) = openPage()
            server.failWith(ServerException.Timeout())
            advanceTimeBy(5_001)

            assertEquals(
                CoreR.string.download_error_server_unreachable,
                viewModel.state.value.error?.resource,
            )
            assertEquals(listOf(stream), viewModel.state.value.streams)

            server.failWith(null)
            viewModel.onAction(ServerPageAction.OnRetry)
            runCurrent()
            assertNull(viewModel.state.value.error)
        }

    @Test
    fun `a stopped stream goes away and its sheet with it`() = runViewModelTest {
        val (viewModel) = openPage()
        viewModel.onAction(ServerPageAction.OnStreamClick(stream.id))
        assertEquals(stream, viewModel.state.value.openStream)

        viewModel.onAction(ServerPageAction.OnStopStream(stream.id))
        assertEquals(setOf(stream.id), viewModel.state.value.stopping)
        runCurrent()

        assertEquals(emptyList(), viewModel.state.value.streams)
        assertEquals(emptySet(), viewModel.state.value.stopping)
        assertNull(viewModel.state.value.openStream)
    }

    @Test
    fun `a device that does not listen can be asked again`() = runViewModelTest {
        val (viewModel) = openPage()
        admin.devicesListen = false
        viewModel.onAction(ServerPageAction.OnStopStream(stream.id))
        runCurrent()
        assertEquals(setOf(stream.id), viewModel.state.value.stopping)
        viewModel.onAction(ServerPageAction.OnStopStream(stream.id))
        runCurrent()
        assertEquals(1, count("stop"))

        advanceTimeBy(15_001)
        assertEquals(listOf(stream), viewModel.state.value.streams)
        assertEquals(emptySet(), viewModel.state.value.stopping)

        viewModel.onAction(ServerPageAction.OnStopStream(stream.id))
        runCurrent()
        assertEquals(2, count("stop"))
    }

    @Test
    fun `a message goes out under the server's name`() = runViewModelTest {
        val (viewModel) = openPage()

        viewModel.onAction(ServerPageAction.OnSendMessage(stream.id, " Dinner is ready "))
        viewModel.onAction(ServerPageAction.OnSendMessage(stream.id, "  "))
        runCurrent()

        assertEquals(
            listOf(Triple(stream.id, admin.systemStatus.name, "Dinner is ready")),
            admin.messages.toList(),
        )
        assertEquals(listOf(R.string.ce_admin_message_sent), messages)
    }

    @Test
    fun `an administrator without control over others is told so`() = runViewModelTest {
        val others = stream.copy(userId = "someone-else".toUserId())
        admin.playing = listOf(stream, others.copy(id = ServerStreamId("others")))
        server.userPermissions = UserPermissions(administrator = true)
        val (viewModel) = openPage()
        // Their own stream they may stop.
        assertEquals(
            listOf(true, false),
            viewModel.state.value.streams.map { viewModel.state.value.mayControl(it) },
        )

        server.failWith(ServerException.NotAllowed(), only = setOf("sendMessage"))
        viewModel.onAction(ServerPageAction.OnSendMessage(ServerStreamId("others"), "Hello"))
        runCurrent()

        assertEquals(listOf(R.string.ce_admin_no_control), messages)
        assertFalse(ServerPageEvent.Close in events)
    }

    @Test
    fun `a scan shows its progress and reads the counts again when it is done`() =
        runViewModelTest {
            val (viewModel) = openPage()
            viewModel.onAction(ServerPageAction.OnScanClick)
            assertTrue(viewModel.state.value.scanning)
            runCurrent()

            admin.scan = LibraryScan(running = true, progress = 0.5f)
            advanceTimeBy(2_001)
            assertEquals(0.5f, viewModel.state.value.scan.progress)
            // One scan at a time.
            viewModel.onAction(ServerPageAction.OnScanClick)
            runCurrent()
            assertEquals(1, count("startScan"))

            admin.scan = LibraryScan(running = false)
            advanceTimeBy(2_001)
            assertFalse(viewModel.state.value.scanning)
            assertEquals(2, count("mediaCounts"))
        }

    @Test
    fun `a scan that is over before it is seen does not keep the page waiting`() =
        runViewModelTest {
            val (viewModel) = openPage()
            admin.scanTakesTime = false
            viewModel.onAction(ServerPageAction.OnScanClick)
            runCurrent()
            assertTrue(viewModel.state.value.scanning)

            advanceTimeBy(10_000)

            assertFalse(viewModel.state.value.scanning)
        }

    @Test
    fun `a restart asks first, and waits until the server is back`() = runViewModelTest {
        val (viewModel) = openPage()
        viewModel.onAction(ServerPageAction.OnRestartClick)
        runCurrent()
        assertTrue(viewModel.state.value.restartDialogOpen)
        assertEquals(0, admin.restarts)

        viewModel.onAction(ServerPageAction.OnRestartConfirm)
        runCurrent()
        assertFalse(viewModel.state.value.restartDialogOpen)
        assertEquals(1, admin.restarts)
        // It still answers for a moment: that is not back yet.
        assertTrue(viewModel.state.value.restarting)

        server.failWith(ServerException.Timeout())
        advanceTimeBy(2_001)
        assertTrue(viewModel.state.value.restarting)
        assertNull(viewModel.state.value.error)

        server.failWith(null)
        advanceTimeBy(2_001)
        assertFalse(viewModel.state.value.restarting)
        assertEquals(listOf(R.string.ce_admin_restarted), messages)
    }

    @Test
    fun `a restart that no look saw is over after a minute`() = runViewModelTest {
        val (viewModel) = openPage()
        viewModel.onAction(ServerPageAction.OnRestartConfirm)
        advanceTimeBy(65_000)

        assertFalse(viewModel.state.value.restarting)
    }

    @Test
    fun `a server that does not come back is an error in the end`() = runViewModelTest {
        val (viewModel) = openPage()
        viewModel.onAction(ServerPageAction.OnRestartConfirm)
        runCurrent()
        server.failWith(ServerException.Timeout())
        advanceTimeBy(240_000)
        assertTrue(viewModel.state.value.restarting)

        advanceTimeBy(65_000)
        assertFalse(viewModel.state.value.restarting)
        assertNotNull(viewModel.state.value.error)
    }

    @Test
    fun `a refusal and then a dropped connection is an error, and no crash`() = runViewModelTest {
        val (viewModel) = openPage()
        server.failWith(ServerException.NotAllowed(), only = setOf("startScan"))
        server.permissionsFailure = IOException("reset")

        viewModel.onAction(ServerPageAction.OnScanClick)
        runCurrent()

        assertEquals(1, messages.size)
        assertFalse(ServerPageEvent.Close in events)
    }

    @Test
    fun `who is no administrator any more restarts nothing, even if the server would`() =
        runViewModelTest {
            val (viewModel) = openPage()
            server.userPermissions = UserPermissions.NONE

            viewModel.onAction(ServerPageAction.OnRestartConfirm)
            runCurrent()

            assertEquals(0, count("restart"))
            assertTrue(ServerPageEvent.Close in events)
        }

    @Test
    fun `the page closes when the user is no administrator any more`() = runViewModelTest {
        openPage()
        server.userPermissions = UserPermissions.NONE

        advanceTimeBy(5_001)

        assertEquals(R.string.ce_admin_not_allowed, messages.first())
        assertTrue(ServerPageEvent.Close in events)
    }

    @Test
    fun `a refusal for an administrator is an error, and the page stays`() = runViewModelTest {
        val (viewModel) = openPage()
        server.failWith(ServerException.NotAllowed(), only = setOf("startScan"))

        viewModel.onAction(ServerPageAction.OnScanClick)
        runCurrent()

        assertFalse(viewModel.state.value.scanning)
        assertEquals(listOf(CoreR.string.ce_error_server_status), messages)
        assertFalse(ServerPageEvent.Close in events)
    }
}
