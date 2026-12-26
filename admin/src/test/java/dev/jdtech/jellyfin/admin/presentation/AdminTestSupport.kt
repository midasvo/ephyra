package dev.jdtech.jellyfin.admin.presentation

import dev.jdtech.jellyfin.application.server.service.AccountPermissions
import dev.jdtech.jellyfin.application.server.service.ServerManagement
import dev.jdtech.jellyfin.domain.common.model.ServerId
import dev.jdtech.jellyfin.domain.common.model.toServerId
import dev.jdtech.jellyfin.domain.server.model.SystemStatus
import dev.jdtech.jellyfin.domain.server.port.ActiveServer
import dev.jdtech.jellyfin.domain.server.port.ActiveServerHolder
import dev.jdtech.jellyfin.domain.server.port.GrantedPermissions
import dev.jdtech.jellyfin.domain.server.port.MediaServer
import dev.jdtech.jellyfin.domain.server.port.ServerAdministration
import dev.jdtech.jellyfin.domain.server.port.SystemStatusPort
import dev.jdtech.jellyfin.domain.server.port.UserPermissionsPort
import dev.jdtech.jellyfin.models.UiText
import dev.jdtech.jellyfin.testing.FakeContractLibrary
import dev.jdtech.jellyfin.testing.FakeMediaServer
import dev.jdtech.jellyfin.testing.FakeServerManagementSettings
import kotlin.test.assertIs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

/** The account in use, as [FakeMediaServer] has it signed in. */
internal fun signedIn() =
    ActiveServerHolder(
        ActiveServer(serverId = "server".toServerId(), userId = FakeContractLibrary.userId),
    )

internal suspend fun permissionsOf(
    server: MediaServer,
    active: ActiveServerHolder = signedIn(),
): AccountPermissions = AccountPermissions(server, active).also { it.refresh() }

/** For who has not hidden it, unless [settings] say so. */
internal fun managementOf(
    permissions: AccountPermissions,
    active: ActiveServerHolder = signedIn(),
    settings: FakeServerManagementSettings = FakeServerManagementSettings(),
): ServerManagement = ServerManagement(permissions, active, settings)

/** [fake] with [beforeStatus] and [beforePermissions] run before it answers those. */
internal class HookedServer(private val fake: FakeMediaServer) : MediaServer by fake {
    var beforeStatus: suspend () -> Unit = {}
    var beforePermissions: suspend () -> Unit = {}

    override fun at(active: ActiveServer): MediaServer = this

    override val permissions: UserPermissionsPort =
        object : UserPermissionsPort {
            override suspend fun permissions(): GrantedPermissions {
                beforePermissions()
                return fake.permissions.permissions()
            }
        }

    override val administration: ServerAdministration =
        object : ServerAdministration by fake.administration {
            override val status: SystemStatusPort =
                object : SystemStatusPort by fake.administration.status {
                    override suspend fun status(): SystemStatus {
                        beforeStatus()
                        return fake.administration.status.status()
                    }
                }
        }
}

/** The server in use of two, by [active], as the app's own does it. */
internal class SwitchedServer(
    private val servers: Map<ServerId?, FakeMediaServer>,
    private val active: ActiveServerHolder,
) : MediaServer by servers.values.first() {
    override fun at(active: ActiveServer): MediaServer = servers.getValue(active.serverId)

    override val permissions: UserPermissionsPort
        get() = at(active.value).permissions

    override val administration: ServerAdministration
        get() = at(active.value).administration
}

/** A test whose view model scope runs in its virtual time. */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun runViewModelTest(body: suspend TestScope.() -> Unit) {
    val main = StandardTestDispatcher()
    Dispatchers.setMain(main)
    try {
        runTest(main, testBody = body)
    } finally {
        Dispatchers.resetMain()
    }
}

internal val UiText.resource: Int
    get() = assertIs<UiText.StringResource>(this).resId
