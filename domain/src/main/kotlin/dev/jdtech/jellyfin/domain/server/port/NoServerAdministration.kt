package dev.jdtech.jellyfin.domain.server.port

import dev.jdtech.jellyfin.domain.common.model.ItemId
import dev.jdtech.jellyfin.domain.common.model.ServerStreamId
import dev.jdtech.jellyfin.domain.common.model.UserId
import dev.jdtech.jellyfin.domain.server.model.LibraryScan
import dev.jdtech.jellyfin.domain.server.model.MediaCounts
import dev.jdtech.jellyfin.domain.server.model.ServerException
import dev.jdtech.jellyfin.domain.server.model.ServerStorage
import dev.jdtech.jellyfin.domain.server.model.ServerStream
import dev.jdtech.jellyfin.domain.server.model.SystemStatus

/**
 * CE (#1379): the [ServerAdministration] of a server that has none
 * (`ServerCapabilities.administration` off): every request fails with [failure], and there is no
 * web page.
 */
class NoServerAdministration(
    private val failure: () -> Exception = { ServerException.NotAllowed() },
) : ServerAdministration {
    private fun fail(): Nothing = throw failure()

    override val status =
        object : SystemStatusPort {
            override suspend fun status(): SystemStatus = fail()

            override suspend fun storage(): ServerStorage? = fail()

            override suspend fun mediaCounts(): MediaCounts = fail()

            override suspend fun restart() = fail()

            override fun dashboardUrl(): String? = null
        }

    override val streams =
        object : ServerStreamsPort {
            override suspend fun streams(): List<ServerStream> = fail()

            override suspend fun userOf(id: ServerStreamId): UserId? = fail()

            override suspend fun stop(id: ServerStreamId) = fail()

            override suspend fun sendMessage(id: ServerStreamId, title: String, text: String) =
                fail()
        }

    override val libraryScan =
        object : LibraryScanPort {
            override suspend fun start() = fail()

            override suspend fun current(): LibraryScan = fail()
        }

    override val metadata =
        object : ItemMetadataPort {
            override suspend fun refresh(id: ItemId) = fail()
        }
}
