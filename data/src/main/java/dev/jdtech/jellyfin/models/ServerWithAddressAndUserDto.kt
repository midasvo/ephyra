package dev.jdtech.jellyfin.models

import androidx.room3.Embedded
import androidx.room3.Relation
import dev.jdtech.jellyfin.domain.server.model.ServerWithAddressAndUser
import dev.jdtech.jellyfin.domain.server.model.User

data class ServerWithAddressAndUserDto(
    @Embedded val server: ServerEntity,
    @Relation(parentColumns = ["currentServerAddressId"], entityColumns = ["id"])
    val address: ServerAddressEntity?,
    @Relation(parentColumns = ["currentUserId"], entityColumns = ["id"]) val user: UserEntity?,
)

fun ServerWithAddressAndUserDto.toServerWithAddressAndUser(): ServerWithAddressAndUser =
    ServerWithAddressAndUser(
        server.toServer(),
        address?.toServerAddress(),
        currentUserOf(server, user),
    )

/**
 * CE (#1427): [user] when it is saved for [server]. A relation matches the id alone, which a copy
 * of the server shares; see `getServerCurrentUser`.
 */
internal fun currentUserOf(server: ServerEntity, user: UserEntity?): User? =
    user?.takeIf { it.serverId == server.id }?.toUser()
