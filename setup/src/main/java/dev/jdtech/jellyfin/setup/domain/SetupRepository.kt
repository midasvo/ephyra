package dev.jdtech.jellyfin.setup.domain

import dev.jdtech.jellyfin.application.downloads.port.DownloadsOfServer
import dev.jdtech.jellyfin.domain.common.model.ServerAddressId
import dev.jdtech.jellyfin.domain.common.model.ServerId
import dev.jdtech.jellyfin.domain.common.model.UserId
import dev.jdtech.jellyfin.domain.server.model.DiscoveredServer
import dev.jdtech.jellyfin.domain.server.model.QuickConnectState
import dev.jdtech.jellyfin.domain.server.model.Server
import dev.jdtech.jellyfin.domain.server.model.ServerAddress
import dev.jdtech.jellyfin.domain.server.model.ServerCapabilities
import dev.jdtech.jellyfin.domain.server.model.ServerWithAddresses
import dev.jdtech.jellyfin.domain.server.model.User
import dev.jdtech.jellyfin.domain.server.port.ActiveServer
import dev.jdtech.jellyfin.domain.server.port.QuickConnectApproval
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/** CE (#1359): the servers being removed, and the one whose removal failed last. */
data class ServerRemovals(val running: Set<ServerId> = emptySet(), val failed: Server? = null)

interface SetupRepository {
    /** #769: what servers of the type being logged in to can do. Read when a screen loads. */
    val capabilities: ServerCapabilities

    fun discoverServers(): Flow<DiscoveredServer>

    suspend fun getServers(): List<ServerWithAddresses>

    suspend fun getCurrentServer(): Server?

    /** CE (#1359): the downloads [deleteServer] deletes with the server. */
    suspend fun downloadsOfServer(serverId: ServerId): DownloadsOfServer

    /**
     * Removes the server with its downloads, addresses and users. From the start it is no longer
     * the one in use, nor in [getServers]. A failure is in [removals], and the server stays.
     */
    suspend fun deleteServer(serverId: ServerId)

    /**
     * CE (#1359): kept here, as removing the server in use closes the screen it was asked on: the
     * app goes to the setup flow, whose list of servers shows how it ended.
     */
    val removals: StateFlow<ServerRemovals>

    /** The user has seen that a removal failed. */
    fun dismissFailedRemoval()

    suspend fun getIsQuickConnectEnabled(): Boolean

    suspend fun initiateQuickConnect(): QuickConnectState

    suspend fun getQuickConnectState(secret: String): QuickConnectState

    /**
     * #855: approves the Quick Connect [code] another device shows, as the user signed in to the
     * current server.
     */
    suspend fun authorizeQuickConnect(code: String): QuickConnectApproval

    /** False when the server is being removed: it cannot be used any more. */
    suspend fun setCurrentServer(serverId: ServerId): Boolean

    suspend fun addServer(address: String): Server

    suspend fun loadDisclaimer(): String?

    /**
     * Signs in and makes that user the current one. CE (#1364): false when another login finished
     * first, or another user or server was put on meanwhile; that one stays.
     *
     * CE (#1360): throws [dev.jdtech.jellyfin.domain.server.model.ServerException.OtherServer] when
     * another server than the saved one answers at the address. When the check before the login
     * reads its id, nothing is sent there. When only the login's answer shows it (the check could
     * not tell, or the server changed in between), the password or secret was sent; the new session
     * is then ended, best effort, and nothing is saved.
     */
    suspend fun login(username: String, password: String): Boolean

    /** As [login], with the secret of an approved Quick Connect code. */
    suspend fun loginWithSecret(secret: String): Boolean

    suspend fun getUsers(serverId: ServerId): List<User>

    suspend fun getPublicUsers(serverId: ServerId): List<User>

    suspend fun updateUserImageTag(userId: UserId, tag: String?)

    suspend fun getCurrentUser(): User?

    suspend fun deleteUser(userId: UserId)

    /**
     * CE (#1437): whether the user was put on. False when they were removed, or are saved for
     * another server than the one in use (#1427).
     */
    suspend fun setCurrentUser(userId: UserId): Boolean

    /** CE (#299): no profile is open on the current server; the app goes to the user selection. */
    suspend fun clearCurrentUser()

    suspend fun setCurrentAddress(addressId: ServerAddressId)

    /**
     * CE (#1167): as [setCurrentAddress], but only while the server in use is still [from], checked
     * under the same lock; false when it was not. For the automatic switch, so a pick by hand wins.
     */
    suspend fun setCurrentAddressIfStill(addressId: ServerAddressId, from: ActiveServer): Boolean

    /**
     * Adds [address] to the saved server [serverId] after checking that the server answering there
     * is that server. Checking never changes the base URL of the client the app is using.
     *
     * @throws AddressRejected when another server or none answers, or the address is already saved.
     */
    suspend fun addAddress(serverId: ServerId, address: String): ServerAddress

    /** CE (#1167): in the server's order, the preferred one first. */
    suspend fun getAddresses(serverId: ServerId): List<ServerAddress>

    /**
     * CE (#1167): moves [addressId] one place earlier ([up]) or later in its server's order.
     * Nothing at either end.
     */
    suspend fun moveAddress(serverId: ServerId, addressId: ServerAddressId, up: Boolean)

    /** CE (#1167): whether the app moves between the addresses of [serverId] by itself. */
    suspend fun getAutoSwitchAddress(serverId: ServerId): Boolean

    suspend fun setAutoSwitchAddress(serverId: ServerId, on: Boolean)

    /** The address the app uses for [serverId]. */
    suspend fun getCurrentAddress(serverId: ServerId): ServerAddress?

    /** False, and nothing removed, when [addressId] is the address its server uses. */
    suspend fun deleteAddress(addressId: ServerAddressId): Boolean
}
