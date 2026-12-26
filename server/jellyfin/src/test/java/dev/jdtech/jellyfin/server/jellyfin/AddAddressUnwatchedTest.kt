package dev.jdtech.jellyfin.server.jellyfin

import android.app.Application
import android.content.Context
import android.provider.Settings
import com.sun.net.httpserver.HttpServer
import dev.jdtech.jellyfin.api.JellyfinApi
import dev.jdtech.jellyfin.domain.common.model.toServerId
import dev.jdtech.jellyfin.domain.server.port.RequestWatcher
import dev.jdtech.jellyfin.domain.server.port.WatchedRequest
import java.net.InetSocketAddress
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.junit.jupiter.RobolectricExtension

/**
 * CE (#760): checking an address for a saved server is not a request to the server in use. Its
 * answers and failures must not reach the request watcher (the reachability banner) and the base
 * URL of the client in use stays as it is. #761: the check moved from the setup repository to
 * [JellyfinServerConnector.findAddress], which `SetupRepositoryImpl.addAddress` calls.
 */
@ExtendWith(RobolectricExtension::class)
@Config(sdk = [34], application = Application::class)
class AddAddressUnwatchedTest {
    private val serverId = "server"
    private val inUse = "http://10.0.2.2:8096"

    private class CountingWatcher : RequestWatcher, WatchedRequest {
        val calls = AtomicInteger()

        override fun onStarted(): WatchedRequest {
            calls.incrementAndGet()
            return this
        }

        override fun onAnswered() {
            calls.incrementAndGet()
        }

        override fun onUnanswered() {
            calls.incrementAndGet()
        }

        override fun onCancelled() {
            calls.incrementAndGet()
        }
    }

