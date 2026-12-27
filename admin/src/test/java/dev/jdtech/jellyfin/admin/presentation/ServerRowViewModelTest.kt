package dev.jdtech.jellyfin.admin.presentation

import dev.jdtech.jellyfin.domain.common.model.ServerStreamId
import dev.jdtech.jellyfin.domain.common.model.toServerId
import dev.jdtech.jellyfin.domain.server.model.ServerException
import dev.jdtech.jellyfin.domain.server.model.StreamDelivery
import dev.jdtech.jellyfin.domain.server.model.UserPermissions
import dev.jdtech.jellyfin.domain.server.port.ActiveServer
import dev.jdtech.jellyfin.domain.server.port.ActiveServerHolder
import dev.jdtech.jellyfin.testing.FakeContractLibrary
import dev.jdtech.jellyfin.testing.FakeMediaServer
import dev.jdtech.jellyfin.testing.FakeServerManagementSettings
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import org.junit.jupiter.api.Test

class ServerRowViewModelTest {
    private val server = FakeMediaServer()

    @Test
    fun `an administrator sees the row with what plays and whether a restart is needed`() =
        runViewModelTest {
            val direct =
                FakeContractLibrary.stream.copy(
                    id = ServerStreamId("other"),
                    delivery = StreamDelivery.DIRECT_PLAY,
                    transcode = null,
                )
            server.administration.playing = listOf(FakeContractLibrary.stream, direct)
            server.administration.systemStatus =
                server.administration.systemStatus.copy(restartNeeded = true)
            val viewModel =
                ServerRowViewModel(server, managementOf(permissionsOf(server)), signedIn())

            backgroundScope.launch { viewModel.poll() }
            runCurrent()

            assertEquals(
                ServerRowState(
                    visible = true,
                    summary = ServerSummary(streams = 2, transcoding = 1, restartNeeded = true),
                ),
                viewModel.state.value,
            )
        }

    @Test
    fun `someone else sees no row, and nothing is asked for it`() = runViewModelTest {
        server.userPermissions = UserPermissions(deleteContent = true)
        val viewModel = ServerRowViewModel(server, managementOf(permissionsOf(server)), signedIn())

        backgroundScope.launch { viewModel.poll() }
        advanceTimeBy(60_000)

        assertFalse(viewModel.state.value.visible)
        assertEquals(listOf("permissions"), server.calls)
    }

    @Test
    fun `an administrator who hid it sees no row, until they show it again`() = runViewModelTest {
        val active = signedIn()
        val settings = FakeServerManagementSettings()
        settings.hidden.value = setOfNotNull(active.value.account)
        val permissions = permissionsOf(server, active)
        val viewModel =
            ServerRowViewModel(server, managementOf(permissions, active, settings), active)
        backgroundScope.launch { viewModel.poll() }
        advanceTimeBy(60_000)

        assertFalse(viewModel.state.value.visible)
        assertEquals(listOf("permissions"), server.calls)

        settings.hidden.value = emptySet()
        advanceTimeBy(5_001)

        assertTrue(viewModel.state.value.visible)
        assertEquals(1, viewModel.state.value.summary?.streams)
    }

    @Test
    fun `a server that does not answer leaves the row without a summary`() = runViewModelTest {
        val viewModel = ServerRowViewModel(server, managementOf(permissionsOf(server)), signedIn())
        server.failWith(ServerException.Timeout())

        backgroundScope.launch { viewModel.poll() }
        runCurrent()

        assertTrue(viewModel.state.value.visible)
        assertNull(viewModel.state.value.summary)
    }

    @Test
    fun `nothing is asked once the row is off the screen`() = runViewModelTest {
        val viewModel = ServerRowViewModel(server, managementOf(permissionsOf(server)), signedIn())
        val polling = launch { viewModel.poll() }
        advanceTimeBy(6_000)
        assertEquals(2, server.calls.count { it == "streams" })

        polling.cancel()
        advanceTimeBy(60_000)

        assertEquals(2, server.calls.count { it == "streams" })
    }

    @Test
    fun `after a switch the summary of the server before is not shown`() = runViewModelTest {
        val home = ActiveServer(serverId = "home".toServerId(), userId = FakeContractLibrary.userId)
        val active = ActiveServerHolder(home)
        val elsewhere = home.copy(serverId = "elsewhere".toServerId())
        val next = FakeMediaServer().apply { administration.playing = emptyList() }
        val both =
            SwitchedServer(mapOf(home.serverId to server, elsewhere.serverId to next), active)
        val permissions = permissionsOf(both, active)
        val viewModel = ServerRowViewModel(both, managementOf(permissions, active), active)
        backgroundScope.launch { viewModel.poll() }
        runCurrent()
        assertEquals(1, viewModel.state.value.summary?.streams)

        active.switchTo(elsewhere)
        permissions.refresh()
        runCurrent()
        assertTrue(viewModel.state.value.visible)
        assertNull(viewModel.state.value.summary)

        advanceTimeBy(5_001)
        assertEquals(0, viewModel.state.value.summary?.streams)
    }
}
