package dev.jdtech.jellyfin.utils.download

import dev.jdtech.jellyfin.application.downloads.port.Downloader
import dev.jdtech.jellyfin.application.downloads.port.EngineStatus
import dev.jdtech.jellyfin.domain.downloads.rule.transferPercent

/** The port's view of an engine snapshot; the engine speaks [EngineStatus] since #970's step 7. */
internal fun MediaDownloadEngine.Snapshot.toProgress(): Downloader.Progress {
    val progress =
        transferPercent(
            succeeded = status == EngineStatus.SUCCEEDED,
            running = status == EngineStatus.RUNNING,
            bytesDownloaded = bytesDownloaded,
            totalBytes = totalBytes,
        )
    return Downloader.Progress(status, progress, bytesDownloaded, totalBytes, httpStatus)
}
