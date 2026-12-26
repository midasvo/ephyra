package dev.jdtech.jellyfin.application.userdata.port

import dev.jdtech.jellyfin.domain.common.model.ItemId
import dev.jdtech.jellyfin.domain.common.model.ServerId
import dev.jdtech.jellyfin.domain.common.model.UserId
import dev.jdtech.jellyfin.domain.server.model.AccountKey
import dev.jdtech.jellyfin.domain.userdata.model.PlayState
import dev.jdtech.jellyfin.domain.userdata.model.UnsentPart

/**
 * What the user data sync reads and writes in the local database (#899, part B). The decisions of
 * which state wins and what is sent are in `PlayState` (#898); this port only reads and writes.
 * Each method is one query or transaction of the database behind it, in the order the sync calls
 * them.
 */
interface PendingUserDataStore {
    /** The saved servers, for the sync to visit one by one. */
    suspend fun servers(): List<SyncServer>

    /**
     * The address in use and the users of [server], or null when it is gone or has no address in
     * use.
     */
    suspend fun targetOf(server: SyncServer): SyncTarget?

    /**
     * The rows of [account] that still have to reach the server: those of the downloaded movies and
     * episodes of its server, and those of items whose download was deleted before the sync ran. CE
     * (#1418): only changes made on that server. A copy of it has the same user and item ids.
     */
    suspend fun pending(account: AccountKey): List<PendingUserData>

    /**
     * The downloaded movies and episodes of [account]'s server whose user data has reached the
     * server, so the server's values may replace it. Rows still to be sent are left out. CE
     * (#1389): and its stored shows and seasons, marked or not, as no sync sends their rows. CE
     * (#1418): a row marked for another server is among them; [refreshFromServer] keeps its change
     * for that server.
     */
    suspend fun syncedItemIds(account: AccountKey): List<ItemId>

    /**
     * Whether any movie or episode row, stored or not, still has to reach the server. CE (#1418):
     * not one for a server its user is not saved on now, which no sync can send.
     */
    suspend fun hasUserDataToBeSynced(): Boolean

    /** Whether any download has user data the server may refresh, see [syncedItemIds]. */
    suspend fun hasSyncedUserData(): Boolean

    /**
     * Writes the server's [state] into the row of a download, unless the row is marked to be sent
     * to the server of [account]. CE (#1389): the row of a show or a season takes it whatever its
     * mark, and loses the mark. Returns how many rows changed (1 or 0).
     */
    suspend fun refreshFromServer(account: AccountKey, itemId: ItemId, state: PlayState): Int

    /**
     * The server and the row agree on [stored], after the sync sent what it had to: writes [stored]
     * into the row and counts it as sent, but only while the row still holds [sent]. Returns 1 when
     * the row was written.
     */
    suspend fun storeSynced(account: AccountKey, sent: PendingUserData, stored: PlayState): Int

    /** Unmarks the row of [itemId] without sending it: the item is gone from the server. */
    suspend fun dropToBeSynced(account: AccountKey, itemId: ItemId)

    /** Removes a synced row whose download is gone; does nothing while the item is stored. */
    suspend fun deleteIfOrphaned(account: AccountKey, itemId: ItemId)
}

/**
 * A row of the user data still to be sent: the item, the state the row holds and, CE (#1355), which
 * part of it changed here since the server last had the row.
 */
data class PendingUserData(
    val itemId: ItemId,
    val state: PlayState,
    val part: UnsentPart = UnsentPart.EVERYTHING,
)

/** A saved server as the sync visits it. */
data class SyncServer(val id: ServerId, val type: String)

/** The address in use of a [SyncServer] and its users. */
data class SyncTarget(val address: String, val users: List<SyncUser>)

/** A user of a saved server, with the token the sync logs in with. */
data class SyncUser(val id: UserId, val accessToken: String?)
