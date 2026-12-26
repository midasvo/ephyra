package dev.jdtech.jellyfin.setup.data

import dev.jdtech.jellyfin.application.downloads.port.DownloadsOfServer
import dev.jdtech.jellyfin.application.downloads.port.ServerDownloads
import dev.jdtech.jellyfin.application.playback.service.LastReports
import dev.jdtech.jellyfin.application.server.port.ServerAddresses
import dev.jdtech.jellyfin.application.server.port.StoredServers
import dev.jdtech.jellyfin.application.server.port.StoredUsers
import dev.jdtech.jellyfin.core.R as CoreR
import dev.jdtech.jellyfin.core.server.ServerConnectors
import dev.jdtech.jellyfin.domain.common.model.ServerAddressId
import dev.jdtech.jellyfin.domain.common.model.ServerId
import dev.jdtech.jellyfin.domain.common.model.UserId
import dev.jdtech.jellyfin.domain.server.model.AccountKey
import dev.jdtech.jellyfin.domain.server.model.DiscoveredServer
import dev.jdtech.jellyfin.domain.server.model.QuickConnectState
import dev.jdtech.jellyfin.domain.server.model.Server
import dev.jdtech.jellyfin.domain.server.model.ServerAddress
import dev.jdtech.jellyfin.domain.server.model.ServerCapabilities
import dev.jdtech.jellyfin.domain.server.model.ServerException
import dev.jdtech.jellyfin.domain.server.model.ServerType
import dev.jdtech.jellyfin.domain.server.model.ServerWithAddresses
import dev.jdtech.jellyfin.domain.server.model.User
import dev.jdtech.jellyfin.domain.server.port.ActiveServer
import dev.jdtech.jellyfin.domain.server.port.ActiveServerHolder
import dev.jdtech.jellyfin.domain.server.port.AuthenticatedUser
import dev.jdtech.jellyfin.domain.server.port.QuickConnectApproval
import dev.jdtech.jellyfin.domain.server.port.ResolvedServer
import dev.jdtech.jellyfin.domain.server.port.ServerConnectException
import dev.jdtech.jellyfin.domain.server.port.ServerConnector
import dev.jdtech.jellyfin.domain.server.port.ServerIssue
import dev.jdtech.jellyfin.models.ExceptionUiText
import dev.jdtech.jellyfin.models.ExceptionUiTexts
import dev.jdtech.jellyfin.models.UiText
import dev.jdtech.jellyfin.settings.domain.AppPreferences
import dev.jdtech.jellyfin.setup.R as SetupR
import dev.jdtech.jellyfin.setup.domain.AddressRejected
import dev.jdtech.jellyfin.setup.domain.ServerRemovals
import dev.jdtech.jellyfin.setup.domain.SetupRepository
import javax.inject.Provider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import timber.log.Timber

/**
 * The saved servers, addresses and users in Room. Talking to a server goes through [connectors]
 * (#761), the one of the server's type (#770), and [active] is the server and user the app talks
 * to.
 *
 * #899: putting another server on (adding one, switching to one) writes its type, address, token
 * and user to [active] as one value. A login, a user or an address switch keeps the server, so its
 * type, and changes the value in one write too ([ActiveServerHolder.onSameServer]).
 */
