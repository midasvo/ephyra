package dev.jdtech.jellyfin.application.downloads.port

import dev.jdtech.jellyfin.domain.common.model.ServerId

/** How many downloads a server has on this device, and the bytes their files take. */
data class DownloadsOfServer(val count: Int = 0, val bytes: Long = 0L)

/**
 * CE (#1359): the downloads of one saved server as a whole, for removing that server. Implemented
 * by `ServerDownloadsService`; bound to [None] on TV where downloads do not exist (TV ADR 0007).
 */
interface ServerDownloads {
    /** The downloads of [serverId]: finished, unfinished and waiting ones. */
    suspend fun of(serverId: ServerId): DownloadsOfServer

    /**
     * Stops and deletes every download of [serverId], files and rows. Those of other servers stay.
     * It can be called again after an interruption and then deletes what is left.
     */
    suspend fun deleteAll(serverId: ServerId)

    object None : ServerDownloads {
        override suspend fun of(serverId: ServerId) = DownloadsOfServer()

        override suspend fun deleteAll(serverId: ServerId) = Unit
    }
}
