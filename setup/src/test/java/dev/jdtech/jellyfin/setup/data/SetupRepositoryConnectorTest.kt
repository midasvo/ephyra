package dev.jdtech.jellyfin.setup.data

import android.app.Application
import android.content.Context
import dev.jdtech.jellyfin.application.downloads.port.DownloadsOfServer
import dev.jdtech.jellyfin.application.downloads.port.ServerDownloads
import dev.jdtech.jellyfin.application.log.port.AppLog
import dev.jdtech.jellyfin.application.playback.port.PlaybackReports
import dev.jdtech.jellyfin.application.playback.service.LastReports
import dev.jdtech.jellyfin.application.playback.service.PlaybackEvents
import dev.jdtech.jellyfin.application.playback.service.PlaybackReporter
import dev.jdtech.jellyfin.application.server.port.ServerAddresses
import dev.jdtech.jellyfin.application.server.port.StoredServers
import dev.jdtech.jellyfin.application.server.port.StoredUsers
import dev.jdtech.jellyfin.core.R as CoreR
import dev.jdtech.jellyfin.core.server.ServerConnectors
import dev.jdtech.jellyfin.domain.common.model.ItemId
import dev.jdtech.jellyfin.domain.common.model.ServerAddressId
import dev.jdtech.jellyfin.domain.common.model.ServerId
import dev.jdtech.jellyfin.domain.common.model.asString
import dev.jdtech.jellyfin.domain.common.model.toItemId
import dev.jdtech.jellyfin.domain.common.model.toServerId
import dev.jdtech.jellyfin.domain.common.model.toUserId
import dev.jdtech.jellyfin.domain.server.model.QuickConnectState
import dev.jdtech.jellyfin.domain.server.model.Server
import dev.jdtech.jellyfin.domain.server.model.ServerAddress
import dev.jdtech.jellyfin.domain.server.model.ServerCapabilities
import dev.jdtech.jellyfin.domain.server.model.ServerException
import dev.jdtech.jellyfin.domain.server.model.ServerType
import dev.jdtech.jellyfin.domain.server.model.ServerWithAddressAndUser
import dev.jdtech.jellyfin.domain.server.model.ServerWithAddresses
import dev.jdtech.jellyfin.domain.server.model.User
import dev.jdtech.jellyfin.domain.server.port.ActiveServer
import dev.jdtech.jellyfin.domain.server.port.AuthenticatedUser
import dev.jdtech.jellyfin.domain.server.port.PublicUser
import dev.jdtech.jellyfin.domain.server.port.ServerConnectException
import dev.jdtech.jellyfin.domain.server.port.ServerIssue
import dev.jdtech.jellyfin.domain.server.port.UnsupportedServerTypeException
import dev.jdtech.jellyfin.models.ExceptionUiText
import dev.jdtech.jellyfin.models.ExceptionUiTexts
import dev.jdtech.jellyfin.models.UiText
import dev.jdtech.jellyfin.settings.domain.AppPreferences
import dev.jdtech.jellyfin.setup.R as SetupR
import dev.jdtech.jellyfin.setup.domain.AddressRejected
import dev.jdtech.jellyfin.setup.domain.ServerRemovals
import dev.jdtech.jellyfin.testing.FakeRoles
import dev.jdtech.jellyfin.testing.asServerAddressId
import dev.jdtech.jellyfin.testing.asServerId
import dev.jdtech.jellyfin.testing.asUserId
import dev.jdtech.jellyfin.testing.kotlinName
import java.util.Collections
import java.util.UUID
import javax.inject.Provider
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.junit.jupiter.RobolectricExtension

/**
 * #761: the repository keeps the bookkeeping in Room and talks to the server through the connector.
 * The messages for a refused address are the ones the SDK's issues gave, calls go to the address
 * the client uses, and the client is switched where it was before.
 */
@ExtendWith(RobolectricExtension::class)
@Config(sdk = [34], application = Application::class)
class SetupRepositoryConnectorTest {
    private val context: Context by lazy { RuntimeEnvironment.getApplication() }

