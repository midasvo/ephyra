package dev.jdtech.jellyfin.application.downloads.service

import dev.jdtech.jellyfin.application.catalog.service.DataChangeEvents
import dev.jdtech.jellyfin.application.downloads.port.DownloadSources
import dev.jdtech.jellyfin.application.downloads.port.DownloadedItemRows
import dev.jdtech.jellyfin.application.downloads.port.Downloader
import dev.jdtech.jellyfin.application.downloads.port.DownloadsOfServer
import dev.jdtech.jellyfin.application.downloads.port.ServerDownloads
import dev.jdtech.jellyfin.application.downloads.port.StoredItemRow
import dev.jdtech.jellyfin.domain.common.model.ItemId
import dev.jdtech.jellyfin.domain.common.model.ServerId
import dev.jdtech.jellyfin.domain.downloads.model.DownloadStage
import dev.jdtech.jellyfin.domain.downloads.rule.holdsSlot
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * CE (#1359): the downloads of one server, in the [queue] and in the store. The queue lets go of
 * them first, so it starts none of them again while the [downloader] deletes files and rows.
 */
class ServerDownloadsService(
    private val queue: DownloadQueue,
    private val downloader: Downloader,
    private val itemRows: DownloadedItemRows,
    private val downloadSources: DownloadSources,
    private val dataChanges: DataChangeEvents = DataChangeEvents(),
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : ServerDownloads {
    override suspend fun of(serverId: ServerId): DownloadsOfServer =
        withContext(io) {
            val items = itemRows.itemsOfServer(serverId)
            val stored = downloadSources.localSourcesOfItems(items.map { it.id })
            val unfinished =
                queued(serverId, items).filter { it.stage !is DownloadStage.Finished }.map { it.id }
            DownloadsOfServer(
                count = (stored.keys + unfinished).size,
                bytes = stored.values.sumOf { sources -> sources.sumOf { it.size } },
            )
        }

    override suspend fun deleteAll(serverId: ServerId) =
        withContext(io) {
            // From the end of the queue: a running one that goes first frees a slot, and the queue
            // would start the next of this server in it.
            val queued = queued(serverId, itemRows.itemsOfServer(serverId))
            for (entry in queued.asReversed()) queue.removeAndWait(entry.id, listed = entry)
            // Read again: a cancelled download took its rows with it.
            val items = itemRows.itemsOfServer(serverId)
            for (item in items) downloader.deleteStoredItem(item, serverId)
            if (queued.isNotEmpty() || items.isNotEmpty()) dataChanges.onChanged()
        }

    /** The queue's entries of [serverId]; one restored from its rows is told by [items]. */
    private fun queued(serverId: ServerId, items: List<StoredItemRow>): List<DownloadQueue.Entry> {
        val ids: Set<ItemId> = items.map { it.id }.toSet()
        return queue.entries.value.filter {
            if (it.serverId != null) it.serverId == serverId else it.id in ids
        }
    }
}

/**
 * The entry after it was asked for again on [server] (#718: servers can share item ids). A download
 * that waits is [server]'s now. One that is being started or transferred stays the server's whose
 * bytes and rows it has.
 */
internal fun DownloadQueue.Entry.askedOn(server: ServerId): DownloadQueue.Entry {
    val stage = stage
    val started = stage.holdsSlot || (stage is DownloadStage.Queued && stage.startAttemptId != null)
    return if (started) this else copy(serverId = server)
}
