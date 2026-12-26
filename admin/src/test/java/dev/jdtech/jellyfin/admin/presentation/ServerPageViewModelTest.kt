package dev.jdtech.jellyfin.admin.presentation

import dev.jdtech.jellyfin.admin.R
import dev.jdtech.jellyfin.application.server.service.AccountPermissions
import dev.jdtech.jellyfin.core.R as CoreR
import dev.jdtech.jellyfin.domain.common.model.ServerStreamId
import dev.jdtech.jellyfin.domain.common.model.toItemId
import dev.jdtech.jellyfin.domain.common.model.toServerId
import dev.jdtech.jellyfin.domain.common.model.toUserId
import dev.jdtech.jellyfin.domain.server.model.LibraryScan
import dev.jdtech.jellyfin.domain.server.model.ServerException
import dev.jdtech.jellyfin.domain.server.model.UserPermissions
import dev.jdtech.jellyfin.domain.server.port.ActiveServer
import dev.jdtech.jellyfin.domain.server.port.ActiveServerHolder
import dev.jdtech.jellyfin.domain.server.port.MediaServer
import dev.jdtech.jellyfin.testing.FakeContractLibrary
import dev.jdtech.jellyfin.testing.FakeMediaServer
import dev.jdtech.jellyfin.testing.FakeServerManagementSettings
import java.io.IOException
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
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
    private suspend fun TestScope.openPage(
        server: MediaServer = this@ServerPageViewModelTest.server,
        active: ActiveServerHolder = signedIn(),
        permissions: AccountPermissions? = null,
        settings: FakeServerManagementSettings = FakeServerManagementSettings(),
    ): Pair<ServerPageViewModel, Job> {
        val known = permissions ?: permissionsOf(server, active)
        val viewModel =
            ServerPageViewModel(
                server,
                known,
                active,
                managementOf(known, active, settings),
                testScheduler.timeSource,
            )
        backgroundScope.launch { viewModel.events.collect { events += it } }
        val polling = backgroundScope.launch { viewModel.poll() }
        runCurrent()
        return viewModel to polling
    }

    private val messages: List<Int>
        get() = events.filterIsInstance<ServerPageEvent.ShowMessage>().map { it.text.resource }

    private fun count(call: String) = server.calls.count { it == call }

    @Test
    fun `the page closes when the management is hidden in another window`() = runViewModelTest {
        val active = signedIn()
        val settings = FakeServerManagementSettings()
        // Not known yet, as after a cold start on this page: that alone does not close it.
        openPage(
            active = active,
            permissions = AccountPermissions(server, active),
            settings = settings,
        )
        assertFalse(ServerPageEvent.Close in events)

        settings.hidden.value = setOfNotNull(active.value.account)
        runCurrent()

        assertTrue(ServerPageEvent.Close in events)
        assertEquals(emptyList(), messages)
    }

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

    private fun ServerPageViewModel.stop(id: ServerStreamId) {
        onAction(ServerPageAction.OnStopClick(id))
        onAction(ServerPageAction.OnStopConfirm)
    }

    private fun ServerPageViewModel.message(id: ServerStreamId, text: String) {
        onAction(ServerPageAction.OnMessageClick(id))
        onAction(ServerPageAction.OnSendMessage(text))
    }

    private val nextEpisode = stream.copy(itemId = "next".toItemId(), title = "Next")
    private val someoneElse = stream.copy(userId = "someone-else".toUserId())

    @Test
    fun `the question closes when the device goes on to something else`() = runViewModelTest {
        for (now in listOf(nextEpisode, someoneElse)) {
            admin.playing = listOf(stream)
            val (viewModel, polling) = openPage()
            viewModel.onAction(ServerPageAction.OnStopClick(stream.id))
            admin.playing = listOf(now)
            advanceTimeBy(5_001)

            assertNull(viewModel.state.value.stopDialogStream)
            viewModel.onAction(ServerPageAction.OnStopConfirm)
            runCurrent()
            assertEquals(0, count("stop"))
            polling.cancel()
        }
    }

    @Test
    fun `a confirm stops nothing that no look has seen yet`() = runViewModelTest {
        for (now in listOf(nextEpisode, someoneElse)) {
            admin.playing = listOf(stream)
            val (viewModel, polling) = openPage()
            viewModel.onAction(ServerPageAction.OnStopClick(stream.id))
            admin.playing = listOf(now)

            viewModel.onAction(ServerPageAction.OnStopConfirm)
            runCurrent()

            assertEquals(0, count("stop"))
            assertEquals(emptySet(), viewModel.state.value.stopping)
            assertEquals(listOf(now), viewModel.state.value.streams)
            polling.cancel()
        }
    }

    @Test
    fun `a message is not sent to another user on the same device`() = runViewModelTest {
        val (viewModel) = openPage()
        viewModel.onAction(ServerPageAction.OnMessageClick(stream.id))
        admin.playing = listOf(someoneElse)

        viewModel.onAction(ServerPageAction.OnSendMessage("Hello"))
        runCurrent()

        assertEquals(emptyList(), admin.messages.toList())
        assertEquals(listOf(CoreR.string.unknown_error), messages)
    }

    @Test
    fun `a message is not sent to another user on a device that plays nothing any more`() =
        runViewModelTest {
            // Nobody at all is not the user either.
            for (now in listOf(someoneElse.userId, null)) {
                admin.playing = listOf(stream)
                val (viewModel, polling) = openPage()
                viewModel.onAction(ServerPageAction.OnMessageClick(stream.id))
                admin.playing = emptyList()
                admin.idle = mapOf(stream.id to now)

                viewModel.onAction(ServerPageAction.OnSendMessage("Hello"))
                runCurrent()

                assertEquals(emptyList(), admin.messages.toList())
                polling.cancel()
            }
            assertEquals(List(2) { CoreR.string.unknown_error }, messages)
        }

    @Test
    fun `a message still goes out when the same user stopped playing`() = runViewModelTest {
        val (viewModel) = openPage()
        viewModel.onAction(ServerPageAction.OnMessageClick(stream.id))
        admin.playing = emptyList()
        admin.idle = mapOf(stream.id to stream.userId)
        advanceTimeBy(5_001)

        viewModel.onAction(ServerPageAction.OnSendMessage("Hello"))
        runCurrent()

        assertEquals(1, admin.messages.size)
        assertEquals(listOf(R.string.ce_admin_message_sent), messages)
    }

    @Test
    fun `a message to a stream without a user goes out until someone signs in there`() =
        runViewModelTest {
            val nobodys = stream.copy(userId = null, userName = null)
            admin.playing = listOf(nobodys)
            val (viewModel) = openPage()
            viewModel.message(stream.id, "Hello")
            runCurrent()
            assertEquals(1, admin.messages.size)

            viewModel.onAction(ServerPageAction.OnMessageClick(stream.id))
            admin.playing = listOf(someoneElse)
            viewModel.onAction(ServerPageAction.OnSendMessage("Hello"))
            runCurrent()
            assertEquals(1, admin.messages.size)
        }

    @Test
    fun `a message still goes out after the next episode`() = runViewModelTest {
        val (viewModel) = openPage()
        viewModel.onAction(ServerPageAction.OnMessageClick(stream.id))
        admin.playing = listOf(nextEpisode)
        advanceTimeBy(5_001)
        assertEquals(stream, viewModel.state.value.messageStream)

        viewModel.onAction(ServerPageAction.OnSendMessage("Hello"))
        runCurrent()

        assertEquals(1, admin.messages.size)
        assertNull(viewModel.state.value.messageStream)
    }

    @Test
    fun `a stop asks first, about the stream`() = runViewModelTest {
        val (viewModel) = openPage()

        viewModel.onAction(ServerPageAction.OnStopClick(stream.id))
        runCurrent()
        assertEquals(stream, viewModel.state.value.stopDialogStream)
        viewModel.onAction(ServerPageAction.OnStopDismiss)
        // Nothing is asked any more, so this stops nothing.
        viewModel.onAction(ServerPageAction.OnStopConfirm)
        runCurrent()

        assertNull(viewModel.state.value.stopDialogStream)
        assertEquals(0, count("stop"))
    }

    @Test
    fun `the question about a stream goes away when the stream does`() = runViewModelTest {
        val (viewModel) = openPage()
        viewModel.onAction(ServerPageAction.OnStopClick(stream.id))
        admin.playing = emptyList()
        advanceTimeBy(5_001)

        // Back under the same id, with something else maybe: the question does not come back.
        admin.playing = listOf(stream)
        advanceTimeBy(5_001)

        assertNull(viewModel.state.value.stopDialogStream)
    }

    @Test
    fun `a stop that fails says why and can be asked again`() = runViewModelTest {
        val (viewModel) = openPage()
        server.failWith(ServerException.Timeout(), only = setOf("stop"))

        viewModel.stop(stream.id)
        runCurrent()

        assertEquals(listOf(CoreR.string.download_error_server_unreachable), messages)
        assertEquals(emptySet(), viewModel.state.value.stopping)
        assertEquals(listOf(stream), viewModel.state.value.streams)
    }

    @Test
    fun `a message that fails says why, and not that it was sent`() = runViewModelTest {
        val (viewModel) = openPage()
        server.failWith(ServerException.Timeout(), only = setOf("sendMessage"))

        viewModel.message(stream.id, "Hello")
        runCurrent()

        assertEquals(listOf(CoreR.string.download_error_server_unreachable), messages)
    }

    @Test
    fun `a stopped stream goes away and its sheet with it`() = runViewModelTest {
        val (viewModel) = openPage()
        viewModel.onAction(ServerPageAction.OnStreamClick(stream.id))
        assertEquals(stream, viewModel.state.value.openStream)

        viewModel.stop(stream.id)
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
        viewModel.stop(stream.id)
        runCurrent()
        assertEquals(setOf(stream.id), viewModel.state.value.stopping)
        viewModel.stop(stream.id)
        runCurrent()
        assertEquals(1, count("stop"))

        advanceTimeBy(15_001)
        assertEquals(listOf(stream), viewModel.state.value.streams)
        assertEquals(emptySet(), viewModel.state.value.stopping)

        viewModel.stop(stream.id)
        runCurrent()
        assertEquals(2, count("stop"))
    }

    @Test
    fun `a message goes out under the server's name`() = runViewModelTest {
        val (viewModel) = openPage()

        viewModel.message(stream.id, " Dinner is ready ")
        viewModel.message(stream.id, "  ")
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

        viewModel.message(ServerStreamId("others"), "Hello")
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
    fun `a server that is off ends the wait in time, however long a look takes`() =
        runViewModelTest {
            val hooked = HookedServer(server)
            val (viewModel) = openPage(hooked)
            viewModel.onAction(ServerPageAction.OnRestartConfirm)
            runCurrent()
            // The host is off: each look lasts until its connection times out.
            hooked.beforeStatus = {
                delay(10_000)
                throw ServerException.Timeout()
            }
            advanceTimeBy(290_000)
            assertTrue(viewModel.state.value.restarting)

            advanceTimeBy(30_000)
            assertFalse(viewModel.state.value.restarting)
            assertNotNull(viewModel.state.value.error)
        }

    @Test
    fun `a look that fails before the restart is asked for does not count as away`() =
        runViewModelTest {
            val hooked = HookedServer(server)
            val (viewModel) = openPage(hooked)
            hooked.beforePermissions = { delay(6_000) }
            hooked.beforeStatus = { throw ServerException.Timeout() }
            viewModel.onAction(ServerPageAction.OnRestartConfirm)
            advanceTimeBy(5_500)
            assertEquals(0, admin.restarts)

            // The server answers again, and only then takes the restart.
            hooked.beforeStatus = {}
            advanceTimeBy(5_000)

            assertEquals(1, admin.restarts)
            assertTrue(viewModel.state.value.restarting)
            assertEquals(emptyList(), messages)
        }

    @Test
    fun `a look that began before the restart does not count as away either`() = runViewModelTest {
        val hooked = HookedServer(server)
        val (viewModel) = openPage(hooked)
        hooked.beforeStatus = {
            delay(3_000)
            throw ServerException.Timeout()
        }
        // The next look is under way when the restart is taken.
        advanceTimeBy(5_001)
        viewModel.onAction(ServerPageAction.OnRestartConfirm)
        runCurrent()
        assertEquals(1, admin.restarts)
        hooked.beforeStatus = {}
        advanceTimeBy(6_000)

        assertTrue(viewModel.state.value.restarting)
        assertEquals(emptyList(), messages)
    }

    @Test
    fun `a second confirmation restarts nothing twice`() = runViewModelTest {
        val (viewModel) = openPage()

        viewModel.onAction(ServerPageAction.OnRestartConfirm)
        viewModel.onAction(ServerPageAction.OnRestartConfirm)
        runCurrent()
        viewModel.onAction(ServerPageAction.OnRestartConfirm)
        runCurrent()

        assertEquals(1, admin.restarts)
    }

    @Test
    fun `a restart request that fails says why, and nothing is restarting`() = runViewModelTest {
        val (viewModel) = openPage()
        for (status in listOf(400, 401, 500)) {
            events.clear()
            server.failWith(ServerException.HttpStatus(status), only = setOf("restart"))

            viewModel.onAction(ServerPageAction.OnRestartConfirm)
            runCurrent()

            assertFalse(viewModel.state.value.restarting, "$status")
            assertEquals(listOf(CoreR.string.ce_error_server_status), messages, "$status")
        }
    }

    /** What a restart request can fail with after the server took it. */
    private val lostAnswers =
        listOf(IOException("reset"), ServerException.Timeout(), ServerException.HttpStatus(502))

    @Test
    fun `a restart whose answer was lost waits for the server as any other`() = runViewModelTest {
        for (lost in lostAnswers) {
            events.clear()
            server.failWith(lost, only = setOf("restart"))
            val (viewModel, polling) = openPage()
            viewModel.onAction(ServerPageAction.OnRestartConfirm)
            runCurrent()
            assertTrue(viewModel.state.value.restarting, "$lost")
            assertEquals(emptyList(), messages, "$lost")

            server.failWith(ServerException.Timeout())
            advanceTimeBy(2_001)
            server.failWith(null)
            advanceTimeBy(2_001)

            assertFalse(viewModel.state.value.restarting, "$lost")
            assertTrue(R.string.ce_admin_restarted in messages, "$lost")
            polling.cancel()
        }
    }

    @Test
    fun `a lost answer of a server that never goes away ends after a minute`() = runViewModelTest {
        val (viewModel) = openPage()
        server.failWith(IOException("reset"), only = setOf("restart"))
        viewModel.onAction(ServerPageAction.OnRestartConfirm)
        advanceTimeBy(55_000)
        assertTrue(viewModel.state.value.restarting)

        advanceTimeBy(10_000)
        assertFalse(viewModel.state.value.restarting)
    }

    /** The page on [HOME], with [ELSEWHERE] to switch to; an administrator on both. */
    private inner class TwoServers {
        val elsewhere = FakeMediaServer()
        val active = ActiveServerHolder(HOME)
        val both =
            SwitchedServer(
                mapOf(HOME.serverId to server, ELSEWHERE.serverId to elsewhere),
                active,
            )
    }

    @Test
    fun `a switch right after the permission check restarts the server that was checked`() =
        runViewModelTest {
            val servers = TwoServers()
            val permissions = permissionsOf(servers.both, servers.active)
            val (viewModel) = openPage(servers.both, servers.active, permissions)
            // The answer of the check differs from what was known, which tells the collector at
            // once: the switch comes between the check and the restart.
            server.userPermissions = UserPermissions(administrator = true)
            backgroundScope.launch(Dispatchers.Unconfined) {
                permissions.flow.drop(1).first()
                servers.active.switchTo(ELSEWHERE)
            }

            viewModel.onAction(ServerPageAction.OnRestartConfirm)
            runCurrent()

            assertEquals(ELSEWHERE, servers.active.value)
            assertEquals(1, admin.restarts)
            assertEquals(0, servers.elsewhere.administration.restarts)
        }

    @Test
    fun `a switch during the permission check restarts nothing`() = runViewModelTest {
        val servers = TwoServers()
        val hooked = HookedServer(server)
        val (viewModel) = openPage(hooked, servers.active)
        hooked.beforePermissions = { servers.active.switchTo(ELSEWHERE) }

        viewModel.onAction(ServerPageAction.OnRestartConfirm)
        runCurrent()

        assertEquals(0, admin.restarts)
        assertFalse(viewModel.state.value.restarting)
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

    private companion object {
        val HOME = ActiveServer(serverId = "home".toServerId(), userId = FakeContractLibrary.userId)
        val ELSEWHERE = HOME.copy(serverId = "elsewhere".toServerId())
    }
}
