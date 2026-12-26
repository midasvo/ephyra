package dev.jdtech.jellyfin.application.server.service

import dev.jdtech.jellyfin.domain.common.model.toServerId
import dev.jdtech.jellyfin.domain.common.model.toUserId
import dev.jdtech.jellyfin.domain.server.model.ServerException
import dev.jdtech.jellyfin.domain.server.model.UserPermissions
import dev.jdtech.jellyfin.domain.server.port.ActiveServer
import dev.jdtech.jellyfin.domain.server.port.ActiveServerHolder
import dev.jdtech.jellyfin.domain.server.port.GrantedPermissions
import dev.jdtech.jellyfin.domain.server.port.MediaServer
import dev.jdtech.jellyfin.domain.server.port.UserPermissionsPort
import dev.jdtech.jellyfin.testing.FakeContractLibrary
import dev.jdtech.jellyfin.testing.FakeMediaServer
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class AccountPermissionsTest {
    private val server = FakeMediaServer()
    private val home =
        ActiveServer(serverId = "home".toServerId(), userId = FakeContractLibrary.userId)
    private val active = ActiveServerHolder(home)
    private val permissions = AccountPermissions(server, active)

    @Test
    fun `nothing is allowed until the server has said so`() = runTest {
        assertEquals(UserPermissions.NONE, permissions.value)

        assertTrue(permissions.refresh().administrator)

        assertTrue(permissions.value.administrator)
        assertTrue(permissions.flow.first().administrator)
    }

    @Test
    fun `another account on the same server has none of them`() = runTest {
        permissions.refresh()

        active.onSameServer { it.copy(userId = "someone-else".toUserId()) }

        assertEquals(UserPermissions.NONE, permissions.value)
        assertEquals(UserPermissions.NONE, permissions.flow.first())
    }

    @Test
    fun `the same user id on another server has none of them`() = runTest {
        permissions.refresh()

        active.switchTo(home.copy(serverId = "elsewhere".toServerId()))

        assertEquals(UserPermissions.NONE, permissions.value)
    }

    @Test
    fun `an answer for another user is dropped`() = runTest {
        active.onSameServer { it.copy(userId = "someone-else".toUserId()) }

        // The server answers for the user its token is of, not for the one switched to.
        assertEquals(UserPermissions.NONE, permissions.refresh())
    }

    @Test
    fun `an answer that comes after a switch is not what was known of that account`() = runTest {
        val elsewhere = home.copy(serverId = "elsewhere".toServerId())
        var switchMeanwhile = false
        val switching =
            object : MediaServer by server {
                override fun at(active: ActiveServer): MediaServer = this

                override val permissions =
                    object : UserPermissionsPort {
                        override suspend fun permissions(): GrantedPermissions {
                            if (switchMeanwhile) active.switchTo(home)
                            return server.permissions.permissions()
                        }
                    }
            }
        val permissions = AccountPermissions(switching, active)
        assertTrue(permissions.refresh().administrator)
        active.switchTo(elsewhere)
        switchMeanwhile = true

        // Asked for the other server, and back on this one when the answer comes.
        assertEquals(UserPermissions.NONE, permissions.refresh())

        assertTrue(permissions.value.administrator)
    }

    @Test
    fun `the question goes to the server it is asked of`() = runTest {
        val asked = mutableListOf<ActiveServer>()
        val pinned =
            object : MediaServer by server {
                override fun at(active: ActiveServer): MediaServer = server.also { asked += active }
            }

        AccountPermissions(pinned, active).refresh(home)

        assertEquals(listOf(home), asked)
    }

    @Test
    fun `a server that does not answer takes nothing away`() = runTest {
        permissions.refresh()
        server.failWith(ServerException.Timeout())

        assertFailsWith<ServerException.Timeout> { permissions.refresh() }

        assertTrue(permissions.value.administrator)
    }

    @Test
    fun `a permission taken away is gone after the next question`() = runTest {
        permissions.refresh()
        server.userPermissions = UserPermissions.NONE

        assertEquals(UserPermissions.NONE, permissions.refresh())
    }

    @Test
    fun `without an account nothing is asked`() = runTest {
        active.switchTo(ActiveServer.NONE)

        assertEquals(UserPermissions.NONE, permissions.refresh())
        assertEquals(emptyList(), server.calls)
    }
}