    private val alice =
        User(
            UUID.randomUUID().toString().toUserId(),
            "alice",
            serverId = "a".toServerId(),
            accessToken = "token-a",
        )
    private val inRoom =
        ServerAddress(ServerAddressId.random(), "a".toServerId(), "https://a.example")
    private val other =
        ServerAddress(ServerAddressId.random(), "a".toServerId(), "http://a.local:8096")
    private var server = Server("a".toServerId(), "Server a", inRoom.id, alice.id)
    private val users = mutableMapOf(alice.id to alice)
    private val addresses = mutableListOf(inRoom, other)

    /** The Room calls in order, with their first argument. */
    private val writes: MutableList<String> = Collections.synchronizedList(mutableListOf())

    /**
     * #988: runs once, right after the next read of the server row: another write to the row
     * landing between a caller's read and its write.
     */
    private var afterServerRead: (() -> Unit)? = null

    /** #1437: another removal deleted the server's row. */
    private var serverRowGone = false

    private val database =
        FakeRoles(StoredServers::class, ServerAddresses::class, StoredUsers::class) {
            _,
            method,
            args ->
            when (method.kotlinName) {
                "server" ->
                    server
                        .takeIf { it.id == args[0].asServerId() }
                        .also {
                            afterServerRead?.let {
                                afterServerRead = null
                                it()
                            }
                        }
                "user" -> users[args[0].asUserId()]
                "address" -> addresses.single { it.id == args[0].asServerAddressId() }
                "serverWithAddresses" -> ServerWithAddresses(server, addresses.toList(), null)
                "serverWithAddressAndUser" ->
                    if (serverRowGone) null
                    else
                        ServerWithAddressAndUser(
                            server,
                            addresses.single { it.id == server.currentServerAddressId },
                            server.currentUserId?.let { users[it] },
                        )
                "insertUser" -> {
                    val user = args[0] as User
                    users[user.id] = user
                    writes += "insertUser ${user.name}"
                    Unit
                }
                "setCurrentUser" -> {
                    server = server.copy(currentUserId = args[1].asUserId())
                    writes += "updateServerCurrentUser ${args[0]}"
                    Unit
                }
                "clearCurrentUser" -> {
                    server = server.copy(currentUserId = null)
                    writes += "clearServerCurrentUser ${args[0]}"
                    Unit
                }
                "setCurrentAddress" -> {
                    server = server.copy(currentServerAddressId = args[1].asServerAddressId())
                    writes += "updateServerCurrentAddress ${args[0]}"
                    Unit
                }
                "serversWithAddresses" ->
                    listOf(ServerWithAddresses(server, addresses.toList(), null))
                "users" -> users.values.filter { it.serverId == args[0].asServerId() }
                "deleteServer" -> {
                    writes += "deleteServer ${args[0]}"
                    Unit
                }
                "deleteUser" -> {
                    users.remove(args[0].asUserId())
                    writes += "deleteUser"
                    Unit
                }
                "insertAddress" -> {
                    addresses += args[0] as ServerAddress
                    writes += "insertServerAddress ${(args[0] as ServerAddress).address}"
                    Unit
                }
                "toString" -> "FakeServerStore"
                else -> throw UnsupportedOperationException(method.kotlinName)
            }
        }

    private val connector = FakeServerConnector()

    /** CE (#1359): two downloads of any server; the test may hold up their deletion. */
    private var onDeleteDownloads: suspend () -> Unit = {}
    private val downloads =
        object : ServerDownloads {
            override suspend fun of(serverId: ServerId) = DownloadsOfServer(2, 46_000_000L)

            override suspend fun deleteAll(serverId: ServerId) {
                onDeleteDownloads()
                writes += "deleteDownloads ${serverId.asString()}"
            }
        }

    /** Points at another address than Room's current one, as after re-adding the server. */
    private val session =
        RecordingServerSession(
            baseUrl = other.address,
            accessToken = "token-a",
            userId = alice.id,
            serverId = "a".toServerId(),
        )

