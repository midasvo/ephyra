package dev.jdtech.jellyfin.application.userdata.port

import dev.jdtech.jellyfin.domain.common.model.ItemId

/**
 * #967: the current user's marks on an item: favourite and played. One of the roles the repository
 * was split into. A change is written to Room first and sent to the server, or kept for the user
 * data sync when the server is away (`PendingUserDataStore`, #899).
 *
 * CE (#1356, #1390): a mark that is kept nowhere throws when the server does not get it: one on a
 * show or a season, and one on an item that is not downloaded. The page then stays as it is.
 */
interface UserDataUpdates {
    suspend fun markAsFavorite(itemId: ItemId)

    suspend fun unmarkAsFavorite(itemId: ItemId)

    suspend fun markAsPlayed(itemId: ItemId)

    suspend fun markAsUnplayed(itemId: ItemId)
}
