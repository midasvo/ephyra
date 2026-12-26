package dev.jdtech.jellyfin.server.jellyfin

import dev.jdtech.jellyfin.api.SafeSocketConnectionFactory
import kotlin.test.assertEquals
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.jellyfin.sdk.api.client.HttpClientOptions
import org.jellyfin.sdk.api.sockets.SocketConnection
import org.jellyfin.sdk.api.sockets.SocketConnectionFactory
import org.jellyfin.sdk.api.sockets.SocketConnectionState
import org.junit.jupiter.api.Test

/** #1387: when [SafeSocketConnectionFactory] tells where the socket connects to. */
class SafeSocketConnectionTest {
    private val steps = mutableListOf<String>()

    private fun TestScope.connection(): SocketConnection =
        SafeSocketConnectionFactory(Delegates()) { url, token -> steps += "told $url $token" }
            .create(HttpClientOptions(), backgroundScope)

    @Test
    fun `connecting closes the open socket, tells the target and then connects`() = runTest {
        val connected =
            connection().connect(URL, "app", "1", "device-id", "device", TOKEN, emptyList())

        assertEquals(true, connected)
        assertEquals(listOf("disconnect", "told $URL $TOKEN", "connect $URL $TOKEN"), steps)
    }

    // Without an address or a token the SDK calls disconnect, not connect.
    @Test
    fun `with nothing to connect to no target is told`() = runTest {
        connection().disconnect()

        assertEquals(listOf("disconnect"), steps)
    }

    private inner class Delegates : SocketConnectionFactory {
        override fun create(
            clientOptions: HttpClientOptions,
            scope: CoroutineScope,
        ): SocketConnection =
            object : SocketConnection {
                override val state =
                    MutableStateFlow<SocketConnectionState>(SocketConnectionState.Disconnected())

                override suspend fun connect(
                    url: String,
                    clientName: String,
                    clientVersion: String,
                    deviceId: String,
                    deviceName: String,
                    accessToken: String,
                    languages: List<String>,
                ): Boolean {
                    steps += "connect $url $accessToken"
                    return true
                }

                override suspend fun send(message: String): Boolean = true

                override suspend fun disconnect() {
                    steps += "disconnect"
                }
            }
    }

    private companion object {
        const val URL = "http://a.test/socket"
        const val TOKEN = "token-a"
    }
}
