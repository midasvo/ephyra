package dev.jdtech.jellyfin.setup.presentation.servers

import dev.jdtech.jellyfin.application.downloads.port.DownloadsOfServer
import dev.jdtech.jellyfin.domain.server.model.Server
import dev.jdtech.jellyfin.domain.server.model.ServerWithAddresses

data class ServersState(
    val servers: List<ServerWithAddresses> = emptyList(),
    /** CE (#1359): the server the user is asked about, or null when the dialog is closed. */
    val removal: ServerRemoval? = null,
    /** CE (#1359): the server that could not be removed, until the user has seen it. */
    val failedRemoval: Server? = null,
)

/** CE (#1359): what the "Remove server" dialog says: the server, and the downloads it takes. */
data class ServerRemoval(val server: Server, val downloads: DownloadsOfServer)
