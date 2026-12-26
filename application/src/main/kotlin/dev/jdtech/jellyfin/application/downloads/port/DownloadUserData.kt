package dev.jdtech.jellyfin.application.downloads.port

import dev.jdtech.jellyfin.domain.catalog.model.Item
import dev.jdtech.jellyfin.domain.common.model.ItemId
import dev.jdtech.jellyfin.domain.common.model.ServerId
import dev.jdtech.jellyfin.domain.common.model.UserId
import dev.jdtech.jellyfin.domain.server.model.AccountKey
import dev.jdtech.jellyfin.domain.userdata.model.PlayState
import dev.jdtech.jellyfin.domain.userdata.model.UnsentPart

/**
 * #967: the user data a download stores with its item, and what of it is still to be sent to the
 * server (#281).
 *
 * Downloads are stored per server (#718): a query that is of one server takes its [ServerId], one
 * of a user on a server an [AccountKey]. A row is otherwise keyed as Room keys it. One of the roles
 * the download store was split into (#967); `RoomDownloadStore` in `data` implements them all.
 */
interface DownloadUserData {
    /**
     * Stores [item]'s user data, as the server sent it, for [userId], unless the user has progress
     * for it that is still to be sent to the server: that is newer, and stays.
     */
    suspend fun storeUserDataOfDownload(userId: UserId, item: Item)

    /** Whether [userId] has user data for [itemId] still to be sent to the server. */
    suspend fun hasUserDataToBeSynced(userId: UserId, itemId: ItemId): Boolean

    /**
     * Deletes the user data of [itemId] that has reached the server, of every user. What is still
     * to be sent outlives the download, and the sync removes it (#281).
     */
    suspend fun deleteSyncedUserData(itemId: ItemId)

    /**
     * #966: applies [change] to the user data of [itemId] for [account] and marks it to be sent to
     * its server, in one transaction, so the sync's refresh from the server (which leaves marked
     * rows alone) cannot land in between (CE, #635). Without a row (the item is not stored) nothing
     * is written or marked. Says whether a row was marked, and what it holds after the write.
     *
     * CE (#1356): the row of a show or a season is neither written nor marked: the sync sends the
     * rows of movies and episodes only. The answer says so ([MarkedUserData.notSynced]), and the
     * caller applies the change with [updatePlayState] once the server has it.
     *
     * CE (#1355): [part] is what [change] can touch, and all the sync sends, unless another part of
     * the row is still to be sent.
     *
     * CE (#1418): the mark is for the server of [account] only. A change that waited for another
     * server, a copy with the same user and item ids, goes to this one with it
     * ([MarkedUserData.takenOver]).
     */
    suspend fun writeAndMarkToBeSynced(
        account: AccountKey,
        itemId: ItemId,
        part: UnsentPart = UnsentPart.EVERYTHING,
        change: (PlayState) -> PlayState,
    ): MarkedUserData

    /**
     * #966: marks the user data of [itemId] for [account] to be sent; false without a row, or when
     * it was marked already. [part] as in [writeAndMarkToBeSynced]; CE (#1355): on a row that was
     * marked already it is added to what the row has to send, in one transaction.
     *
     * CE (#1418): this is the mark after a request that failed or was cancelled, maybe long after
     * the change. A row that is marked for another server by then holds a later change: it is left
     * alone. Nothing is marked for a server that was removed meanwhile.
     */
    suspend fun markToBeSynced(
        account: AccountKey,
        itemId: ItemId,
        part: UnsentPart = UnsentPart.EVERYTHING,
    ): Boolean

    /**
     * #966: takes the mark off the user data of [itemId] for [account], only while it still holds
     * [written]: a later change keeps its mark. CE (#1355): and only while what the row has to send
     * is still [part], as it was marked. Returns whether the row is still marked, so it still has
     * something to send.
     */
    suspend fun clearToBeSynced(
        account: AccountKey,
        itemId: ItemId,
        written: PlayState,
        part: UnsentPart = UnsentPart.EVERYTHING,
    ): Boolean

    /**
     * #966: applies [change] to the user data of [itemId] for [userId], in one transaction, without
     * touching its mark. Without a row or when [change] answers null, nothing is written.
     */
    suspend fun updatePlayState(userId: UserId, itemId: ItemId, change: (PlayState) -> PlayState?)
}

/**
 * #966: what [DownloadUserData.writeAndMarkToBeSynced] did: whether it marked a row, and the play
 * state the row holds after the write (null without a row).
 *
 * CE (#1356): [notSynced] says nothing was written because no sync will ever send the row (a show's
 * or a season's).
 *
 * CE (#1418): [takenOver] says the row waited for another server until this write. It has more to
 * send than this change, and no sync was asked for on this server yet.
 */
data class MarkedUserData(
    val marked: Boolean,
    val written: PlayState?,
    val notSynced: Boolean = false,
    val takenOver: Boolean = false,
)
