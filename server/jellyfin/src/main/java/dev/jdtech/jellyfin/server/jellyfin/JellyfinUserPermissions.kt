package dev.jdtech.jellyfin.server.jellyfin

import dev.jdtech.jellyfin.api.JellyfinApi
import dev.jdtech.jellyfin.domain.server.port.ActiveServer
import dev.jdtech.jellyfin.domain.server.port.GrantedPermissions
import dev.jdtech.jellyfin.domain.server.port.UserPermissionsPort
import dev.jdtech.jellyfin.server.jellyfin.mappers.toUserPermissions

/** CE (#1379): what the user may do, from their policy on the server. With a [pin] as elsewhere. */
class JellyfinUserPermissions(
    private val api: JellyfinApi,
    private val pin: ActiveServer? = null,
) : UserPermissionsPort {
    override suspend fun permissions(): GrantedPermissions =
        api.pinnedCall(pin) {
            val user = api.userApi.getCurrentUser().content
            GrantedPermissions(user.id.toUserId(), user.policy.toUserPermissions())
        }
}
