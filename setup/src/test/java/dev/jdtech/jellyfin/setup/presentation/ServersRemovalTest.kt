package dev.jdtech.jellyfin.setup.presentation

import dev.jdtech.jellyfin.application.downloads.port.DownloadsOfServer
import dev.jdtech.jellyfin.application.server.port.CurrentServerSelection
import dev.jdtech.jellyfin.domain.common.model.toServerId
import dev.jdtech.jellyfin.domain.server.model.Server
import dev.jdtech.jellyfin.domain.server.model.ServerWithAddresses
import dev.jdtech.jellyfin.setup.domain.SetupRepository
import dev.jdtech.jellyfin.setup.presentation.servers.ServerRemoval
import dev.jdtech.jellyfin.setup.presentation.servers.ServersAction
import dev.jdtech.jellyfin.setup.presentation.servers.ServersViewModel
import dev.jdtech.jellyfin.testing.fakeRole
import dev.jdtech.jellyfin.testing.kotlinName
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/** CE (#1359): the "Remove server" dialog names the downloads that go with the server. */
@OptIn(ExperimentalCoroutinesApi::class)
class ServersRemovalTest {
    private val withDownloads = Server("a".toServerId(), "Server A", null, null)
    private val without = Server("b".toServerId(), "Server B", null, null)
    private val servers = mutableListOf(withDownloads, without)

    private val repository =
        fakeRole<SetupRepository> { _, method, args ->
            when (method.kotlinName) {
                "getServers" -> servers.map { ServerWithAddresses(it, emptyList(), null) }
                "downloadsOfServer" ->
                    if (args[0].toString() == "a") DownloadsOfServer(2, 46_000_000L)
                    else DownloadsOfServer()
                "deleteServer" -> {
                    servers.removeAll { it.id.toString() == args[0].toString() }
                    Unit
                }
                else -> throw UnsupportedOperationException(method.kotlinName)
            }
        }

    private val viewModel by lazy {
        ServersViewModel(
                repository,
                fakeRole<CurrentServerSelection> { _, method, _ ->
                    throw UnsupportedOperationException(method.kotlinName)
                },
            )
            .also { it.loadServers() }
    }

    @BeforeEach fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterEach fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `the dialog carries the number and the size of the server's downloads`() = runTest {
        viewModel.onAction(ServersAction.AskDeleteServer(withDownloads.id))

        assertEquals(
            ServerRemoval(withDownloads, DownloadsOfServer(2, 46_000_000L)),
            viewModel.state.value.removal,
        )
        assertEquals(2, viewModel.state.value.servers.size)

        viewModel.onAction(ServersAction.DismissDeleteServer)
        assertNull(viewModel.state.value.removal)
        assertEquals(2, viewModel.state.value.servers.size)
    }

    @Test
    fun `a server without downloads is asked about and removed as before`() = runTest {
        viewModel.onAction(ServersAction.AskDeleteServer(without.id))
        assertEquals(ServerRemoval(without, DownloadsOfServer()), viewModel.state.value.removal)

        viewModel.onAction(ServersAction.DeleteServer(without.id))

        assertNull(viewModel.state.value.removal)
        assertEquals(listOf(withDownloads), viewModel.state.value.servers.map { it.server })
    }
}
