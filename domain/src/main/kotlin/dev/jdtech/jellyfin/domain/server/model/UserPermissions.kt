package dev.jdtech.jellyfin.domain.server.model

/**
 * CE (#1379): what the server lets the signed-in user do beyond watching. Each is a permission of
 * its own on the server: someone who is no administrator can have the others.
 *
 * These decide what the app shows. The server checks every request itself, so a permission taken
 * away while the app runs ends in a [ServerException.NotAllowed].
 */
data class UserPermissions(
    /** Manage the server: its status, everybody's streams, scans and restarts. */
    val administrator: Boolean = false,
    /** Delete media from all libraries. */
    val deleteContent: Boolean = false,
    /** Search and add subtitles. */
    val manageSubtitles: Boolean = false,
    /** Create and edit collections. */
    val manageCollections: Boolean = false,
    /** See and control what other users play. */
    val controlOtherDevices: Boolean = false,
) {
    companion object {
        /** Nothing beyond watching; also what applies until the server has said. */
        val NONE = UserPermissions()
    }
}
