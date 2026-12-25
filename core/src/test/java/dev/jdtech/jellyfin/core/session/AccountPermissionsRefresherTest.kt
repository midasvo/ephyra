package dev.jdtech.jellyfin.core.session

import dev.jdtech.jellyfin.application.server.port.ServerAvailability
import dev.jdtech.jellyfin.application.server.service.AccountPermissions
import dev.jdtech.jellyfin.domain.common.model.toServerId
import dev.jdtech.jellyfin.domain.server.model.ServerException
import dev.jdtech.jellyfin.domain.server.port.ActiveServer
import dev.jdtech.jellyfin.domain.server.port.ActiveServerHolder
import dev.jdtech.jellyfin.testing.FakeContractLibrary
import dev.jdtech.jellyfin.testing.FakeMediaServer
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/** #1379: when the app asks what the user may do. */
class AccountPermissionsRefresherTest {
    private val server = FakeMediaServer()
    private val home =
        ActiveServer(serverId = "home".toServerId(), userId = FakeContractLibrary.userId)
    private val active = ActiveServerHolder(home)
    private val permissions = AccountPermissions(server, active)
    private val confirmed = MutableSharedFlow<Unit>()
    private val refresher =
        AccountPermissionsRefresher(
            permissions,
            active,
            object : ServerAvailability {
                override val serverConfirmed = confirmed
            },
        )

    private val asked: Int
        get() = server.calls.count { it == "permissions" }

    @Test
    fun `it asks on every start and for another account, not for another address`() = runTest {
        val first = backgroundScope.launch { refresher.keepUpToDate() }
        runCurrent()
        assertEquals(1, asked)
        assertTrue(permissions.value.administrator)

        active.onSameServer { it.copy(baseUrl = "http://other.address") }
        runCurrent()
        assertEquals(1, asked)

        active.switchTo(home.copy(serverId = "second".toServerId()))
        runCurrent()
        assertEquals(2, asked)

        // The app goes to the background and comes back.
        first.cancel()
        backgroundScope.launch { refresher.keepUpToDate() }
        runCurrent()
        assertEquals(3, asked)
    }

    @Test
    fun `it asks again when a server that did not answer is back, and only then`() = runTest {
        server.failWith(ServerException.Timeout())
        backgroundScope.launch { refresher.keepUpToDate() }
        runCurrent()
        assertFalse(permissions.value.administrator)

        server.failWith(null)
        confirmed.emit(Unit)
        runCurrent()
        assertTrue(permissions.value.administrator)

        confirmed.emit(Unit)
        runCurrent()
        assertEquals(2, asked)
    }
}