    private val preferences by lazy {
        AppPreferences(context.getSharedPreferences("test", Context.MODE_PRIVATE)).also {
            it.setValue(it.currentServer, "a")
        }
    }

    /** #1437: the last reports of the player, which a sign-out lets go first. */
    private val lastReports = LastReports()

    private val repository by lazy {
        SetupRepositoryImpl(
            ServerConnectors(mapOf(ServerType.JELLYFIN to connector)),
            database.role(),
            database.role(),
            database.role(),
            preferences,
            session.active,
            Provider { downloads },
            lastReports,
        )
    }

    /** A message as its string resource and arguments; one thrown as ExceptionUiText is single. */
    private data class Message(val resId: Int, val args: List<Any>, val single: Boolean = false)

    private fun UiText.message(single: Boolean = false) =
        (this as UiText.StringResource).let { Message(it.resId, it.args.toList(), single) }

    private fun messagesOf(error: Throwable): List<Message> =
        when (error) {
            is ExceptionUiText -> listOf(error.uiText.message(single = true))
            is ExceptionUiTexts -> error.uiTexts.map { it.message() }
            else -> throw error
        }

    private fun refusal(vararg issues: ServerIssue): List<Message> {
        connector.onResolve = { throw ServerConnectException(issues.toList()) }
        val error = runCatching { runBlocking { repository.addServer("jf.example") } }
        return messagesOf(error.exceptionOrNull()!!)
    }

    @Test
    fun `a refused address says what the issues said`() {
        assertEquals(
            listOf(Message(SetupR.string.add_server_error_not_found, emptyList(), single = true)),
            refusal(),
        )
        assertEquals(
            listOf(Message(SetupR.string.add_server_error_no_id, emptyList(), single = true)),
            refusal(ServerIssue(ServerIssue.Kind.NO_ID)),
        )
        assertEquals(
            listOf(
                Message(SetupR.string.add_server_error_outdated, listOf("10.7.0")),
                Message(SetupR.string.add_server_error_version, listOf("10.7.0")),
                Message(SetupR.string.add_server_error_not_jellyfin, listOf("Emby Server")),
                Message(SetupR.string.add_server_error_not_jellyfin, listOf("")),
                Message(SetupR.string.add_server_error_slow, listOf("4200")),
                Message(CoreR.string.unknown_error, emptyList()),
            ),
            refusal(
                ServerIssue(ServerIssue.Kind.OUTDATED_VERSION, "10.7.0"),
                ServerIssue(ServerIssue.Kind.UNSUPPORTED_VERSION, "10.7.0"),
                ServerIssue(ServerIssue.Kind.NOT_THIS_SERVER_TYPE, "Emby Server"),
                ServerIssue(ServerIssue.Kind.NOT_THIS_SERVER_TYPE, ""),
                ServerIssue(ServerIssue.Kind.SLOW_RESPONSE, "4200"),
                ServerIssue(ServerIssue.Kind.UNKNOWN),
            ),
        )
    }

    @Test
    fun `a blank address is refused before the connector is asked`() {
        val error = runCatching { runBlocking { repository.addServer("  ") } }
        assertEquals(
            listOf(Message(SetupR.string.add_server_error_empty_address, emptyList(), true)),
            messagesOf(error.exceptionOrNull()!!),
        )
    }

    @Test
    fun `a login goes to the client's address, then saves the user, then signs the client in`() =
        runBlocking {
            val bob = UUID.randomUUID().toString().toUserId()
            connector.onLogin = { username, _ ->
                writes += "login $username"
                AuthenticatedUser(bob, "bob", "a".toServerId(), "token-b", "tag")
            }

            repository.login("bob", "secret")

            assertEquals(listOf("login" to other.address), connector.calls.toList())
            assertEquals(
                listOf("login bob", "insertUser bob", "updateServerCurrentUser a"),
                writes.toList(),
            )
            assertEquals(User(bob, "bob", "a".toServerId(), "token-b", "tag"), users[bob])
            assertEquals(
                listOf(RecordingServerSession.Use(other.address, "token-b", bob)),
                session.uses.toList(),
            )
        }

