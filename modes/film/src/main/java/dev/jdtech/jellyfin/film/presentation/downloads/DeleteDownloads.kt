package dev.jdtech.jellyfin.film.presentation.downloads

import dev.jdtech.jellyfin.application.downloads.port.DownloadDeleter
import dev.jdtech.jellyfin.application.downloads.port.DownloadQueuePort
import dev.jdtech.jellyfin.domain.catalog.model.Item
import dev.jdtech.jellyfin.domain.catalog.model.ItemSourceType
import java.io.File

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

/**
 * CE (#1490): what a "Delete download" would take from this device, for the dialog that asks first:
 * how many of the items have a copy here, and the bytes of their files.
 */
data class DownloadsToDelete(val count: Int, val bytes: Long)

/**
 * The items [deleteDownloads] deletes a copy of, and what their video files hold by [fileSize]. A
 * file that is gone, or on a card that is not mounted, counts as nothing, and a file two rows of an
 * older build share counts once.
 */
fun downloadsToDelete(
    items: List<Item>,
    fileSize: (path: String) -> Long = { File(it).length() },
): DownloadsToDelete {
    val stored = items.filter { item -> item.sources.any { it.type == ItemSourceType.LOCAL } }
    return DownloadsToDelete(
        count = stored.size,
        bytes =
            stored
                .flatMap { item -> item.sources.filter { it.type == ItemSourceType.LOCAL } }
                .map { it.path }
                .distinct()
                .sumOf(fileSize),
    )
}
