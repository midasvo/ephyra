package dev.jdtech.jellyfin.core.server

import dev.jdtech.jellyfin.core.presentation.session.NoServerSession
import dev.jdtech.jellyfin.domain.common.model.UserId
import dev.jdtech.jellyfin.domain.common.model.toServerId
import dev.jdtech.jellyfin.domain.common.model.toUserId
import dev.jdtech.jellyfin.domain.server.model.AccountKey
import dev.jdtech.jellyfin.domain.server.model.ServerException
import dev.jdtech.jellyfin.domain.server.model.ServerType
import dev.jdtech.jellyfin.domain.server.port.ActiveServer
import dev.jdtech.jellyfin.domain.server.port.ActiveServerHolder
import dev.jdtech.jellyfin.domain.server.port.RequestWatcher
import dev.jdtech.jellyfin.domain.server.port.ServerSession
import dev.jdtech.jellyfin.domain.server.port.UserImage
import dev.jdtech.jellyfin.domain.server.port.WatchedRequest
import dev.jdtech.jellyfin.domain.userdata.port.UserDataPush
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/** #1366: [CurrentServerSession] is the session of the active type, also for what is running. */
@OptIn(ExperimentalCoroutinesApi::class)
class CurrentServerSessionTest {
    private val jellyfin = Session("jellyfin", probeTimeoutMs = 3_000)
    private val emby = Session("emby", probeTimeoutMs = 1_000)
    private val active = ActiveServerHolder(ActiveServer(type = "jellyfin"))
    private val session =
        CurrentServerSession(
            mapOf(ServerType.JELLYFIN to jellyfin, ServerType.EMBY to emby),
            active,
        )

    private fun use(type: String?) = active.switchTo(ActiveServer(type = type))