    /** [login] ends in [T], with nothing sent to the server and nothing changed in the app. */
    private inline fun <reified T : ServerException> assertRefused(
        noinline login: suspend () -> Unit,
    ): T {
        val error = assertFailsWith<T> { runBlocking { login() } }
        assertEquals(emptyList(), connector.calls.toList())
        assertEquals(emptyList(), writes.toList())
        assertTrue(session.uses.isEmpty())
        return error
    }

    @Test
    fun `no login goes to another server at the saved address`() {
        connector.onAnswersAt = { _, _ -> false }

        for (login in
            listOf<suspend () -> Unit>(
                { repository.login("bob", "secret") },
                { repository.loginWithSecret("secret") },
                { repository.initiateQuickConnect() },
            )) {
            assertEquals(
                other.address,
                assertRefused<ServerException.OtherServer>(login).address,
            )
        }
    }

    /** Bob, as the server with [serverId] signs him in. */
    private fun bobFrom(serverId: String) =
        AuthenticatedUser(
            UUID.randomUUID().toString().toUserId(),
            "bob",
            serverId.toServerId(),
            "token-b",
            null,
        )

    @Test
    fun `an ordinary login asks who is there once and sends its password once`() = runBlocking {
        connector.onLogin = { _, _ -> bobFrom("a") }

        assertTrue(repository.login("bob", "secret"))

        assertEquals(listOf(other.address), connector.answersAtCalls.toList())
        assertEquals(listOf("login" to other.address), connector.calls.toList())
    }

    @Test
    fun `a login goes ahead when it is not known who is there`() = runBlocking {
        // A slow server, a redirect, an error status or an answer without an id.
        connector.onAnswersAt = { _, _ -> null }
        val bob = bobFrom("a")
        connector.onLogin = { _, _ -> bob }
        connector.onLoginWithQuickConnect = { bob }
        connector.onStartQuickConnect = { QuickConnectState("123456", "secret", false) }

        assertTrue(repository.login("bob", "secret"))
        assertEquals("123456", repository.initiateQuickConnect().code)
        assertTrue(repository.loginWithSecret("secret"))

        assertEquals(List(3) { other.address }, connector.answersAtCalls.toList())
        assertEquals(
            listOf("login", "startQuickConnect", "loginWithQuickConnect"),
            connector.calls.map { it.first },
        )
        assertEquals(bob.id, server.currentUserId)
        assertEquals("token-b", session.accessToken)
    }

    @Test
    fun `a server that is down gives the failure of the login itself`() {
        connector.onAnswersAt = { _, _ -> null }
        connector.onLogin = { _, _ -> throw ServerException.Timeout() }

        assertFailsWith<ServerException.Timeout> {
            runBlocking { repository.login("bob", "secret") }
        }

        assertEquals(listOf("login" to other.address), connector.calls.toList())
        assertEquals(emptyList(), writes.toList())
    }

    @Test
    fun `a login another server answered after all is signed out there and not saved`() {
        for (check in listOf(null, true)) {
            val ended = mutableListOf<String>()
            connector.onAnswersAt = { _, _ -> check }
            connector.onEndSession = { ended.add(it) }
            connector.onLogin = { _, _ -> bobFrom("reinstalled") }

            assertFailsWith<ServerException.OtherServer> {
                runBlocking { repository.login("bob", "secret") }
            }

            assertEquals(listOf("token-b"), ended)
            assertEquals(setOf(alice.id), users.keys.toSet())
            assertEquals(emptyList(), writes.toList())
            assertTrue(session.uses.isEmpty())
        }
    }

    @Test
    fun `the public users come from the client's address and belong to the server asked about`() =
        runBlocking {
            val id = UUID.randomUUID().toString().toUserId()
            connector.onPublicUsers = { listOf(PublicUser(id, "carol", null)) }

            val publicUsers = repository.getPublicUsers("b".toServerId())

            assertEquals(listOf("publicUsers" to other.address), connector.calls.toList())
            assertEquals(listOf(User(id, "carol", serverId = "b".toServerId())), publicUsers)
        }

