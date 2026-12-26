package dev.jdtech.jellyfin.domain.server.port

import dev.jdtech.jellyfin.domain.server.model.MediaCounts
import dev.jdtech.jellyfin.domain.server.model.ServerStorage
import dev.jdtech.jellyfin.domain.server.model.SystemStatus

/** CE (#1379): the server as a whole. Failures as in [ServerAdministration]. */
interface SystemStatusPort {
    suspend fun status(): SystemStatus

    /** Null when the server cannot say (Jellyfin before 10.11). */
    suspend fun storage(): ServerStorage?

    suspend fun mediaCounts(): MediaCounts

    /**
     * Restarts the server, which ends every stream. Returns once the server has taken the request;
     * it is away for a while after that.
     *
     * A server may allow this to someone who is no administrator (Jellyfin does, on the local
     * network). A caller checks `UserPermissions.administrator` first, and does not count on a
     * `NotAllowed`.
     */
    suspend fun restart()

    /** The server's own web page for managing it, null when it has none or no server is set. */
    fun dashboardUrl(): String?
}
