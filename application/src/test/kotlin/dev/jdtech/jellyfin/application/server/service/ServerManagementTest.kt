package dev.jdtech.jellyfin.application.server.service

import dev.jdtech.jellyfin.domain.common.model.toServerId
import dev.jdtech.jellyfin.domain.server.model.UserPermissions
import dev.jdtech.jellyfin.domain.server.port.ActiveServer
import dev.jdtech.jellyfin.domain.server.port.ActiveServerHolder
import dev.jdtech.jellyfin.testing.FakeContractLibrary
import dev.jdtech.jellyfin.testing.FakeMediaServer
import dev.jdtech.jellyfin.testing.FakeServerManagementSettings
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

class ServerManagementTest {
    private val home =
        ActiveServer(serverId = "home".toServerId(), userId = FakeContractLibrary.userId)
    private val elsewhere = home.copy(serverId = "elsewhere".toServerId())
    private val active = ActiveServerHolder(home)
    private val server = FakeMediaServer()
    private val permissions = AccountPermissions(server, active)
    private val settings = FakeServerManagementSettings()
    private val management = ServerManagement(permissions, active, settings)

    @Test
    fun `an administrator has it, once the server said so`() = runTest {
        assertFalse(management.offered)
        permissions.refresh()
        assertTrue(management.offered)
    }

    @Test
    fun `someone else does not`() = runTest {
        server.userPermissions = UserPermissions.NONE
        permissions.refresh()
        assertFalse(management.offered)
    }

    @Test
    fun `hidden on one server it is still there on the other`() = runTest {
        settings.hidden.value = setOfNotNull(home.account)
        permissions.refresh()
        assertFalse(management.offered)
        // The server still allows it: hiding is the app's.
        assertTrue(permissions.value.administrator)

        active.switchTo(elsewhere)
        permissions.refresh()
        assertTrue(management.offered)
    }

    @Test
    fun `the flow follows the switch in the settings and the account`() = runTest {
        val seen = mutableListOf<Boolean>()
        backgroundScope.launch { management.flow.toList(seen) }
        runCurrent()
        permissions.refresh()
        runCurrent()
        settings.hidden.value = setOfNotNull(home.account)
        runCurrent()
        assertEquals(listOf(false, true, false), seen)

        active.switchTo(elsewhere)
        permissions.refresh()
        runCurrent()
        assertEquals(listOf(false, true, false, true), seen)
    }
}
