package dev.jdtech.jellyfin.domain.server.port

import dev.jdtech.jellyfin.domain.common.model.ItemId

/** CE (#1379): what the server knows about an item. Failures as in [ServerAdministration]. */
interface ItemMetadataPort {
    /**
     * Has the server look the item up again at its metadata providers and fill in what is missing.
     * What is there stays, also what was edited by hand. Returns once the server has taken the
     * request; the work is done in the background.
     */
    suspend fun refresh(id: ItemId)
}
