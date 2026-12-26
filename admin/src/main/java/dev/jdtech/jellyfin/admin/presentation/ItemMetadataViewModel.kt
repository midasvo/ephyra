package dev.jdtech.jellyfin.admin.presentation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.jdtech.jellyfin.admin.R
import dev.jdtech.jellyfin.application.server.service.AccountPermissions
import dev.jdtech.jellyfin.application.server.service.ServerManagement
import dev.jdtech.jellyfin.domain.common.model.ItemId
import dev.jdtech.jellyfin.domain.server.port.MediaServer
import dev.jdtech.jellyfin.models.UiText
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import timber.log.Timber

data class ItemMetadataState(val canRefresh: Boolean = false)

sealed interface ItemMetadataAction {
    data class OnRefresh(val itemId: ItemId) : ItemMetadataAction
}

sealed interface ItemMetadataEvent {
    data class ShowMessage(val text: UiText) : ItemMetadataEvent
}

/** CE (#1379): "Refresh metadata" on the item pages, where [ServerManagement] is offered. */
@HiltViewModel
class ItemMetadataViewModel
@Inject
constructor(
    private val server: MediaServer,
    private val permissions: AccountPermissions,
    management: ServerManagement,
) : ViewModel() {
    val state: StateFlow<ItemMetadataState> =
        management.flow
            .map { ItemMetadataState(canRefresh = it) }
            .stateIn(
                viewModelScope,
                SharingStarted.Eagerly,
                ItemMetadataState(canRefresh = management.offered),
            )

    private val eventsChannel = Channel<ItemMetadataEvent>(Channel.BUFFERED)
    val events = eventsChannel.receiveAsFlow()

    fun onAction(action: ItemMetadataAction) {
        when (action) {
            is ItemMetadataAction.OnRefresh -> refresh(action.itemId)
        }
    }

    private fun refresh(itemId: ItemId) {
        viewModelScope.launch {
            val message =
                try {
                    server.administration.metadata.refresh(itemId)
                    UiText.StringResource(R.string.ce_admin_refresh_started)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Timber.w(e, "Could not refresh the metadata")
                    permissions.failureText(e)
                }
            eventsChannel.send(ItemMetadataEvent.ShowMessage(message))
        }
    }
}