    @Test
    fun `removing the signed-in user signs it out and clears the client's token`() = runBlocking {
        connector.onEndSession = { token ->
            writes += "endSession $token"
            true
        }

        repository.deleteUser(alice.id)

        assertEquals(listOf("endSession" to inRoom.address), connector.calls.toList())
        assertEquals(
            listOf("clearServerCurrentUser a", "deleteUser", "endSession token-a"),
            writes.toList(),
        )
        assertEquals(
            listOf(RecordingServerSession.Use(other.address, null, null)),
            session.uses.toList(),
        )
    }

    @Test
    fun `removing a server deletes its downloads first and its row last`() = runBlocking {
        connector.onEndSession = { token ->
            writes += "endSession $token"
            true
        }

        repository.deleteServer("a".toServerId())

        assertEquals(
            listOf("deleteDownloads a", "endSession token-a", "deleteServer a"),
            writes.toList(),
        )
    }

    /** #1437: a movie plays on the account in use, as `PlayerViewModel` plays it. */
    private suspend fun TestScope.play(onStop: suspend () -> Unit) {
        val reports =
            object : PlaybackReports {
                override suspend fun postPlaybackStart(
                    itemId: ItemId,
                    positionTicks: Long?,
                    transcoded: Boolean,
                    playedOn: ActiveServer?,
                ) = Unit

                override suspend fun postPlaybackProgress(
                    itemId: ItemId,
                    positionTicks: Long,
                    isPaused: Boolean,
                    transcoded: Boolean,
                    playedOn: ActiveServer?,
                ) = Unit

                override suspend fun postPlaybackStop(
                    itemId: ItemId,
                    positionTicks: Long,
                    playedPercentage: Int?,
                    playedOn: ActiveServer?,
                ) {
                    onStop()
                    writes += "stop ${playedOn?.accessToken}"
                }
            }
        val io = StandardTestDispatcher(testScheduler)
        val reporter =
            PlaybackReporter(
                reports,
                PlaybackEvents(),
                backgroundScope,
                io,
                AppLog.NONE,
                session.active,
                lastReports,
            )
        reporter.onItemTransition("movie".toItemId())
        reporter.updatePosition(positionMs = 60_000L, durationMs = 600_000L)
        backgroundScope.launch { reporter.stopWhenAccountLeft { writes += "player stops" } }
        runCurrent()
        connector.onEndSession = { token ->
            writes += "endSession $token"
            true
        }
    }

    @Test
    fun `removing the user in use sends the stop of its video before the token is ended`() =
        runTest {
            play(onStop = { delay(500) })

            repository.deleteUser(alice.id)

            assertEquals(
                listOf(
                    "clearServerCurrentUser a",
                    "deleteUser",
                    "player stops",
                    "stop token-a",
                    "endSession token-a",
                ),
                writes.toList(),
            )
        }

    @Test
    fun `removing the server in use sends the stop of its video before the token is ended`() =
        runTest {
            play(onStop = { delay(500) })

            repository.deleteServer("a".toServerId())

            assertEquals(
                listOf("stop token-a", "endSession token-a", "deleteServer a"),
                writes.filterNot { it == "player stops" || it.startsWith("deleteDownloads") },
            )
        }

    @Test
    fun `a stop the server does not answer holds a sign-out up for two seconds at most`() =
        runTest {
            play(onStop = { awaitCancellation() })

            repository.deleteUser(alice.id)

            assertEquals("endSession token-a", writes.last())
            assertEquals(2_000L, testScheduler.currentTime)
        }

    @Test
    fun `the token is ended also when the server is removed while the last stop goes out`() =
        runTest {
            play(onStop = { delay(500) })
            val removal = launch { repository.deleteUser(alice.id) }
            advanceTimeBy(100)
            serverRowGone = true
            removal.join()

            assertEquals("endSession token-a", writes.last())
            assertEquals(listOf("endSession" to inRoom.address), connector.calls.toList())
        }

