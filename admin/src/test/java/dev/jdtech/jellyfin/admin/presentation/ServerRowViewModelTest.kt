package dev.jdtech.jellyfin.admin.presentation

import dev.jdtech.jellyfin.domain.common.model.ServerStreamId
import dev.jdtech.jellyfin.domain.server.model.ServerException
import dev.jdtech.jellyfin.domain.server.model.StreamDelivery
import dev.jdtech.jellyfin.domain.server.model.UserPermissions
import dev.jdtech.jellyfin.testing.FakeContractLibrary
import dev.jdtech.jellyfin.testing.FakeMediaServer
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
            val viewModel = ServerRowViewModel(server, permissionsOf(server))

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
        val viewModel = ServerRowViewModel(server, permissionsOf(server))

        backgroundScope.launch { viewModel.poll() }
        advanceTimeBy(60_000)

        assertFalse(viewModel.state.value.visible)
        assertEquals(listOf("permissions"), server.calls)
    }

    @Test
    fun `a server that does not answer leaves the row without a summary`() = runViewModelTest {
        val viewModel = ServerRowViewModel(server, permissionsOf(server))
        server.failWith(ServerException.Timeout())

        backgroundScope.launch { viewModel.poll() }
        runCurrent()

        assertTrue(viewModel.state.value.visible)
        assertNull(viewModel.state.value.summary)
    }

    @Test
    fun `nothing is asked once the row is off the screen`() = runViewModelTest {
        val viewModel = ServerRowViewModel(server, permissionsOf(server))
        val polling = launch { viewModel.poll() }
        advanceTimeBy(6_000)
        assertEquals(2, server.calls.count { it == "streams" })

        polling.cancel()
        advanceTimeBy(60_000)

        assertEquals(2, server.calls.count { it == "streams" })
    }
}
