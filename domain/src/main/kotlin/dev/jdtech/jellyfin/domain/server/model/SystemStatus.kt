package dev.jdtech.jellyfin.domain.server.model

/** CE (#1379): how the server is doing, for its administrator. */
data class SystemStatus(
    val name: String,
    /** Null when the server does not say. */
    val version: String?,
    /** A change on the server (a plugin, a setting) waits for a restart. */
    val restartNeeded: Boolean,
    val updateAvailable: Boolean,
)

/**
 * CE (#1379): the space left on the disks the media is on, in bytes. A disk that holds several
 * libraries counts once.
 */
data class ServerStorage(val freeBytes: Long, val totalBytes: Long)

/** CE (#1379): how much the server holds. */
data class MediaCounts(val movies: Int, val shows: Int, val episodes: Int)

/**
 * CE (#1379): the scan of all libraries. [progress] is from 0 to 1, null when nothing runs or the
 * server does not say how far it is.
 */
data class LibraryScan(val running: Boolean, val progress: Float? = null)
