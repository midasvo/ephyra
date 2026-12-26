package dev.jdtech.jellyfin.admin.presentation

import dev.jdtech.jellyfin.admin.R
import dev.jdtech.jellyfin.core.R as CoreR
import dev.jdtech.jellyfin.domain.server.model.ServerException
import dev.jdtech.jellyfin.domain.server.model.UserPermissions
import dev.jdtech.jellyfin.testing.FakeContractLibrary
import dev.jdtech.jellyfin.testing.FakeMediaServer
import dev.jdtech.jellyfin.testing.FakeServerManagementSettings
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runCurrent
import org.junit.jupiter.api.Test

class ItemMetadataViewModelTest {
    private val server = FakeMediaServer()
    private val movie = FakeContractLibrary.movieWithResume.id

    private suspend fun viewModel(
        settings: FakeServerManagementSettings = FakeServerManagementSettings(),
    ): ItemMetadataViewModel {
        val permissions = permissionsOf(server)
        val management = managementOf(permissions, settings = settings)
        return ItemMetadataViewModel(server, permissions, management)
    }

    private suspend fun ItemMetadataViewModel.message(): Int =
        assertIs<ItemMetadataEvent.ShowMessage>(events.first()).text.resource

    @Test
    fun `an administrator can refresh an item`() = runViewModelTest {
        val viewModel = viewModel()
        runCurrent()
        assertTrue(viewModel.state.value.canRefresh)

        viewModel.onAction(ItemMetadataAction.OnRefresh(movie))

        assertEquals(R.string.ce_admin_refresh_started, viewModel.message())
        assertEquals(listOf(movie), server.administration.refreshed.toList())
    }

    @Test
    fun `someone else cannot`() = runViewModelTest {
        server.userPermissions = UserPermissions.NONE
        val viewModel = viewModel()
        runCurrent()

        assertFalse(viewModel.state.value.canRefresh)
    }

    @Test
    fun `nor can an administrator who hid it`() = runViewModelTest {
        val settings = FakeServerManagementSettings()
        val viewModel = viewModel(settings)
        runCurrent()
        assertTrue(viewModel.state.value.canRefresh)

        settings.hidden.value = setOfNotNull(signedIn().value.account)
        runCurrent()

        assertFalse(viewModel.state.value.canRefresh)
    }

    @Test
    fun `who is no administrator any more is told so, and loses the button`() = runViewModelTest {
        val viewModel = viewModel()
        server.userPermissions = UserPermissions.NONE

        viewModel.onAction(ItemMetadataAction.OnRefresh(movie))

        assertEquals(R.string.ce_admin_not_allowed, viewModel.message())
        runCurrent()
        assertFalse(viewModel.state.value.canRefresh)
    }

    @Test
    fun `a refresh that got no answer says why`() = runViewModelTest {
        val viewModel = viewModel()
        server.failWith(ServerException.Timeout())

        viewModel.onAction(ItemMetadataAction.OnRefresh(movie))

        assertEquals(CoreR.string.download_error_server_unreachable, viewModel.message())
        assertTrue(viewModel.state.value.canRefresh)
    }
}