class SetupRepositoryImpl(
    private val connectors: ServerConnectors,
    private val storedServers: StoredServers,
    private val serverAddresses: ServerAddresses,
    private val storedUsers: StoredUsers,
    private val appPreferences: AppPreferences,
    private val active: ActiveServerHolder,
    // CE (#1359): a Provider, as the download queue behind it needs `ServerAvailability`, whose
    // implementation switches addresses through this repository.
    private val serverDownloads: Provider<ServerDownloads>,
    private val lastReports: LastReports,
) : SetupRepository {
    /** The login screens' server; none for a type this build has no adapter for. */
    override val capabilities: ServerCapabilities
        get() =
            connectors.ofStoredTypeOrNull(active.value.type)?.capabilities
                ?: ServerCapabilities.NONE

    override fun discoverServers(): Flow<DiscoveredServer> {
        return connectors.discover()
    }

    /**
     * #770: the connector of the server on the client, which the login screens are about. Throws
     * [dev.jdtech.jellyfin.domain.server.port.UnsupportedServerTypeException] for a type this build
     * has no adapter for, which the screens show as their error.
     */
    private fun clientConnector(): ServerConnector = connectors.ofStoredType(active.value.type)

    override suspend fun getServers(): List<ServerWithAddresses> {
        return storedServers.serversWithAddresses().filter {
            it.server.id !in _removals.value.running
        }
    }

    override suspend fun getCurrentServer(): Server? {
        return appPreferences.currentServerId()?.let { id -> storedServers.server(id) }
    }

    override suspend fun downloadsOfServer(serverId: ServerId): DownloadsOfServer =
        serverDownloads.get().of(serverId)

    private val _removals = MutableStateFlow(ServerRemovals())
    override val removals: StateFlow<ServerRemovals> = _removals.asStateFlow()

    override fun dismissFailedRemoval() = _removals.update { it.copy(failed = null) }

    /**
     * CE (#1359): the server is no longer the one in use first, so nothing is queued or stored for
     * it any more. Then its downloads go, and its row last. Only that row leads a user to the
     * downloads, so when the app is killed in between, the server is still listed and removing it
     * again deletes the rest. Leaving the screen does not cut it off.
     */
    override suspend fun deleteServer(serverId: ServerId) =
        withContext(NonCancellable) {
            if (serverId in _removals.value.running) return@withContext
            _removals.update { ServerRemovals(it.running + serverId) }
            var failed: Server? = null
            try {
                failed = storedServers.server(serverId)
                stopUsing(serverId)
                serverDownloads.get().deleteAll(serverId)
                // CE (#1437): a video of it stopped at [stopUsing]; its stop needs the token.
                lastReports.awaitSent { it.serverId == serverId }
                // CE (#334): the saved logins go with the server, so sign them out there too.
                coroutineScope {
                    storedUsers
                        .users(serverId)
                        .map { user -> async { sessionOnServer(user)?.end() } }
                        .awaitAll()
                }
                storedServers.deleteServer(serverId)
                failed = null
            } catch (e: Exception) {
                Timber.e(e, "Failed to remove a server")
            }
            _removals.update { ServerRemovals(it.running - serverId, failed ?: it.failed) }
        }

    /** The app is on no server after this, as before the first one, and shows the server list. */
    private suspend fun stopUsing(serverId: ServerId) = selection.withLock {
        if (appPreferences.currentServerId() == serverId) appPreferences.setCurrentServerId(null)
        if (active.value.serverId == serverId) active.switchTo(ActiveServer.NONE)
    }

    /**
     * CE (#334): a user's session on their server: [end] revokes the token. Removing a login used
     * to leave both behind: the token stayed valid and the server kept listing the session.
     */
    private class SessionOnServer(
        private val connector: ServerConnector,
        private val address: String,
        private val token: String,
    ) {
        suspend fun end() {
            connector.endSession(baseUrl = address, accessToken = token)
        }
    }

    /** What ending [user]'s session takes; `null` when there is nothing to end or ask. */
    private suspend fun sessionOnServer(user: User): SessionOnServer? {
        val token = user.accessToken ?: return null
        val saved = storedServers.serverWithAddressAndUser(user.serverId) ?: return null
        val address = saved.address ?: return null
        // CE (#770): a server of a type this build cannot talk to is still removed, without this.
        val connector = connectors.ofStoredTypeOrNull(saved.server.type) ?: return null
        return SessionOnServer(connector, address.address, token)
    }

    /**
     * #761: the address the client uses, which the login screens are about. CE (#984): it is the
     * server's current address in Room as well: re-adding a saved server by another address makes
     * that one current in both.
     */
    private fun clientAddress(): String = checkNotNull(active.value.baseUrl) { "No server is set" }

    override suspend fun getIsQuickConnectEnabled(): Boolean =
        withContext(Dispatchers.IO) { clientConnector().quickConnectEnabled(clientAddress()) }

    override suspend fun initiateQuickConnect(): QuickConnectState =
        withContext(Dispatchers.IO) {
            val server = active.value
            val connector = connectors.ofStoredType(server.type)
            val address = checkNotNull(server.baseUrl) { "No server is set" }
            // CE (#1360): no code from another server, which the user would approve for nothing.
            refuseOtherServer(connector, address, server.serverId)
            connector.startQuickConnect(address)
        }

    override suspend fun getQuickConnectState(secret: String): QuickConnectState =
        withContext(Dispatchers.IO) { clientConnector().quickConnectState(clientAddress(), secret) }

    /** #855: the address and the token of one value, so both are the same server's. */
    override suspend fun authorizeQuickConnect(code: String): QuickConnectApproval {
        val server = active.value
        val address = checkNotNull(server.baseUrl) { "No server is set" }
        val token = checkNotNull(server.accessToken) { "Nobody is signed in" }
        return withContext(Dispatchers.IO) {
            connectors.ofStoredType(server.type).authorizeQuickConnect(address, token, code)
        }
    }

    // CE (#984): under the address lock, so a selection on this server cannot land between the
    // read of its address and the switch, and leave the switch on the address it replaced.
    override suspend fun setCurrentServer(serverId: ServerId): Boolean = selection.withLock {
        if (serverId in _removals.value.running) return@withLock false
        val serverWithAddressAndUser =
            storedServers.serverWithAddressAndUser(serverId) ?: return@withLock true
        val serverAddress = serverWithAddressAndUser.address ?: return@withLock true
        val user = serverWithAddressAndUser.user

        active.switchTo(
            ActiveServer(
                type = serverWithAddressAndUser.server.type,
                serverId = serverWithAddressAndUser.server.id,
                baseUrl = serverAddress.address,
                accessToken = user?.accessToken,
                userId = user?.id,
            ),
        )
        true
    }

    override suspend fun addServer(address: String): Server {
        // Check if address is not blank
        if (address.isBlank()) {
            throw ExceptionUiText(
                UiText.StringResource(SetupR.string.add_server_error_empty_address),
            )
        }

        val (type, resolved) =
            try {
                connectors.resolve(address)
            } catch (e: ServerConnectException) {
                throw e.toUiTextException()
            }
        return saveServerInDatabase(type, resolved)
    }

    private fun ServerConnectException.toUiTextException(): Exception =
        when {
            issues.isEmpty() ->
                ExceptionUiText(UiText.StringResource(SetupR.string.add_server_error_not_found))
            issues.singleOrNull()?.kind == ServerIssue.Kind.NO_ID ->
                ExceptionUiText(UiText.StringResource(SetupR.string.add_server_error_no_id))
            else -> ExceptionUiTexts(createIssuesString(issues))
        }

    /**
     * CE (#984, #1364): taken by every write of a server's current address or current user together
     * with the client's, so that Room and the client end on the same one when two of them meet.
     */
    private val selection = Mutex()

    private suspend fun saveServerInDatabase(type: ServerType, resolved: ResolvedServer): Server {
        // CE (#1359): added again while it is being removed, the server is added after that.
        _removals.first { resolved.info.id !in it.running }
        return selection.withLock { saveServerInDatabaseLocked(type, resolved) }
    }

    private suspend fun saveServerInDatabaseLocked(
        type: ServerType,
        resolved: ResolvedServer,
    ): Server {
        val serverId = resolved.info.id
        val serverName = resolved.info.name

        Timber.d("Connecting to server: $serverName")

        val serverInDatabase = storedServers.server(serverId)
        // CE (#425): a server that was saved before keeps its signed-in user, so the client keeps
        // that user's token. Clearing it signed the app out until a restart. CE (#984): read before
        // the address is written, so no read separates that write from the switch below.
        val currentUser = serverInDatabase?.let { storedUsers.currentUser(it.id) }

        // Check if server is already in the database
        // If so only add a new address to that server if it's different
        val server =
            if (serverInDatabase != null) {
                val addresses = storedServers.serverWithAddresses(serverInDatabase.id).addresses
                // If address is not in database, add it
                val serverAddress =
                    addresses.firstOrNull { it.address == resolved.address }
                        ?: ServerAddress(
                                id = ServerAddressId.random(),
                                serverId = serverInDatabase.id,
                                address = resolved.address,
                            )
                            .also { serverAddresses.insertAddress(it) }
                // CE (#984): the client goes to this address below, so it becomes the server's
                // current address in Room too. Left as it was, the copy of the session in
                // preferences kept the old address, and a restart went back to it. #988: only that
                // column, so a write to the row since the read above (a sign-out) is kept.
                if (serverInDatabase.currentServerAddressId == serverAddress.id) {
                    serverInDatabase
                } else {
                    storedServers.setCurrentAddress(serverInDatabase.id, serverAddress.id)
                    serverInDatabase.copy(currentServerAddressId = serverAddress.id)
                }
            } else {
                val serverAddress =
                    ServerAddress(
                        id = ServerAddressId.random(),
                        serverId = serverId,
                        address = resolved.address,
                    )

                val server =
                    Server(
                        id = serverId,
                        name = serverName,
                        currentServerAddressId = serverAddress.id,
                        currentUserId = null,
                        type = type.value,
                    )

                storedServers.insertServer(server)
                serverAddresses.insertAddress(serverAddress)
                server
            }

        // CE (#770): a server saved before keeps the type it was saved with.
        active.switchTo(
            ActiveServer(
                type = server.type,
                serverId = server.id,
                baseUrl = resolved.address,
                accessToken = currentUser?.accessToken,
                userId = currentUser?.id,
            ),
        )

        return server
    }

    /**
     * Create a presentable string of issues with a server
     *
     * @param issues The issues of the server
     * @return A presentable string of issues separated with \n
     */
    private fun createIssuesString(issues: List<ServerIssue>): Collection<UiText> {
        return issues.map {
            when (it.kind) {
                ServerIssue.Kind.OUTDATED_VERSION -> {
                    UiText.StringResource(SetupR.string.add_server_error_outdated, it.detail ?: "")
                }
                ServerIssue.Kind.NOT_THIS_SERVER_TYPE -> {
                    UiText.StringResource(
                        SetupR.string.add_server_error_not_jellyfin,
                        it.detail ?: "",
                    )
                }
                ServerIssue.Kind.UNSUPPORTED_VERSION -> {
                    UiText.StringResource(SetupR.string.add_server_error_version, it.detail ?: "")
                }
                ServerIssue.Kind.SLOW_RESPONSE -> {
                    UiText.StringResource(SetupR.string.add_server_error_slow, it.detail ?: "")
                }
                ServerIssue.Kind.NO_ID,
                ServerIssue.Kind.UNKNOWN -> {
                    UiText.StringResource(CoreR.string.unknown_error)
                }
            }
        }
    }

    override suspend fun loadDisclaimer(): String? =
        withContext(Dispatchers.IO) { clientConnector().loginDisclaimer(clientAddress()) }

    override suspend fun login(username: String, password: String): Boolean =
        signIn { connector, address ->
            connector.login(address, username, password)
        }

    override suspend fun loginWithSecret(secret: String): Boolean = signIn { connector, address ->
        connector.loginWithQuickConnect(address, secret)
    }

    /**
     * CE (#1364): counts the users put on by [signIn] and [setCurrentUser], under [selection]. A
     * login compares it with the count from before its request, so it knows that another user came
     * first.
     */
    @Volatile private var signIns = 0L

    /**
     * CE (#1364): logs in with [authenticate] and makes that user the current one. The first login
     * to be saved wins: false, and the user in use stays, when another user or server was put on
     * while the server was still answering this login.
     *
     * The request goes on when the caller is cancelled. Its answer holds a token that is valid on
     * the server, and only with that answer can the app end it.
     */
    private suspend fun signIn(
        authenticate: suspend (ServerConnector, String) -> AuthenticatedUser,
    ): Boolean =
        withContext(Dispatchers.IO) {
            val caller = currentCoroutineContext()
            val signInsBefore = signIns
            val serverChangesBefore = active.serverChanges.value
            val server = active.value
            val connector = connectors.ofStoredType(server.type)
            val address = checkNotNull(server.baseUrl) { "No server is set" }

            refuseOtherServer(connector, address, server.serverId)

            withContext(NonCancellable) {
                val authenticated = authenticate(connector, address)
                // CE (#1360): the check could not tell, or the server changed since. A user of a
                // server that is not saved cannot be stored.
                if (server.serverId != null && authenticated.serverId != server.serverId) {
                    endUnusedSession(connector, address, authenticated.accessToken)
                    throw ServerException.OtherServer(address)
                }
                val first = selection.withLock {
                    val first =
                        caller.isActive &&
                            signIns == signInsBefore &&
                            active.serverChanges.value == serverChangesBefore
                    if (first) saveAuthenticationResult(authenticated)
                    first
                }
                // Not under the lock: this asks the server.
                if (!first) settleLostLogin(connector, address, server.serverId, authenticated)
                first
            }
        }

    /**
     * CE (#1360): throws when the id of another server than the saved [serverId] is read at
     * [address]; the login then sends nothing there. The question carries no token.
     *
     * Only an id that was read refuses the login. When it is not known who is there (a slow server,
     * a redirect, an error), the login goes ahead with its own timeouts and errors, so another
     * server can still get the password or secret. [signIn] compares the id in its answer and then
     * ends the new session, best effort.
     */
    private suspend fun refuseOtherServer(
        connector: ServerConnector,
        address: String,
        serverId: ServerId?,
    ) {
        if (serverId == null) return
        if (connector.answersAt(address, serverId) == false) {
            throw ServerException.OtherServer(address)
        }
    }

    /**
     * CE (#1364): what happens to the token of a login that is not used. When the user is not saved
     * on this server, it is signed out.
     *
     * Jellyfin keeps one token per user and device and revokes the older one at each login. For a
     * saved user, either this token or the saved one is therefore dead, and the order of the
     * answers does not tell which. The server is asked about this one: valid means the saved one
     * was revoked, so this one replaces it, also on the client when that user is in use. When it is
     * not valid, or the server cannot say, the saved one stays.
     */
    private suspend fun settleLostLogin(
        connector: ServerConnector,
        address: String,
        serverId: ServerId?,
        authenticated: AuthenticatedUser,
    ) {
        val token = authenticated.accessToken
        while (true) {
            val saved = savedUser(authenticated.id, serverId)
            if (saved == null) {
                endUnusedSession(connector, address, token)
                return
            }
            if (!isKnownValid(connector, address, token)) return
            val settled = selection.withLock {
                // The user was removed, or got another token while the server was asked: look
                // again.
                val now = savedUser(authenticated.id, serverId)
                if (now == null || now.accessToken != saved.accessToken) return@withLock false
                storedUsers.setUserToken(now.id, token)
                active.onSameServer {
                    if (it.serverId == serverId && it.userId == now.id) {
                        it.copy(accessToken = token)
                    } else {
                        it
                    }
                }
                true
            }
            if (settled) return
        }
    }

    /** The user [id] saved for [serverId]: copies of one server can share their user ids. */
    private suspend fun savedUser(id: UserId, serverId: ServerId?): User? =
        storedUsers.user(id)?.takeIf { it.serverId == serverId }

    /** False also when the server cannot say. The exception's text could name the token. */
    private suspend fun isKnownValid(
        connector: ServerConnector,
        address: String,
        token: String,
    ): Boolean =
        try {
            connector.isTokenValid(address, token)
        } catch (e: Exception) {
            Timber.w("Checking the token of an unused login failed: ${e::class.simpleName}")
            false
        }

    /**
     * CE (#1364): best effort, as the login it belongs to is already over: a failure here must not
     * reach the login screen. The exception's text is not logged, as it could name the token.
     */
    private suspend fun endUnusedSession(
        connector: ServerConnector,
        address: String,
        accessToken: String,
    ) {
        val ended =
            try {
                connector.endSession(baseUrl = address, accessToken = accessToken)
            } catch (e: Exception) {
                Timber.w("Signing out an unused login failed: ${e::class.simpleName}")
                return
            }
        if (!ended) Timber.w("The server did not sign out an unused login")
    }

    /** Under [selection] and not cancellable, so Room and the client end on the same user. */
    private suspend fun saveAuthenticationResult(authenticated: AuthenticatedUser) {
        val user =
            User(
                id = authenticated.id,
                name = authenticated.name,
                serverId = authenticated.serverId,
                accessToken = authenticated.accessToken,
                primaryImageTag = authenticated.primaryImageTag,
            )

        storedUsers.insertUser(user)
        storedUsers.setCurrentUser(authenticated.serverId, user.id)

        active.onSameServer {
            it.copy(accessToken = authenticated.accessToken, userId = authenticated.id)
        }
        signIns++
    }

    override suspend fun getUsers(serverId: ServerId): List<User> {
        return storedUsers.users(serverId)
    }

    override suspend fun getPublicUsers(serverId: ServerId): List<User> =
        withContext(Dispatchers.IO) {
            clientConnector().publicUsers(clientAddress()).map {
                User(
                    id = it.id,
                    name = it.name,
                    serverId = serverId,
                    primaryImageTag = it.primaryImageTag,
                )
            }
        }

    override suspend fun updateUserImageTag(userId: UserId, tag: String?) {
        storedUsers.setUserImageTag(userId, tag)
    }

    override suspend fun getCurrentUser(): User? {
        val currentServer = getCurrentServer() ?: return null
        return storedUsers.currentUser(currentServer.id)
    }

    /**
     * The user may be the one in use. CE (#1437): the login leaves the app first, which stops a
     * video that still plays, and its token is ended only after that video's last report, or when
     * that takes too long. Leaving the screen does not cut it off.
     */
    override suspend fun deleteUser(userId: UserId) =
        withContext(NonCancellable) {
            // Under the lock, so [setCurrentUser] does not put on a user who is half removed.
            val (user, session) =
                selection.withLock {
                    val user = storedUsers.user(userId) ?: return@withContext
                    // CE (#334): its token will not work any more, so it cannot stay the current
                    // user.
                    val server = storedServers.server(user.serverId)
                    if (server?.currentUserId == userId) {
                        storedUsers.clearCurrentUser(server.id)
                        active.onSameServer {
                            // CE (#1427): a copy of the server can have the same user on.
                            if (it.serverId == server.id && it.userId == userId) {
                                it.copy(accessToken = null, userId = null)
                            } else {
                                it
                            }
                        }
                    }
                    // Read before the wait too: the server itself can be removed meanwhile.
                    val session = sessionOnServer(user)
                    // Before the wait: a login of the same user meanwhile saves a row that stays.
                    storedUsers.deleteUser(userId)
                    user to session
                }
            lastReports.awaitSent { it == AccountKey(user.serverId, userId) }
            session?.end()
        }

    override suspend fun setCurrentUser(userId: UserId): Boolean = selection.withLock {
        // CE (#1364): as a login does, so one that is still out does not replace this user.
        withContext(NonCancellable) {
            val server = getCurrentServer() ?: return@withContext false
            // CE (#1427): not a user of another server, whose token would go to this one.
            val user = savedUser(userId, server.id) ?: return@withContext false
            // Halfway a server switch the client is on the next server already.
            if (active.value.serverId != server.id) return@withContext false
            // #988: only the user column, not the row as read above.
            storedUsers.setCurrentUser(server.id, user.id)

            // Compared again in the write: adding a server does not take this lock.
            var putOn = false
            active.onSameServer {
                putOn = it.serverId == server.id
                if (putOn) it.copy(accessToken = user.accessToken, userId = user.id) else it
            }
            if (!putOn) return@withContext false
            signIns++
            true
        }
    }

    /**
     * Only in Room: cancelling the start lock calls this, and the user's queued downloads go on
     * with the login that is on the client. CE (#1384): `ProfileLock` does not need the client to
     * change, as the profile that is left here was not unlocked.
     */
    override suspend fun clearCurrentUser() {
        val server = getCurrentServer() ?: return
        storedUsers.clearCurrentUser(server.id)
    }

    /**
     * Makes [addressId] the current address of its server. CE (#984): of any saved server, as the
     * Addresses screen opens for each; the client moves there only when that server is the one in
     * use.
     */
    override suspend fun setCurrentAddress(addressId: ServerAddressId) {
        select(addressId, from = null)
    }

    override suspend fun setCurrentAddressIfStill(
        addressId: ServerAddressId,
        from: ActiveServer,
    ): Boolean = select(addressId, from)

    /**
     * Two selections at once (two quick taps, or a tap and the automatic switch of #1167) must not
     * end with Room on one address and the client on the other: each writes both before the next
     * starts, and a selection once begun ends, also when its caller is cancelled (a reachability
     * probe that ran out of time). With [from], only while the server in use is still that one.
     */
    private suspend fun select(addressId: ServerAddressId, from: ActiveServer?): Boolean =
        selection.withLock {
            withContext(NonCancellable) {
                if (from != null && active.value != from) return@withContext false
                val address = serverAddresses.address(addressId)
                val server = storedServers.server(address.serverId) ?: return@withContext false
                // An automatic move, not when the switch was turned off while it looked.
                if (from != null && !server.autoSwitchAddress) return@withContext false
                if (server.currentServerAddressId != address.id) {
                    // #988: only the address column, so a sign-out since the read is kept.
                    storedServers.setCurrentAddress(server.id, address.id)
                }
                // The server on the holder decides, in the same write: never another server's
                // address under this one's token, also while a switch has not reached the
                // preference yet.
                active.onSameServer {
                    if (it.serverId == server.id) it.copy(baseUrl = address.address) else it
                }
                true
            }
        }

    override suspend fun addAddress(serverId: ServerId, address: String): ServerAddress {
        // The connector normalises the input the same way addServer does, so a bare host or a
        // missing scheme resolves to a usable address. It does not touch the client's base URL,
        // and it runs unwatched: this server is not the one in use, so its answers (or silence)
        // must not reach the reachability banner or the return detector.
        // Only accept an address that actually points at the server being edited.
        // CE (#770): the connector of the server's type.
        val connector = connectors.ofStoredType(storedServers.server(serverId)?.type)
        val match =
            connector.findAddress(address, serverId)
                ?: throw AddressRejected(AddressRejected.Reason.NOT_FOUND)

        // CE (#1167): under the lock of the order, so a move never writes an order read before
        // this address was added.
        return selection.withLock {
            val existing = storedServers.serverWithAddresses(serverId).addresses
            if (existing.any { it.address == match }) {
                throw AddressRejected(AddressRejected.Reason.ALREADY_SAVED)
            }

            val serverAddress = ServerAddress(ServerAddressId.random(), serverId, match)
            serverAddresses.insertAddress(serverAddress)
            serverAddress
        }
    }

    override suspend fun getAddresses(serverId: ServerId): List<ServerAddress> {
        return storedServers.serverWithAddresses(serverId).addresses
    }

    override suspend fun moveAddress(serverId: ServerId, addressId: ServerAddressId, up: Boolean) =
        // The order is read and written whole under the lock an added address takes too.
        selection.withLock {
            val ids =
                storedServers.serverWithAddresses(serverId).addresses.map { it.id }.toMutableList()
            val from = ids.indexOf(addressId)
            val to = if (up) from - 1 else from + 1
            if (from < 0 || to !in ids.indices) return@withLock
            ids.add(to, ids.removeAt(from))
            // The whole order is written, so addresses that shared a place get one each.
            serverAddresses.setAddressOrder(serverId, ids)
        }

    override suspend fun getAutoSwitchAddress(serverId: ServerId): Boolean =
        storedServers.server(serverId)?.autoSwitchAddress ?: true

    override suspend fun setAutoSwitchAddress(serverId: ServerId, on: Boolean) =
        // Under the selection lock: an automatic move that waits for it reads the switch after.
        selection.withLock { storedServers.setAutoSwitchAddress(serverId, on) }

    override suspend fun getCurrentAddress(serverId: ServerId): ServerAddress? {
        return serverAddresses.currentAddress(serverId)
    }

    override suspend fun deleteAddress(addressId: ServerAddressId): Boolean =
        // CE (#1167): checked and removed under the selection lock, so an automatic move cannot
        // make the address current between the check and the removal.
        selection.withLock {
            val serverId = serverAddresses.address(addressId).serverId
            if (storedServers.server(serverId)?.currentServerAddressId == addressId) {
                return@withLock false
            }
            serverAddresses.deleteAddress(addressId)
            true
        }
}
