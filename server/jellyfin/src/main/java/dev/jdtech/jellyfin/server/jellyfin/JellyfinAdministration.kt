package dev.jdtech.jellyfin.server.jellyfin

import dev.jdtech.jellyfin.api.JellyfinApi
import dev.jdtech.jellyfin.domain.common.model.ItemId
import dev.jdtech.jellyfin.domain.common.model.ServerStreamId
import dev.jdtech.jellyfin.domain.common.model.UserId
import dev.jdtech.jellyfin.domain.server.model.LibraryScan
import dev.jdtech.jellyfin.domain.server.model.MediaCounts
import dev.jdtech.jellyfin.domain.server.model.ServerException
import dev.jdtech.jellyfin.domain.server.model.ServerStorage
import dev.jdtech.jellyfin.domain.server.model.ServerStream
import dev.jdtech.jellyfin.domain.server.model.SystemStatus
import dev.jdtech.jellyfin.domain.server.port.ActiveServer
import dev.jdtech.jellyfin.domain.server.port.ItemMetadataPort
import dev.jdtech.jellyfin.domain.server.port.LibraryScanPort
import dev.jdtech.jellyfin.domain.server.port.ServerAdministration
import dev.jdtech.jellyfin.domain.server.port.ServerStreamsPort
import dev.jdtech.jellyfin.domain.server.port.SystemStatusPort
import dev.jdtech.jellyfin.server.jellyfin.mappers.toLibraryScan
import dev.jdtech.jellyfin.server.jellyfin.mappers.toMediaCounts
import dev.jdtech.jellyfin.server.jellyfin.mappers.toServerStorage
import dev.jdtech.jellyfin.server.jellyfin.mappers.toServerStream
import dev.jdtech.jellyfin.server.jellyfin.mappers.toSystemStatus
import dev.jdtech.jellyfin.server.jellyfin.mappers.user
import kotlinx.coroutines.CoroutineScope
import org.jellyfin.sdk.model.api.MessageCommand
import org.jellyfin.sdk.model.api.MetadataRefreshMode
import org.jellyfin.sdk.model.api.PlaystateCommand
import org.jellyfin.sdk.model.api.SessionInfoDto

/**
 * CE (#1379): a Jellyfin server's administration, over the app's client and for the user it is
 * signed in as. With a [pin], for that value's server and user, as in the other ports (#899).
 *
 * Jellyfin answers 403 to someone who is no administrator, which leaves here as
 * [ServerException.NotAllowed]. It does not do so for everything: anyone gets the counts and their
 * own streams, and someone on the local network the status and a restart.
 */
class JellyfinAdministration(
    private val api: JellyfinApi,
    private val pin: ActiveServer? = null,
) : ServerAdministration, SystemStatusPort, ServerStreamsPort, LibraryScanPort, ItemMetadataPort {
    override val status: SystemStatusPort = this
    override val streams: ServerStreamsPort = this
    override val libraryScan: LibraryScanPort = this
    override val metadata: ItemMetadataPort = this

    private suspend fun <T> call(block: suspend CoroutineScope.() -> T): T =
        try {
            api.pinnedCall(pin, block)
        } catch (e: ServerException.HttpStatus) {
            throw if (e.status == ServerException.FORBIDDEN) ServerException.NotAllowed(e) else e
        }

    override suspend fun status(): SystemStatus = call {
        api.systemApi.getSystemInfo().content.toSystemStatus()
    }

    override suspend fun storage(): ServerStorage? =
        try {
            call { api.systemApi.getSystemStorage().content.toServerStorage() }
        } catch (e: ServerException.HttpStatus) {
            // Jellyfin has the endpoint since 10.11.
            if (e.status == HTTP_NOT_FOUND) null else throw e
        }

    override suspend fun mediaCounts(): MediaCounts = call {
        api.libraryApi.getItemCounts().content.toMediaCounts()
    }

    override suspend fun restart() {
        call { api.systemApi.restartApplication() }
    }

    /** The address in use, so the page opens the way the app reaches the server. */
    override fun dashboardUrl(): String? =
        (if (pin != null) pin.baseUrl else api.api.baseUrl)
            ?.trimEnd('/')
            ?.takeIf { it.isNotEmpty() }
            ?.let { "$it/web/#/dashboard" }

    override suspend fun streams(): List<ServerStream> = call {
        sessions().mapNotNull { it.toServerStream(api.baseUrl()) }
    }

    override suspend fun userOf(id: ServerStreamId): UserId? = call {
        sessions().firstOrNull { it.id == id.value }?.user()
    }

    private suspend fun sessions(): List<SessionInfoDto> =
        api.sessionApi.getSessions(activeWithinSeconds = ACTIVE_WITHIN_SECONDS).content

    override suspend fun stop(id: ServerStreamId) {
        call { api.sessionApi.sendPlaystateCommand(id.value, PlaystateCommand.STOP) }
    }

    override suspend fun sendMessage(id: ServerStreamId, title: String, text: String) {
        call {
            api.sessionApi.sendMessageCommand(
                id.value,
                MessageCommand(header = title, text = text, timeoutMs = MESSAGE_SHOWN_MS),
            )
        }
    }

    override suspend fun start() {
        call { api.libraryApi.refreshLibrary() }
    }

    override suspend fun current(): LibraryScan = call {
        api.scheduledTaskApi.getTasks().content.toLibraryScan()
    }

    /**
     * What the web client sends for "Search for missing metadata": a full look at the providers,
     * without replacing what is there.
     */
    override suspend fun refresh(id: ItemId) {
        call {
            api.libraryApi.refreshItem(
                itemId = id.toUuid(),
                metadataRefreshMode = MetadataRefreshMode.FULL_REFRESH,
                imageRefreshMode = MetadataRefreshMode.FULL_REFRESH,
                replaceAllMetadata = false,
                replaceAllImages = false,
            )
        }
    }

    private companion object {
        const val HTTP_NOT_FOUND = 404

        /**
         * How recently a device must have been heard of. The web client's value: a paused player
         * may report only now and then.
         */
        const val ACTIVE_WITHIN_SECONDS = 960

        const val MESSAGE_SHOWN_MS = 10_000L
    }
}
