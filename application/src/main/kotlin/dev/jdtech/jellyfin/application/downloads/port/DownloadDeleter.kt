package dev.jdtech.jellyfin.application.downloads.port

import dev.jdtech.jellyfin.domain.catalog.model.Item

/**
 * Deletes a downloaded item's local files and database rows. Implemented by `Downloader` in
 * `downloads`; bound to [None] on TV where downloads do not exist (TV ADR 0007).
 */
interface DownloadDeleter {
    /**
     * Deletes the download of [item]: every version of it on this device, then its rows. CE
     * (#1359): a caller that only passed the first version left the others behind.
     */
    suspend fun deleteItem(item: Item)

    object None : DownloadDeleter {
        override suspend fun deleteItem(item: Item) = Unit
    }
}
