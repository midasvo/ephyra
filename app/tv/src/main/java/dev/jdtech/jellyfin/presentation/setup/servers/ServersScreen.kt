package dev.jdtech.jellyfin.presentation.setup.servers

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.OutlinedButton
import androidx.tv.material3.Text
import dev.jdtech.jellyfin.ce.ui.components.TvConfirmDialog
import dev.jdtech.jellyfin.core.R as CoreR
import dev.jdtech.jellyfin.core.presentation.dummy.dummyDiscoveredServer
import dev.jdtech.jellyfin.core.presentation.dummy.dummyServer
import dev.jdtech.jellyfin.domain.common.model.ServerAddressId
import dev.jdtech.jellyfin.domain.common.model.toServerId
import dev.jdtech.jellyfin.domain.server.model.Server
import dev.jdtech.jellyfin.domain.server.model.ServerAddress
import dev.jdtech.jellyfin.domain.server.model.ServerWithAddresses
import dev.jdtech.jellyfin.domain.server.model.currentAddress
import dev.jdtech.jellyfin.presentation.setup.components.ServerItem
import dev.jdtech.jellyfin.presentation.theme.FindroidTheme
import dev.jdtech.jellyfin.presentation.theme.spacings
import dev.jdtech.jellyfin.setup.R as SetupR
import dev.jdtech.jellyfin.setup.presentation.servers.ServersAction
import dev.jdtech.jellyfin.setup.presentation.servers.ServersEvent
import dev.jdtech.jellyfin.setup.presentation.servers.ServersState
import dev.jdtech.jellyfin.setup.presentation.servers.ServersViewModel
import dev.jdtech.jellyfin.utils.ObserveAsEvents

@Composable
fun ServersScreen(
    navigateToUsers: () -> Unit,
    onAddClick: () -> Unit,
    viewModel: ServersViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsState()

    LaunchedEffect(true) { viewModel.loadServers() }

    ObserveAsEvents(viewModel.events) { event ->
        when (event) {
            is ServersEvent.ServerChanged -> navigateToUsers()
            else -> Unit
        }
    }

    ServersScreenLayout(
        state = state,
        onAction = { action ->
            when (action) {
                is ServersAction.OnAddClick -> onAddClick()
                else -> Unit
            }
            viewModel.onAction(action)
        },
    )
}

@Composable
internal fun ServersScreenLayout(state: ServersState, onAction: (ServersAction) -> Unit) {
    var removing by remember { mutableStateOf<Server?>(null) }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxWidth().align(Alignment.Center),
        ) {
            Text(
                text = stringResource(id = SetupR.string.servers),
                style = MaterialTheme.typography.displayMedium,
            )
            Spacer(modifier = Modifier.height(MaterialTheme.spacings.large))
            if (state.servers.isEmpty()) {
                Text(
                    text = stringResource(id = SetupR.string.servers_no_servers),
                    style = MaterialTheme.typography.bodyMedium,
                )
            } else {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacings.large),
                    contentPadding = PaddingValues(horizontal = MaterialTheme.spacings.default),
                ) {
                    items(state.servers) { server ->
                        ServerItem(
                            name = server.server.name,
                            address = server.currentAddress?.address.orEmpty(),
                            onClick = { onAction(ServersAction.OnServerClick(server.server.id)) },
                            onLongClick = { removing = server.server },
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(MaterialTheme.spacings.large))
            OutlinedButton(onClick = { onAction(ServersAction.OnAddClick) }) {
                Text(text = stringResource(id = SetupR.string.add_server))
            }
        }
    }

    // The app is on no server then: the user tries again, or closes this and picks a server.
    state.failedRemoval?.let { server ->
        TvConfirmDialog(
            title = stringResource(SetupR.string.remove_server_dialog),
            text = stringResource(SetupR.string.ce_remove_server_failed, server.name),
            confirmLabel = stringResource(CoreR.string.retry),
            onConfirm = { onAction(ServersAction.DeleteServer(server.id)) },
            onDismiss = { onAction(ServersAction.DismissFailedRemoval) },
        )
    }

    removing?.let { server ->
        TvConfirmDialog(
            title = stringResource(SetupR.string.remove_server_dialog),
            text = stringResource(SetupR.string.remove_server_dialog_text, server.name),
            confirmLabel = stringResource(SetupR.string.confirm),
            onConfirm = {
                removing = null
                onAction(ServersAction.DeleteServer(server.id))
            },
            onDismiss = { removing = null },
        )
    }
}

@Preview(device = "id:tv_1080p")
@Composable
private fun ServersScreenLayoutPreview() {
    FindroidTheme {
        ServersScreenLayout(
            state =
                ServersState(
                    servers =
                        listOf(
                            ServerWithAddresses(
                                server = dummyServer,
                                addresses =
                                    listOf(
                                        ServerAddress(
                                            id = ServerAddressId.random(),
                                            address = dummyDiscoveredServer.address,
                                            serverId = "".toServerId(),
                                        ),
                                    ),
                                user = null,
                            ),
                        ),
                ),
            onAction = {},
        )
    }
}

@Preview(device = "id:tv_1080p")
@Composable
private fun ServersScreenLayoutPreviewNoServers() {
    FindroidTheme { ServersScreenLayout(state = ServersState(), onAction = {}) }
}