    /** Collects [flow] in the background into the list this returns, subscribed on return. */
    private fun <T> TestScope.collecting(flow: Flow<T>): List<T> {
        val seen = mutableListOf<T>()
        backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) { flow.collect { seen += it } }
        return seen
    }

    @Test
    fun `values and calls are the active type's`() = runTest {
        for ((type, expected) in listOf("jellyfin" to jellyfin, "emby" to emby, null to jellyfin)) {
            use(type)

            assertEquals(expected.baseUrl, session.baseUrl)
            assertEquals(expected.userId, session.userId)
            assertEquals(expected.accessToken, session.accessToken)
            assertEquals(expected.probeTimeoutMs, session.probeTimeoutMs)
            assertEquals(expected.userImageUrl(USER, "t"), session.userImageUrl(USER, "t"))
            assertEquals(expected.currentUserImage(), session.currentUserImage())
            assertEquals(expected === emby, session.probe())
            assertEquals(expected === emby, session.isTokenValid())
            assertEquals(expected === emby, session.autoPlayNextEpisode())
        }
    }

    @Test
    fun `a running collector of the refused tokens follows a switch and back`() = runTest {
        val seen = collecting(session.unauthorized)
        jellyfin.unauthorized.tryEmit("j1")
        runCurrent()

        use("emby")
        runCurrent()
        jellyfin.unauthorized.tryEmit("j2")
        emby.unauthorized.tryEmit("e1")
        runCurrent()

        use("jellyfin")
        runCurrent()
        emby.unauthorized.tryEmit("e2")
        jellyfin.unauthorized.tryEmit("j3")
        runCurrent()

        assertEquals(listOf("j1", "e1", "j3"), seen)
    }

    @Test
    fun `a running collector of the returned server follows a switch`() = runTest {
        val seen = collecting(session.serverReturned)

        use("emby")
        runCurrent()
        jellyfin.serverReturned.tryEmit(Unit)
        runCurrent()
        assertEquals(0, seen.size)

        emby.serverReturned.tryEmit(Unit)
        runCurrent()
        assertEquals(1, seen.size)
    }

    @Test
    fun `a running collector of the pushes follows a switch`() = runTest {
        val seen = collecting(session.userDataChanges())
        jellyfin.pushes.tryEmit(push(1))
        runCurrent()

        use("emby")
        runCurrent()
        jellyfin.pushes.tryEmit(push(2))
        emby.pushes.tryEmit(push(3))
        runCurrent()

        assertEquals(listOf(push(1), push(3)), seen)
        assertEquals(0, jellyfin.pushes.subscriptionCount.value)
    }

    @Test
    fun `the socket is kept on the server switched to, and closed on the other`() = runTest {
        collecting(session.keepAlive())
        assertEquals(1 to 0, jellyfin.keptAlive to emby.keptAlive)

        use("emby")
        runCurrent()
        assertEquals(0 to 1, jellyfin.keptAlive to emby.keptAlive)

        // A type without an adapter has no socket; the collector is there for the next server.
        use("plex")
        runCurrent()
        assertEquals(0 to 0, jellyfin.keptAlive to emby.keptAlive)

        use("jellyfin")
        runCurrent()
        assertEquals(1 to 0, jellyfin.keptAlive to emby.keptAlive)
    }

    @Test
    fun `another server, address or user of the same type keeps the subscription`() = runTest {
        use(null)
        collecting(session.keepAlive())

        active.switchTo(ActiveServer(type = "jellyfin", baseUrl = "http://a.example"))
        runCurrent()
        active.onSameServer { it.copy(baseUrl = "http://b.example", userId = USER) }
        runCurrent()

        assertEquals(1, jellyfin.keptAlive)
        assertEquals(1, jellyfin.keepAliveCalls)
    }

    @Test
    fun `a slow collector gets what it gets from the adapter itself`() = runTest {
        suspend fun seenBy(flow: Flow<String>): List<String> {
            val seen = mutableListOf<String>()
            val busy = CompletableDeferred<Unit>()
            val job =
                backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) {
                    flow.collect {
                        seen += it
                        busy.await()
                    }
                }
            // At once after the subscription, and three while the collector is busy with the first.
            jellyfin.unauthorized.tryEmit("1")
            runCurrent()
            for (token in listOf("2", "3", "4")) {
                jellyfin.unauthorized.tryEmit(token)
                runCurrent()
            }
            busy.complete(Unit)
            runCurrent()
            job.cancel()
            runCurrent()
            return seen
        }

        val direct = seenBy(jellyfin.unauthorized)

        assertEquals(listOf("1", "4"), direct)
        assertEquals(direct, seenBy(session.unauthorized))
    }

    @Test
    fun `a switch does not cut off a collector that is handling a value`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val handled = mutableListOf<String>()
        backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) {
            session.unauthorized.collect {
                if (it == "j1") gate.await()
                handled += it
            }
        }
        jellyfin.unauthorized.tryEmit("j1")
        runCurrent()

        use("emby")
        runCurrent()
        assertEquals(emptyList(), handled)
        gate.complete(Unit)
        runCurrent()
        emby.unauthorized.tryEmit("e1")
        runCurrent()

        assertEquals(listOf("j1", "e1"), handled)
    }

    @Test
    fun `a collector that switches the server itself finishes and hears the new one`() = runTest {
        val handled = mutableListOf<String>()
        backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) {
            session.unauthorized.collect {
                if (it == "j1") {
                    use("emby")
                    // Suspends after its own switch, as a sign-out does: it must not be cut off.
                    delay(100)
                }
                handled += it
            }
        }
        jellyfin.unauthorized.tryEmit("j1")
        runCurrent()
        assertEquals(emptyList(), handled)

        advanceTimeBy(101)
        runCurrent()
        jellyfin.unauthorized.tryEmit("j2")
        emby.unauthorized.tryEmit("e1")
        runCurrent()

        assertEquals(listOf("j1", "e1"), handled)
    }

    @Test
    fun `the pushes end and fail with the adapter's, so the listener subscribes again`() = runTest {
        jellyfin.pushFlow = { flowOf(push(1), push(2)) }
        assertEquals(listOf(push(1), push(2)), session.userDataChanges().toList())
        assertEquals(push(1), session.userDataChanges().first())

        jellyfin.pushFlow = { flow { throw ServerException.Unreachable() } }
        assertFailsWith<ServerException.Unreachable> { session.userDataChanges().toList() }
    }

    @Test
    fun `a collector that stops while a switch waits for it stops`() = runTest {
        val gate = CompletableDeferred<Unit>()
        var first: String? = null
        var calls = 0
        val job =
            launch(start = CoroutineStart.UNDISPATCHED) {
                first =
                    session.unauthorized.first {
                        calls++
                        gate.await()
                        true
                    }
            }
        jellyfin.unauthorized.tryEmit("j1")
        runCurrent()
        use("emby")
        runCurrent()
        gate.complete(Unit)
        runCurrent()

        assertTrue(job.isCompleted)
        assertEquals("j1", first)
        assertEquals(1, calls)
    }

    @Test
    fun `the watcher set once reaches the adapter of every type`() {
        assertNull(session.requestWatcher)
        val watcher =
            object : RequestWatcher {
                override fun onStarted(): WatchedRequest = error("not called")
            }

        // Also when it is set while a type without an adapter is in use.
        use("plex")
        session.requestWatcher = watcher

        assertSame(watcher, session.requestWatcher)
        assertSame(watcher, jellyfin.requestWatcher)
        assertSame(watcher, emby.requestWatcher)

        session.requestWatcher = null
        assertNull(jellyfin.requestWatcher)
        assertNull(emby.requestWatcher)
    }

    @Test
    fun `a type without an adapter has no session, and a later server is still heard`() = runTest {
        use("plex")
        val refused = collecting(session.unauthorized)
        val returned = collecting(session.serverReturned)

        assertNull(session.baseUrl)
        assertNull(session.userId)
        assertNull(session.accessToken)
        assertNull(session.userImageUrl(USER, "t"))
        assertNull(session.probe())
        assertFalse(session.probeTimeoutMs == 0L)
        assertEquals(emptyList(), session.userDataChanges().toList())
        assertFailsWith<ServerException> { session.isTokenValid() }

        use("jellyfin")
        runCurrent()
        jellyfin.unauthorized.tryEmit("j1")
        jellyfin.serverReturned.tryEmit(Unit)
        runCurrent()

        assertEquals(listOf("j1"), refused)
        assertEquals(1, returned.size)
    }

    /** Hot flows as the Jellyfin client's: nothing replayed, the newest value kept. */
    private class Session(private val name: String, override val probeTimeoutMs: Long) :
        ServerSession by NoServerSession {
        override val baseUrl = "http://$name.example"
        override val userId = name.toUserId()
        override val accessToken = "token-$name"
        override var requestWatcher: RequestWatcher? = null
        override val unauthorized = hot<String>()
        override val serverReturned = hot<Unit>()
        val pushes = hot<UserDataPush>()
        var pushFlow: () -> Flow<UserDataPush> = { pushes }
        var keptAlive = 0
        var keepAliveCalls = 0

        override suspend fun probe(): Boolean = name == "emby"

        override suspend fun isTokenValid(): Boolean = name == "emby"

        override suspend fun autoPlayNextEpisode(): Boolean = name == "emby"

        override suspend fun currentUserImage() = UserImage(userId, name)

        override fun userImageUrl(userId: UserId, tag: String) = "$baseUrl/$tag"

        override fun userDataChanges(): Flow<UserDataPush> = pushFlow()

        override fun keepAlive(): Flow<Nothing> = flow {
            keepAliveCalls++
            keptAlive++
            try {
                awaitCancellation()
            } finally {
                keptAlive--
            }
        }

        private fun <T> hot() =
            MutableSharedFlow<T>(
                extraBufferCapacity = 1,
                onBufferOverflow = BufferOverflow.DROP_OLDEST,
            )
    }

    private companion object {
        val USER: UserId = "00000000-0000-0000-0000-00000000000a".toUserId()

        fun push(number: Int) =
            UserDataPush(AccountKey("server".toServerId(), "user-$number".toUserId()), emptyList())
    }
}
