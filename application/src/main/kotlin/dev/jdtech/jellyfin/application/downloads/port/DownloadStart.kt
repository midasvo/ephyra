package dev.jdtech.jellyfin.application.downloads.port

import dev.jdtech.jellyfin.domain.downloads.model.DownloadFailure

/** What [Downloader.downloadItem] did: started the download, or why it could not. */
sealed interface DownloadStart {
    /** The engine runs the download as [downloadId], a fresh one or a resumed partial. */
    data class Started(val downloadId: Long) : DownloadStart

    /**
     * The download did not start, for [reason]. The words for it are made outside `application`
     * (`DownloadTexts` in `downloads`).
     */
    data class Failed(val reason: DownloadFailure) : DownloadStart
}
