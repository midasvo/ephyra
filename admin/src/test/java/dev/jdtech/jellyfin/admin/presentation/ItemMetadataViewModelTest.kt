package dev.jdtech.jellyfin.admin.presentation

import dev.jdtech.jellyfin.admin.R
import dev.jdtech.jellyfin.core.R as CoreR
import dev.jdtech.jellyfin.domain.server.model.ServerException
import dev.jdtech.jellyfin.domain.server.model.UserPermissions
import dev.jdtech.jellyfin.testing.FakeContractLibrary
import dev.jdtech.jellyfin.testing.FakeMediaServer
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

    private suspend fun ItemMetadataViewModel.message(): Int =
        assertIs<ItemMetadataEvent.ShowMessage>(events.first()).text.resource

    @Test
    fun `an administrator can refresh an item`() = runViewModelTest {
        val viewModel = ItemMetadataViewModel(server, permissionsOf(server))
        runCurrent()
        assertTrue(viewModel.state.value.canRefresh)

        viewModel.onAction(ItemMetadataAction.OnRefresh(movie))

        assertEquals(R.string.ce_admin_refresh_started, viewModel.message())
        assertEquals(listOf(movie), server.administration.refreshed.toList())
    }

    @Test
    fun `someone else cannot`() = runViewModelTest {
        server.userPermissions = UserPermissions.NONE
        val viewModel = ItemMetadataViewModel(server, permissionsOf(server))
        runCurrent()

        assertFalse(viewModel.state.value.canRefresh)
    }

    @Test
    fun `who is no administrator any more is told so, and loses the button`() = runViewModelTest {
        val viewModel = ItemMetadataViewModel(server, permissionsOf(server))
        server.userPermissions = UserPermissions.NONE

        viewModel.onAction(ItemMetadataAction.OnRefresh(movie))

        assertEquals(R.string.ce_admin_not_allowed, viewModel.message())
        runCurrent()
        assertFalse(viewModel.state.value.canRefresh)
    }

    @Test
    fun `a refresh that got no answer says why`() = runViewModelTest {
        val viewModel = ItemMetadataViewModel(server, permissionsOf(server))
        server.failWith(ServerException.Timeout())

        viewModel.onAction(ItemMetadataAction.OnRefresh(movie))

        assertEquals(CoreR.string.download_error_server_unreachable, viewModel.message())
        assertTrue(viewModel.state.value.canRefresh)
    }
}
