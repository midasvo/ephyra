package dev.jdtech.jellyfin.film.presentation.downloads

import dev.jdtech.jellyfin.application.downloads.port.DownloadDeleter
import dev.jdtech.jellyfin.application.downloads.port.DownloadQueuePort
import dev.jdtech.jellyfin.domain.catalog.model.Item
import dev.jdtech.jellyfin.domain.catalog.model.ItemSourceType

/**
 * CE (#1359): what "Delete download" does on every page: the items leave the [queue], and those
 * stored on this device are deleted with all their versions.
 */
internal suspend fun DownloadDeleter.deleteDownloads(items: List<Item>, queue: DownloadQueuePort) {
    for (item in items) {
        queue.remove(item.id)
        // Without a copy of this server's: another server's of the same id stays (#718).
        if (item.sources.any { it.type == ItemSourceType.LOCAL }) deleteItem(item)
    }
}