    @Test
    fun `a user cannot be chosen while the removal waits for the server`() = runTest {
        play(onStop = { delay(500) })
        val removal = launch { repository.deleteUser(alice.id) }
        advanceTimeBy(100)

        assertFalse(repository.setCurrentUser(alice.id))

        assertNull(session.active.value.userId)
        assertNull(server.currentUserId)
        removal.join()
    }

    @Test
    fun `removing another user does not wait for the video of the one in use`() = runTest {
        val bob =
            User(
                UUID.randomUUID().toString().toUserId(),
                "bob",
                serverId = "a".toServerId(),
                accessToken = "token-b",
            )
        users[bob.id] = bob
        play(onStop = {})

        repository.deleteUser(bob.id)

        assertEquals(listOf("deleteUser", "endSession token-b"), writes.toList())
        assertEquals(0L, testScheduler.currentTime)
    }

    @Test
    fun `a server whose downloads cannot be deleted stays, and a second try removes it`() =
        runBlocking {
            connector.onEndSession = { true }
            onDeleteDownloads = { throw IllegalStateException("database") }

            repository.deleteServer("a".toServerId())

            assertEquals(emptyList(), writes.toList())
            assertEquals(ServerRemovals(failed = server), repository.removals.value)
            assertEquals(listOf(server), repository.getServers().map { it.server })

            onDeleteDownloads = {}
            repository.deleteServer("a".toServerId())

            assertEquals(ServerRemovals(), repository.removals.value)
            assertEquals("deleteServer a", writes.last())
        }

    @Test
    fun `after a failed removal the app is on no server, and the server can be used again`() =
        runBlocking {
            onDeleteDownloads = { throw IllegalStateException("database") }
            repository.deleteServer("a".toServerId())

            assertEquals(ActiveServer.NONE, session.active.value)
            assertNull(preferences.currentServerId())
            assertEquals(listOf(server), repository.getServers().map { it.server })

            assertTrue(repository.setCurrentServer("a".toServerId()))
            assertEquals("a".toServerId(), session.active.value.serverId)
            assertEquals("token-a", session.active.value.accessToken)
        }

    @Test
    fun `a server being removed is no longer in use and cannot be chosen`() = runBlocking {
        connector.onEndSession = { true }
        val deleting = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        onDeleteDownloads = {
            deleting.complete(Unit)
            release.await()
        }
        val removal = launch { repository.deleteServer("a".toServerId()) }
        withTimeout(5_000) { deleting.await() }

        try {
            assertEquals(ActiveServer.NONE, session.active.value)
            assertNull(preferences.currentServerId())
            assertEquals(emptyList(), repository.getServers())
            assertFalse(repository.setCurrentServer("a".toServerId()))
            assertEquals(ActiveServer.NONE, session.active.value)
        } finally {
            // The removal cannot be cancelled: a failure above would wait for it for ever.
            release.complete(Unit)
        }
        removal.join()
        assertEquals(ActiveServer.NONE, session.active.value)
        assertNull(preferences.currentServerId())
    }

    @Test
    fun `removing another server leaves the one in use`() = runBlocking {
        val before = session.active.value

        repository.deleteServer("b".toServerId())

        assertEquals(before, session.active.value)
        assertEquals("a", preferences.currentServerId()?.asString())
    }

    @Test
    fun `leaving the screen does not cut the removal of a server off`() = runBlocking {
        val deleting = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        connector.onEndSession = { true }
        onDeleteDownloads = {
            deleting.complete(Unit)
            release.await()
        }
        val removal = launch { repository.deleteServer("a".toServerId()) }
        withTimeout(5_000) { deleting.await() }

        removal.cancel()
        release.complete(Unit)
        removal.join()

        assertEquals("deleteServer a", writes.last())
    }

