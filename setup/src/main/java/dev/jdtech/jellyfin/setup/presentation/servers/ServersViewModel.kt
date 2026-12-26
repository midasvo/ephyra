package dev.jdtech.jellyfin.setup.presentation.servers

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.jdtech.jellyfin.application.server.port.CurrentServerSelection
import dev.jdtech.jellyfin.domain.common.model.ServerAddressId
import dev.jdtech.jellyfin.domain.common.model.ServerId
import dev.jdtech.jellyfin.setup.domain.SetupRepository
import javax.inject.Inject
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@HiltViewModel
class ServersViewModel
@Inject
constructor(
    private val repository: SetupRepository,
    private val currentServer: CurrentServerSelection,
) : ViewModel() {
    private val _state = MutableStateFlow(ServersState())
    val state = _state.asStateFlow()

    private val eventsChannel = Channel<ServersEvent>()
    val events = eventsChannel.receiveAsFlow()

    init {
        // CE (#1359): also a removal that was started on a screen that is gone.
        viewModelScope.launch {
            repository.removals.collect { removals ->
                _state.update { it.copy(failedRemoval = removals.failed) }
                loadServers()
            }
        }
    }

    fun loadServers() {
        viewModelScope.launch {
            val servers = repository.getServers()
            _state.update { it.copy(servers = servers) }
        }
    }

    private fun setCurrentServer(serverId: ServerId) {
        viewModelScope.launch {
            if (!repository.setCurrentServer(serverId)) return@launch

            currentServer.select(serverId)

            eventsChannel.send(ServersEvent.ServerChanged)
        }
    }

    private fun setCurrentAddress(addressId: ServerAddressId) {
        viewModelScope.launch {
            repository.setCurrentAddress(addressId)

            eventsChannel.send(ServersEvent.AddressChanged)
        }
    }

    private fun askDeleteServer(serverId: ServerId) {
        val server = _state.value.servers.firstOrNull { it.server.id == serverId } ?: return
        viewModelScope.launch {
            val downloads = repository.downloadsOfServer(serverId)
            _state.update { it.copy(removal = ServerRemoval(server.server, downloads)) }
        }
    }

    private fun deleteServer(serverId: ServerId) {
        _state.update { it.copy(removal = null) }
        viewModelScope.launch {
            repository.deleteServer(serverId)
            loadServers()
        }
    }

    fun onAction(action: ServersAction) {
        when (action) {
            is ServersAction.OnServerClick -> {
                setCurrentServer(action.serverId)
            }
            is ServersAction.OnAddressClick -> {
                setCurrentAddress(action.addressId)
            }
            is ServersAction.AskDeleteServer -> {
                askDeleteServer(action.serverId)
            }
            is ServersAction.DismissDeleteServer -> {
                _state.update { it.copy(removal = null) }
            }
            is ServersAction.DismissFailedRemoval -> {
                repository.dismissFailedRemoval()
            }
            is ServersAction.DeleteServer -> {
                deleteServer(action.serverId)
            }
            else -> Unit
        }
    }
}
