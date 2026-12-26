package dev.jdtech.jellyfin.models

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import dev.jdtech.jellyfin.domain.catalog.model.Episode
import dev.jdtech.jellyfin.domain.catalog.model.Item
import dev.jdtech.jellyfin.domain.catalog.model.Movie
import dev.jdtech.jellyfin.domain.common.model.ItemId
import dev.jdtech.jellyfin.domain.common.model.ServerId
import dev.jdtech.jellyfin.domain.common.model.UserId
import dev.jdtech.jellyfin.domain.userdata.model.PlayState
import dev.jdtech.jellyfin.domain.userdata.model.UnsentPart
import java.time.LocalDateTime
import java.time.ZoneId

@Entity(tableName = "userdata", primaryKeys = ["userId", "itemId"])
data class UserDataEntity(
    val userId: UserId,
    val itemId: ItemId,
    val played: Boolean,
    val favorite: Boolean,
    val playbackPositionTicks: Long,
    val toBeSynced: Boolean = false,
    /**
     * CE (#633): when this item was last played, in epoch milliseconds: set by playback here, or
     * the server's, copied by the sync. Sent with the row, so offline playback moves the item up in
     * Continue Watching on other devices. Null when unknown.
     */
    val lastPlayedDate: Long? = null,
    /**
     * CE (#1355): the part of a marked row that changed here since the server last had it, stored
     * as [UnsentPart.stored]. Everything on a row that is not marked, and on the rows a build
     * before schema 29 left marked.
     */
    @ColumnInfo(defaultValue = "0") val unsentPart: UnsentPart = UnsentPart.EVERYTHING,
    /**
     * CE (#1418): the server a marked row is to be sent to. Two copies of a server share their user
     * and item ids, so those do not tell. Null on a row that is not marked, and on the rows a build
     * before schema 31 left marked: those go to the server the user is saved on.
     */
    @ColumnInfo(defaultValue = "NULL") val markedOn: ServerId? = null,
)

fun Item.toUserDataEntity(userId: UserId): UserDataEntity {
    return UserDataEntity(
        userId = userId,
        itemId = id,
        played = played,
        favorite = favorite,
        playbackPositionTicks = playbackPositionTicks,
        // CE (#633): the server's, so marking played offline keeps it, as the server does.
        lastPlayedDate =
            lastPlayedDateOf(this)?.atZone(ZoneId.systemDefault())?.toInstant()?.toEpochMilli(),
    )
}

/** CE (#633): when the server last saw [item] played, for the item types that carry it. */
private fun lastPlayedDateOf(item: Item): LocalDateTime? =
    when (item) {
        is Movie -> item.lastPlayedDate
        is Episode -> item.lastPlayedDate
        else -> null
    }

/** CE (#1418): whether this row is still to be sent to another server than [serverId]. */
fun UserDataEntity.waitsForAnotherServer(serverId: ServerId?): Boolean =
    toBeSynced && markedOn != null && markedOn != serverId

/** #898: the play state this row holds, for the rules in [PlayState]. */
fun UserDataEntity.toPlayState(): PlayState =
    PlayState(
        played = played,
        favorite = favorite,
        positionTicks = playbackPositionTicks,
        lastPlayedMillis = lastPlayedDate,
    )