    @Test
    fun `switching user keeps the address and takes the user's token`() = runBlocking {
        val bob =
            User(
                UUID.randomUUID().toString().toUserId(),
                "bob",
                serverId = "a".toServerId(),
                accessToken = "token-b",
            )
        users[bob.id] = bob

        repository.setCurrentUser(bob.id)

        assertEquals(bob.id, server.currentUserId)
        assertEquals(
            listOf(RecordingServerSession.Use(other.address, "token-b", bob.id)),
            session.uses.toList(),
        )
    }

    @Test
    fun `switching address keeps the user and the token`() = runBlocking {
        session.use(inRoom.address, "token-a", alice.id)
        session.uses.clear()

        repository.setCurrentAddress(other.id)

        assertEquals(other.id, server.currentServerAddressId)
        assertEquals(
            listOf(RecordingServerSession.Use(other.address, "token-a", alice.id)),
            session.uses.toList(),
        )
    }

    @Test
    fun `switching address keeps a sign-out that lands between the read and the write`() =
        runBlocking {
            // #988: the sign-out clears the current user while the selection holds the row it
            // read; writing that row back pointed the server at the signed-out user again.
            afterServerRead = { server = server.copy(currentUserId = null) }

            repository.setCurrentAddress(other.id)

            assertEquals(other.id, server.currentServerAddressId)
            assertEquals(null, server.currentUserId)
        }

    @Test
    fun `switching user keeps an address chosen between the read and the write`() = runBlocking {
        val bob =
            User(
                UUID.randomUUID().toString().toUserId(),
                "bob",
                serverId = "a".toServerId(),
                accessToken = "token-b",
            )
        users[bob.id] = bob
        // #988: another address becomes current while the user switch holds the row it read.
        afterServerRead = { server = server.copy(currentServerAddressId = other.id) }

        repository.setCurrentUser(bob.id)

        assertEquals(bob.id, server.currentUserId)
        assertEquals(other.id, server.currentServerAddressId)
    }

    @Test
    fun `switching server signs in as its current user at its current address`() = runBlocking {
        repository.setCurrentServer("a".toServerId())

        assertEquals(
            listOf(RecordingServerSession.Use(inRoom.address, "token-a", alice.id)),
            session.uses.toList(),
        )
    }

    @Test
    fun `switching server puts its type on the client's`() = runBlocking {
        // CE (#770): any stored type, also one this build has no adapter for.
        server = server.copy(type = "emby")
        session.active.switchTo(session.active.value.copy(type = "jellyfin"))

        repository.setCurrentServer("a".toServerId())

        assertEquals("emby", session.active.value.type)
    }

    @Test
    fun `the login screens get nothing for a type without an adapter`() = runBlocking {
        server = server.copy(type = "emby")
        session.active.switchTo(session.active.value.copy(type = "emby"))

        assertEquals(ServerCapabilities.NONE, repository.capabilities)
        assertEquals(
            "emby",
            assertFailsWith<UnsupportedServerTypeException> { repository.loadDisclaimer() }
                .storedType,
        )
        // Removing its login still works, without signing it out on the server.
        repository.deleteUser(alice.id)
        assertEquals(listOf("clearServerCurrentUser a", "deleteUser"), writes.toList())
    }

    @Test
    fun `adding an address checks it unwatched and leaves the client alone`() = runBlocking {
        connector.onFindAddress = { address, serverId ->
            "http://a.lan:8096".takeIf { address == "a.lan" && serverId.asString() == "a" }
        }

        val added = repository.addAddress("a".toServerId(), "a.lan")

        assertEquals("http://a.lan:8096", added.address)
        assertEquals(listOf("insertServerAddress http://a.lan:8096"), writes.toList())
        assertEquals(
            AddressRejected.Reason.ALREADY_SAVED,
            assertFailsWith<AddressRejected> { repository.addAddress("a".toServerId(), "a.lan") }
                .reason,
        )
        assertEquals(
            AddressRejected.Reason.NOT_FOUND,
            assertFailsWith<AddressRejected> { repository.addAddress("a".toServerId(), "b.lan") }
                .reason,
        )
        assertEquals(listOf("a.lan", "a.lan", "b.lan"), connector.findAddressCalls.toList())
        assertTrue(session.uses.isEmpty())
    }
}
