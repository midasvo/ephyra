package dev.jdtech.jellyfin.di

import dev.jdtech.jellyfin.application.server.port.StoredServers
import dev.jdtech.jellyfin.core.server.ServerConnectors
import dev.jdtech.jellyfin.core.session.FakeServerSession
import dev.jdtech.jellyfin.domain.common.model.ServerAddressId
import dev.jdtech.jellyfin.domain.common.model.ServerId
import dev.jdtech.jellyfin.domain.server.model.Server
import dev.jdtech.jellyfin.domain.server.model.ServerAddress
import dev.jdtech.jellyfin.domain.server.model.ServerType
import dev.jdtech.jellyfin.domain.server.model.ServerWithAddresses
import dev.jdtech.jellyfin.domain.server.port.ActiveServer
import dev.jdtech.jellyfin.domain.server.port.ActiveServerHolder
import dev.jdtech.jellyfin.domain.server.port.ServerConnector
import dev.jdtech.jellyfin.testing.FakeServerConnector
import dev.jdtech.jellyfin.testing.fakeRole
import dev.jdtech.jellyfin.testing.kotlinName
import kotlin.test.assertEquals
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/** #1360: the fallback moves only to an address where the saved server says who it is. */
class AddressFallbackModuleTest {
    private val serverId = ServerId("s1")
    private val home = ServerAddress(ServerAddressId.random(), serverId, "http://home:8096")
    private val remote = ServerAddress(ServerAddressId.random(), serverId, "https://remote.example")
    private val server = Server(serverId, "Server", home.id, null)

    private suspend fun movesWhenAnswer(answer: Boolean?): List<ServerAddressId> {
        val selected = mutableListOf<ServerAddressId>()
        val connector =
            object : ServerConnector by FakeServerConnector() {
                override suspend fun answersAt(address: String, serverId: ServerId) = answer
            }
        val fallback =
            AddressFallbackModule.provideAddressFallback(
                active =
                    ActiveServerHolder(
                        ActiveServer(
                            type = server.type,
                            serverId = serverId,
                            baseUrl = home.address,
                        ),
                    ),
                storedServers =
                    fakeRole<StoredServers> { _, method, _ ->
                        when (method.kotlinName) {
                            "serverWithAddresses" ->
                                ServerWithAddresses(server, listOf(home, remote), null)
                            else -> throw UnsupportedOperationException(method.kotlinName)
                        }
                    },
                selection = { id, _ -> selected.add(id) },
                connectors = ServerConnectors(mapOf(ServerType.JELLYFIN to connector)),
                serverSession = FakeServerSession(home.address),
            )
        fallback.probe { false }
        return selected
    }

    @Test
    fun `another server or an unknown one is not moved to`() = runTest {
        assertEquals(listOf(remote.id), movesWhenAnswer(true))
        assertEquals(emptyList(), movesWhenAnswer(false))
        assertEquals(emptyList(), movesWhenAnswer(null))
    }
}
