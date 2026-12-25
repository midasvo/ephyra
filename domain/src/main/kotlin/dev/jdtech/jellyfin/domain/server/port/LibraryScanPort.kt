package dev.jdtech.jellyfin.domain.server.port

import dev.jdtech.jellyfin.domain.server.model.LibraryScan

/** CE (#1379): looking for new and changed files. Failures as in [ServerAdministration]. */
interface LibraryScanPort {
    /**
     * Starts a scan of all libraries. Returns once the server has taken the request; [current] may
     * say nothing runs for a moment after that.
     */
    suspend fun start()

    suspend fun current(): LibraryScan
}
