package dev.jdtech.jellyfin.core.server

import dev.jdtech.jellyfin.domain.server.model.ServerType
import dev.jdtech.jellyfin.domain.server.port.ActiveServerHolder
import dev.jdtech.jellyfin.http.MediaHttpClient
import okhttp3.OkHttpClient

/**
 * #1366: the [MediaHttpClient] of the server in use. For a type without an adapter it is a plain
 * client, not a failure: the player takes a client before it knows what it plays, and downloads
 * still play then.
 */
class CurrentMediaHttpClient(
    private val clients: Map<ServerType, MediaHttpClient>,
    private val active: ActiveServerHolder,
) : MediaHttpClient {
    private val plain by lazy { OkHttpClient() }

    override fun client(): OkHttpClient =
        clients.forStoredType(active.value.type)?.client() ?: plain
}
