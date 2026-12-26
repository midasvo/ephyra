package dev.jdtech.jellyfin.setup.presentation.servers

import dev.jdtech.jellyfin.domain.common.model.ServerAddressId
import dev.jdtech.jellyfin.domain.common.model.ServerId

sealed interface ServersAction {
    data class OnServerClick(val serverId: ServerId) : ServersAction

    data class OnAddressClick(val addressId: ServerAddressId) : ServersAction

    data class NavigateToAddresses(val serverId: ServerId) : ServersAction

    /** CE (#1359): opens the dialog that asks whether to remove the server. */
    data class AskDeleteServer(val serverId: ServerId) : ServersAction

    data object DismissDeleteServer : ServersAction

    data object DismissFailedRemoval : ServersAction

    data class DeleteServer(val serverId: ServerId) : ServersAction

    data object OnAddClick : ServersAction

    data object OnBackClick : ServersAction
}
