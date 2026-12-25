package dev.jdtech.jellyfin.domain.server.port

import dev.jdtech.jellyfin.domain.common.model.UserId
import dev.jdtech.jellyfin.domain.server.model.UserPermissions

/**
 * CE (#1379): what the signed-in user may do. Failures are thrown as `ServerException`.
 *
 * The app reads the answer from `AccountPermissions` in `application`, which keeps it for the
 * account in use.
 */
interface UserPermissionsPort {
    /**
     * The permissions of the user the token sent is for, as the server has them now. The user comes
     * from the answer: the user may be switched while the request runs. On a server without
     * `ServerCapabilities.administration` nobody is an administrator.
     */
    suspend fun permissions(): GrantedPermissions
}

/** CE (#1379): a user and what they may do. */
data class GrantedPermissions(val userId: UserId, val permissions: UserPermissions)
