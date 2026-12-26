package dev.jdtech.jellyfin.models

import androidx.room3.Entity
import dev.jdtech.jellyfin.domain.common.model.ItemId
import dev.jdtech.jellyfin.domain.common.model.ServerId
import dev.jdtech.jellyfin.domain.common.model.UserId
import dev.jdtech.jellyfin.domain.userdata.model.UnsentPart

/**
 * CE (#1418): a change still to be sent to [serverId], kept here while the user's row in `userdata`
 * is used for a copy of that server, which has the same user and item ids. It goes back into the
 * row before a sync of [serverId] reads what is pending.
 */
@Entity(tableName = "unsentuserdata", primaryKeys = ["serverId", "userId", "itemId"])
data class UnsentUserDataEntity(
    val serverId: ServerId,
    val userId: UserId,
    val itemId: ItemId,
    val played: Boolean,
    val favorite: Boolean,
    val playbackPositionTicks: Long,
    val lastPlayedDate: Long?,
    val unsentPart: UnsentPart,
)

/** The marked row as it is kept for [serverId]. */
fun UserDataEntity.toUnsentUserDataEntity(serverId: ServerId): UnsentUserDataEntity =
    UnsentUserDataEntity(
        serverId = serverId,
        userId = userId,
        itemId = itemId,
        played = played,
        favorite = favorite,
        playbackPositionTicks = playbackPositionTicks,
        lastPlayedDate = lastPlayedDate,
        unsentPart = unsentPart,
    )

/** The row of `userdata` again, marked for its server. */
fun UnsentUserDataEntity.toUserDataEntity(): UserDataEntity =
    UserDataEntity(
        userId = userId,
        itemId = itemId,
        played = played,
        favorite = favorite,
        playbackPositionTicks = playbackPositionTicks,
        toBeSynced = true,
        lastPlayedDate = lastPlayedDate,
        unsentPart = unsentPart,
        markedOn = serverId,
    )