    @Test
    fun `checking an address does not reach the request watcher or the base url`() = runBlocking {
        val context: Context = RuntimeEnvironment.getApplication()
        Settings.Secure.putString(context.contentResolver, Settings.Secure.ANDROID_ID, "test")
        val jellyfinApi = JellyfinApi(context)
        val watcher = CountingWatcher()
        jellyfinApi.requestWatcher = watcher
        jellyfinApi.api.update(baseUrl = inUse)
        val connector = JellyfinServerConnector(jellyfinApi)

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/System/Info/Public") { exchange ->
            val body =
                """{"Id":"$serverId","ServerName":"Ephyra Test","Version":"10.11.0",""" +
                    """"ProductName":"Jellyfin Server","StartupWizardCompleted":true}"""
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, body.toByteArray().size.toLong())
            exchange.responseBody.use { it.write(body.toByteArray()) }
        }
        val executor = Executors.newCachedThreadPool()
        server.executor = executor
        server.start()
        try {
            val stubAddress = "http://127.0.0.1:${server.address.port}"
            // The SDK normalises the input: the trailing slash goes.
            assertEquals(stubAddress, connector.findAddress("$stubAddress/", serverId.toServerId()))
            // Another server's id is not a match.
            assertNull(connector.findAddress(stubAddress, "another server".toServerId()))
            // A second address that nobody answers: failures must stay unseen as well.
            assertNull(connector.findAddress("http://127.0.0.1:9", serverId.toServerId()))

            assertEquals(0, watcher.calls.get())
            assertEquals(inUse, jellyfinApi.api.baseUrl)
        } finally {
            server.stop(0)
            executor.shutdownNow()
        }
    }

    @Test
    fun `a saved address is asked with one request, to that address alone`() = runBlocking {
        // #1338: the candidates the SDK makes from an address (other ports) are not asked, so one
        // that hangs cannot hold the answer past the address fallback's limit.
        val context: Context = RuntimeEnvironment.getApplication()
        Settings.Secure.putString(context.contentResolver, Settings.Secure.ANDROID_ID, "test")
        val jellyfinApi = JellyfinApi(context)
        val watcher = CountingWatcher()
        jellyfinApi.requestWatcher = watcher
        jellyfinApi.api.update(baseUrl = inUse, accessToken = "secret")
        val connector = JellyfinServerConnector(jellyfinApi)

        val requests = Collections.synchronizedList(mutableListOf<String>())
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            requests +=
                exchange.requestURI.path +
                    " " +
                    exchange.requestHeaders.getFirst("Authorization").orEmpty()
            val body =
                """{"Id":"$serverId","ServerName":"Ephyra Test","Version":"10.11.0",""" +
                    """"ProductName":"Jellyfin Server","StartupWizardCompleted":true}"""
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, body.toByteArray().size.toLong())
            exchange.responseBody.use { it.write(body.toByteArray()) }
        }
        val executor = Executors.newCachedThreadPool()
        server.executor = executor
        server.start()
        try {
            val stubAddress = "http://127.0.0.1:${server.address.port}"
            assertEquals(true, connector.answersAt(stubAddress, serverId.toServerId()))
            assertEquals(1, requests.size)
            assertEquals(true, requests.single().startsWith("/System/Info/Public "))
            // The token of the server in use does not go to another address.
            assertEquals(false, "secret" in requests.single())

            // Another server answers there, or nobody does (#1360: null, not known).
            assertEquals(false, connector.answersAt(stubAddress, "another server".toServerId()))
            assertNull(connector.answersAt("http://127.0.0.1:9", serverId.toServerId()))

            // A redirect is not followed: the answer has to come from the address itself.
            val redirecting = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            redirecting.createContext("/") { exchange ->
                exchange.responseHeaders.add("Location", "$stubAddress/System/Info/Public")
                exchange.sendResponseHeaders(302, -1)
                exchange.close()
            }
            redirecting.start()
            try {
                val before = requests.size
                val elsewhere = "http://127.0.0.1:${redirecting.address.port}"
                assertNull(connector.answersAt(elsewhere, serverId.toServerId()))
                assertEquals(before, requests.size)
            } finally {
                redirecting.stop(0)
            }

            assertEquals(0, watcher.calls.get())
            assertEquals(inUse, jellyfinApi.api.baseUrl)
        } finally {
            server.stop(0)
            executor.shutdownNow()
        }
    }

    @Test
    fun `only an id that can be read says who is at an address`() = runBlocking {
        // #1360: a login is refused on false, so anything else than another id has to be null.
        val context: Context = RuntimeEnvironment.getApplication()
        Settings.Secure.putString(context.contentResolver, Settings.Secure.ANDROID_ID, "test")
        val connector = JellyfinServerConnector(JellyfinApi(context))
        val other = """{"Id":"other","ServerName":"Ephyra Test","Version":"10.11.0"}"""
        val stalled = CountDownLatch(1)
        val reached = CountDownLatch(2)

        val executor = Executors.newCachedThreadPool()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        fun answer(path: String, status: Int, body: String, before: () -> Unit = {}) {
            server.createContext("/$path/System/Info/Public") { exchange ->
                before()
                exchange.responseHeaders.add("Content-Type", "application/json")
                exchange.responseHeaders.add("Location", "/other/System/Info/Public")
                exchange.sendResponseHeaders(status, body.toByteArray().size.toLong())
                exchange.responseBody.use { it.write(body.toByteArray()) }
            }
        }
        answer("other", 200, other)
        // Servers the discovery rates as unsuitable (resolve throws for them) do say who they are.
        answer("outdated", 200, """{"Id":"other","ServerName":"Old","Version":"10.3.0"}""")
        answer("emby", 200, """{"Id":"other","Version":"4.8.0.0","ProductName":"Emby Server"}""")
        answer("no-id", 200, """{"ServerName":"Ephyra Test","Version":"10.11.0"}""")
        answer("blank-id", 200, """{"Id":"","ServerName":"Ephyra Test"}""")
        answer("html", 200, "<html>Sign in to this network</html>")
        for (status in listOf(301, 302, 307, 308, 401, 403, 404, 500, 503)) {
            answer("$status", status, other)
        }
        answer("stalled", 200, other) {
            reached.countDown()
            stalled.await()
        }
        server.executor = executor
        server.start()
        try {
            suspend fun ask(path: String) =
                connector.answersAt(
                    "http://127.0.0.1:${server.address.port}/$path",
                    serverId.toServerId(),
                )

            for (path in listOf("other", "outdated", "emby")) {
                assertEquals(false, ask(path), path)
            }
            for (path in
                listOf(
                    "no-id",
                    "blank-id",
                    "html",
                    "301",
                    "302",
                    "307",
                    "308",
                    "401",
                    "403",
                    "404",
                ) + listOf("500", "503", "stalled")) {
                assertNull(ask(path), path)
            }

            // TLS to a port that does not speak it, and a name that does not exist.
            val port = server.address.port
            assertNull(connector.answersAt("https://127.0.0.1:$port", serverId.toServerId()))
            assertNull(connector.answersAt("http://nobody.invalid", serverId.toServerId()))

            // Cancelled while it waits: that is no answer of any kind.
            var result: Result<Boolean?>? = null
            val waiting = launch(Dispatchers.IO) { result = runCatching { ask("stalled") } }
            assertTrue(withContext(Dispatchers.IO) { reached.await(10, TimeUnit.SECONDS) })
            waiting.cancelAndJoin()
            assertIs<CancellationException>(result?.exceptionOrNull())
        } finally {
            stalled.countDown()
            server.stop(0)
            executor.shutdownNow()
        }
    }
}
