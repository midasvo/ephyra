package dev.jdtech.jellyfin.admin.presentation

import dev.jdtech.jellyfin.application.server.service.AccountPermissions
import dev.jdtech.jellyfin.domain.common.model.toServerId
import dev.jdtech.jellyfin.domain.server.port.ActiveServer
import dev.jdtech.jellyfin.domain.server.port.ActiveServerHolder
import dev.jdtech.jellyfin.models.UiText
import dev.jdtech.jellyfin.testing.FakeContractLibrary
import dev.jdtech.jellyfin.testing.FakeMediaServer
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

internal suspend fun permissionsOf(server: FakeMediaServer): AccountPermissions =
    AccountPermissions(server, signedIn()).also { it.refresh() }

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
