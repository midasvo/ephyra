package dev.jdtech.jellyfin.application.playback.service

import dev.jdtech.jellyfin.application.log.port.AppLog
import dev.jdtech.jellyfin.domain.common.model.ItemId
import dev.jdtech.jellyfin.domain.common.model.asString
import dev.jdtech.jellyfin.domain.common.model.toMediaSourceId
import dev.jdtech.jellyfin.domain.common.model.toServerId
import dev.jdtech.jellyfin.domain.common.model.toUserId
import dev.jdtech.jellyfin.domain.playback.port.PlaybackPort
import dev.jdtech.jellyfin.domain.playback.port.PlaybackReport
import dev.jdtech.jellyfin.domain.server.model.AccountKey
import dev.jdtech.jellyfin.domain.server.model.ServerException
import dev.jdtech.jellyfin.domain.server.port.ActiveServer
import dev.jdtech.jellyfin.domain.server.port.ActiveServerHolder
import dev.jdtech.jellyfin.domain.server.port.MediaServer
import dev.jdtech.jellyfin.domain.server.port.ServerSession
import dev.jdtech.jellyfin.domain.userdata.model.PlayState
import dev.jdtech.jellyfin.testing.FakeContractLibrary
import dev.jdtech.jellyfin.testing.FakeMediaServer
import dev.jdtech.jellyfin.testing.FakeRepositoryStores
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/**
 * CE (#1437): a playback reports to the server and the user it was started with, whatever is in use
 * by then. The reporter and the repository together, over a server that writes down which address
 * and user each report was sent with.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ReportsAfterSwitchTest {
    private val user = FakeContractLibrary.userId
    private val otherUser = "00000000-0000-0000-0000-0000000000ff".toUserId()
    private val movie = FakeContractLibrary.movieWithResume

    private val onA = ActiveServer("Jellyfin", "a".toServerId(), "http://a", "token-a", user)
    private val onB = ActiveServer("Jellyfin", "b".toServerId(), "http://b", "token-b", otherUser)
    private val accountA = AccountKey("a".toServerId(), user)

    private val active = ActiveServerHolder(onA)
    private val fake = FakeMediaServer()
    private val stores = FakeRepositoryStores()
    private var syncRequests = 0

    /** `<address> <token> <user>: <report> <position in ms>`, for each report that was sent. */
    private val sent = mutableListOf<String>()

    /** The play session each stop named. */
    private val stoppedSessions = mutableListOf<String?>()

    /** Runs when a report is on its way out, before the server is asked. */
    private var beforeSending: () -> Unit = {}

    /** As `CurrentMediaServer`: the server in use, or the one it is held to by [at]. */
    private inner class Server(private val pin: ActiveServer? = null) : MediaServer by fake {
        override fun at(active: ActiveServer): MediaServer = Server(active)

        override val session: ServerSession =
            object : ServerSession by fake.session {
                override val userId
                    get() = active.value.userId

                override val account
                    get() = active.value.account
            }

        override val playback: PlaybackPort =
            object : PlaybackPort by fake.playback {
                private fun record(name: String, report: PlaybackReport) {
                    beforeSending()
                    val server = pin ?: active.value
                    val ms = report.positionTicks?.div(10_000)
                    sent +=
                        "${server.baseUrl} ${server.accessToken} " +
                            "${server.userId?.asString()}: $name $ms"
                }

                override suspend fun reportStart(report: PlaybackReport) {
                    record("start", report)
                    fake.playback.reportStart(report)
                }

                override suspend fun reportProgress(report: PlaybackReport) {
                    record("progress", report)
                    fake.playback.reportProgress(report)
                }

                override suspend fun reportStopped(report: PlaybackReport) {
                    record("stop", report)
                    stoppedSessions += report.playSessionId
                    fake.playback.reportStopped(report)
                }
            }
    }

    private class Player(private val itemId: ItemId) : PlaybackReporter.ReportedPlayer {
        var positionMs = 60_000L

        override fun currentMediaId() = itemId.asString()

        override fun isTranscoded(itemId: ItemId) = true

        override fun isPlaying() = true

        override fun currentPositionMs() = positionMs
    }

    private inner class Playback(val scope: TestScope, dispatcher: StandardDispatcher) {
        val repository =
            stores.repository(
                Server(),
                currentServer = { active.value.serverId },
                syncRequester = { syncRequests++ },
                io = dispatcher.value,
                clock = { 1L },
            )
        val player = Player(movie.id)
        val reporter = reporter(dispatcher)

        fun reporter(dispatcher: StandardDispatcher) =
            PlaybackReporter(
                repository,
                PlaybackEvents(),
                CoroutineScope(SupervisorJob() + dispatcher.value),
                dispatcher.value,
                AppLog.NONE,
                active,
                LastReports(),
            )

        fun stream(session: String) =
            ReportedStream(movie.id, "source".toMediaSourceId(), session, true, 0L)

        /** The movie plays at one minute, and its start was reported. */
        suspend fun start(on: PlaybackReporter = reporter, session: String = "session-a") {
            val stream = stream(session)
            on.onStreamQueued(stream)
            val transition = on.onItemTransition(movie.id)
            on.onTransitionHandled(stream, ready = true, player, transition)
            on.updatePosition(player.positionMs, durationMs = 600_000L)
            scope.advanceUntilIdle()
            sent.clear()
        }

        suspend fun progress() {
            reporter.reportProgress(reporter.newProgressReport(), false, player)
            scope.advanceUntilIdle()
        }

        fun stop() {
            reporter.takePlaying()?.let { reporter.reportStopped(it) }
            scope.advanceUntilIdle()
        }
    }

    private class StandardDispatcher(scope: TestScope) {
        val value = StandardTestDispatcher(scope.testScheduler)
    }

    private fun test(body: suspend TestScope.(Playback) -> Unit) = runTest {
        body(Playback(this, StandardDispatcher(this)))
    }

    private fun fromA(report: String) = "http://a token-a ${user.asString()}: $report"

    /** Both users have the movie downloaded. */
    private fun download() {
        stores.userData.put(user, movie.id)
        stores.userData.put(otherUser, movie.id)
    }

    @Test
    fun `after a switch of server the progress and the stop go to the first server`() = test { p ->
        download()
        p.start()

        active.switchTo(onB)
        p.progress()
        p.stop()

        assertEquals(listOf(fromA("progress 60000"), fromA("stop 60000")), sent)
        assertEquals(
            PlayState(false, false, 0L, null),
            stores.userData.row(otherUser, movie.id)?.state,
        )
        assertEquals(600_000_000L, stores.userData.row(user, movie.id)?.state?.positionTicks)
        assertEquals(setOf(accountA), stores.userData.writtenFor.toSet())
        assertFalse(stores.userData.row(user, movie.id)!!.toBeSynced)
    }

    @Test
    fun `after a switch of user the progress and the stop are the first user's`() = test { p ->
        download()
        p.start()

        active.onSameServer { it.copy(accessToken = "token-2", userId = otherUser) }
        p.progress()
        p.stop()

        assertEquals(listOf(fromA("progress 60000"), fromA("stop 60000")), sent)
        assertEquals(
            PlayState(false, false, 0L, null),
            stores.userData.row(otherUser, movie.id)?.state,
        )
        assertEquals(setOf(accountA), stores.userData.writtenFor.toSet())
    }

    @Test
    fun `after a sign-out the stop still goes out for the user who watched`() = test { p ->
        download()
        p.start()

        active.onSameServer { it.copy(accessToken = null, userId = null) }
        p.stop()

        assertEquals(listOf(fromA("stop 60000")), sent)
        assertEquals(setOf(accountA), stores.userData.writtenFor.toSet())
    }

    @Test
    fun `another address or token of the same account is followed`() = test { p ->
        p.start()

        active.onSameServer { it.copy(baseUrl = "http://a-lan", accessToken = "token-a2") }
        p.progress()
        // The address from before the switch, not the one playback began at.
        active.switchTo(onB)
        p.stop()

        val sameAccount = "http://a-lan token-a2 ${user.asString()}:"
        assertEquals(listOf("$sameAccount progress 60000", "$sameAccount stop 60000"), sent)
    }

    @Test
    fun `a stop the first server does not answer waits for that server`() = test { p ->
        download()
        p.start()
        fake.failWith(ServerException.Unreachable())

        active.switchTo(onB)
        p.stop()

        assertTrue(stores.userData.row(user, movie.id)!!.toBeSynced)
        assertFalse(stores.userData.row(otherUser, movie.id)!!.toBeSynced)
        assertEquals(setOf(accountA), stores.userData.writtenFor.toSet())
        assertEquals(1, syncRequests)
    }

    @Test
    fun `a switch while a report goes out does not move it`() = test { p ->
        p.start()
        beforeSending = { active.switchTo(onB) }

        p.progress()
        p.stop()

        assertEquals(listOf(fromA("progress 60000"), fromA("stop 60000")), sent)
    }

    /** A copy of a server has the same item ids, and the late stop must end A's transcode. */
    @Test
    fun `the stop names its own play session when the same item plays on a copy`() = test { p ->
        p.start()
        active.switchTo(onB.copy(userId = user))
        p.start(on = p.reporter(StandardDispatcher(this)), session = "session-b")

        p.stop()

        assertEquals(listOf(fromA("stop 60000")), sent)
        assertEquals(listOf<String?>("session-a"), stoppedSessions)
    }

    private fun TestScope.isLeftAfter(p: Playback, change: () -> Unit): Boolean {
        backgroundScope.launch { p.reporter.stopWhenAccountLeft { p.player.positionMs = 90_000L } }
        advanceUntilIdle()
        testScheduler.runCurrent()
        change()
        testScheduler.runCurrent()
        return p.reporter.accountLeft.value
    }

    @Test
    fun `another server, another user and a sign-out leave the account`() {
        val changes =
            listOf<() -> Unit>(
                { active.switchTo(onB) },
                { active.switchTo(onB.copy(userId = user)) },
                { active.onSameServer { it.copy(userId = otherUser) } },
                { active.onSameServer { it.copy(accessToken = null, userId = null) } },
            )
        for (change in changes) {
            active.switchTo(onA)
            test { p ->
                assertTrue(isLeftAfter(p, change))
                active.switchTo(onA)
                testScheduler.runCurrent()
                assertTrue(p.reporter.accountLeft.value, "the playback was stopped already")
            }
        }
    }

    /**
     * The flow of the server in use shows only the last value, which is the first account again.
     */
    @Test
    fun `an account that is left and back before anyone looked was left`() {
        val awayAndBack =
            listOf<() -> Unit>(
                {
                    active.switchTo(onB)
                    active.switchTo(onA)
                },
                {
                    active.onSameServer { it.copy(accessToken = "token-2", userId = otherUser) }
                    active.onSameServer { it.copy(accessToken = "token-a", userId = user) }
                },
            )
        for (change in awayAndBack) {
            sent.clear()
            test { p ->
                p.start()
                assertTrue(isLeftAfter(p, change))
                advanceUntilIdle()
                assertEquals(listOf(fromA("stop 60000")), sent)
            }
        }
    }

    @Test
    fun `the first sign-in after the start leaves nothing`() {
        active.switchTo(ActiveServer.NONE)
        test { p -> assertFalse(isLeftAfter(p) { active.switchTo(onA) }) }
    }

    @Test
    fun `leaving the account stops the player and sends one stop to it`() = test { p ->
        p.start()

        assertTrue(isLeftAfter(p) { active.switchTo(onB) })
        advanceUntilIdle()
        // A report that was still to come: the item is no longer reported.
        p.progress()
        p.stop()

        assertEquals(90_000L, p.player.positionMs)
        assertEquals(listOf(fromA("stop 60000")), sent)
    }

    @Test
    fun `another address or token, or the same user again, does not`() = test { p ->
        assertFalse(
            isLeftAfter(p) {
                active.onSameServer { it.copy(baseUrl = "http://a-lan") }
                active.onSameServer { it.copy(accessToken = "token-a2") }
                active.switchTo(onA)
            },
        )
    }
}
