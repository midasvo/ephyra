package dev.jdtech.jellyfin.testing

import dev.jdtech.jellyfin.domain.common.model.asString
import dev.jdtech.jellyfin.domain.common.model.toItemId
import dev.jdtech.jellyfin.domain.common.model.toMediaSourceId
import dev.jdtech.jellyfin.domain.common.model.toServerId
import dev.jdtech.jellyfin.domain.common.model.toUserId
import dev.jdtech.jellyfin.domain.server.model.ServerCapabilities
import dev.jdtech.jellyfin.domain.server.model.ServerException
import dev.jdtech.jellyfin.domain.server.model.ServerInfo
import dev.jdtech.jellyfin.domain.server.model.UserPermissions
import dev.jdtech.jellyfin.domain.server.port.MediaServer
import dev.jdtech.jellyfin.domain.server.port.ServerConnector

// #771: the fake passes every suite, as the Jellyfin adapter does (`Jellyfin*ContractTest` in
// server/jellyfin). The suites are what keep the fake honest. The `WithoutFeatures` classes are a
// server type without the optional features: the capability-gated calls give nothing. The
// `WithShortIds` classes are a server type with every feature. Both have ids that are no GUIDs
// (#1369), so a test that needs a GUID fails here, with the features on or off.

/** The fakes the suites ask for, for a server with [library] and [capabilities]. */
private fun fakes(library: ContractLibrary, capabilities: ServerCapabilities) =
    object {
        fun server(): MediaServer = FakeMediaServer(library, capabilities)

        fun failing(): MediaServer =
            FakeMediaServer(library, capabilities).apply {
                failWith(ServerException.HttpStatus(500))
            }

        // A refused connection, as an adapter reports it (see `isUnanswered`).
        fun unreachable(): MediaServer =
            FakeMediaServer(library, capabilities).apply {
                failWith(ServerException.Timeout())
            }

        fun stalling(): MediaServer = FakeMediaServer(library, capabilities).apply { stall() }
    }

class FakeMediaServerItemContractTest : ItemContract() {
    override val library = FakeContractLibrary
    private val fakes = fakes(library, ServerCapabilities.ALL)

    override fun server() = fakes.server()

    override fun failingServer() = fakes.failing()

    override fun unreachableServer() = fakes.unreachable()

    override fun stallingServer() = fakes.stalling()
}

class FakeMediaServerItemWithoutFeaturesContractTest : ItemContract() {
    override val library = OtherServerLibrary
    private val fakes = fakes(library, NONE)

    override fun server() = fakes.server()

    override fun failingServer() = fakes.failing()

    override fun unreachableServer() = fakes.unreachable()

    override fun stallingServer() = fakes.stalling()
}

class FakeMediaServerItemWithShortIdsContractTest : ItemContract() {
    override val library = OtherServerLibrary
    private val fakes = fakes(library, ServerCapabilities.ALL)

    override fun server() = fakes.server()

    override fun failingServer() = fakes.failing()

    override fun unreachableServer() = fakes.unreachable()

    override fun stallingServer() = fakes.stalling()
}

class FakeMediaServerItemListContractTest : ItemListContract() {
    override val library = FakeContractLibrary
    private val fakes = fakes(library, ServerCapabilities.ALL)

    override fun server() = fakes.server()

    override fun failingServer() = fakes.failing()

    override fun unreachableServer() = fakes.unreachable()

    override fun stallingServer() = fakes.stalling()
}

class FakeMediaServerItemListWithoutFeaturesContractTest : ItemListContract() {
    override val library = OtherServerLibrary
    private val fakes = fakes(library, NONE)

    override fun server() = fakes.server()

    override fun failingServer() = fakes.failing()

    override fun unreachableServer() = fakes.unreachable()

    override fun stallingServer() = fakes.stalling()
}

class FakeMediaServerItemListWithShortIdsContractTest : ItemListContract() {
    override val library = OtherServerLibrary
    private val fakes = fakes(library, ServerCapabilities.ALL)

    override fun server() = fakes.server()

    override fun failingServer() = fakes.failing()

    override fun unreachableServer() = fakes.unreachable()

    override fun stallingServer() = fakes.stalling()
}

class FakeMediaServerItemExtrasContractTest : ItemExtrasContract() {
    override val library = FakeContractLibrary
    private val fakes = fakes(library, ServerCapabilities.ALL)

    override fun server() = fakes.server()

    override fun failingServer() = fakes.failing()

    override fun unreachableServer() = fakes.unreachable()

    override fun stallingServer() = fakes.stalling()
}

class FakeMediaServerItemExtrasWithoutFeaturesContractTest : ItemExtrasContract() {
    override val library = OtherServerLibrary
    private val fakes = fakes(library, NONE)

    override fun server() = fakes.server()

    override fun failingServer() = fakes.failing()

    override fun unreachableServer() = fakes.unreachable()

    override fun stallingServer() = fakes.stalling()
}

class FakeMediaServerItemExtrasWithShortIdsContractTest : ItemExtrasContract() {
    override val library = OtherServerLibrary
    private val fakes = fakes(library, ServerCapabilities.ALL)

    override fun server() = fakes.server()

    override fun failingServer() = fakes.failing()

    override fun unreachableServer() = fakes.unreachable()

    override fun stallingServer() = fakes.stalling()
}

class FakeMediaServerServerInfoContractTest : ServerInfoContract() {
    override val library = FakeContractLibrary
    private val fakes = fakes(library, ServerCapabilities.ALL)

    override fun server() = fakes.server()

    override fun failingServer() = fakes.failing()

    override fun unreachableServer() = fakes.unreachable()

    override fun stallingServer() = fakes.stalling()
}

class FakeMediaServerServerInfoWithoutFeaturesContractTest : ServerInfoContract() {
    override val library = OtherServerLibrary
    private val fakes = fakes(library, NONE)

    override fun server() = fakes.server()

    override fun failingServer() = fakes.failing()

    override fun unreachableServer() = fakes.unreachable()

    override fun stallingServer() = fakes.stalling()
}

class FakeMediaServerServerInfoWithShortIdsContractTest : ServerInfoContract() {
    override val library = OtherServerLibrary
    private val fakes = fakes(library, ServerCapabilities.ALL)

    override fun server() = fakes.server()

    override fun failingServer() = fakes.failing()

    override fun unreachableServer() = fakes.unreachable()

    override fun stallingServer() = fakes.stalling()
}

class FakeMediaServerImageContractTest : ImageContract() {
    override val library = FakeContractLibrary
    private val fakes = fakes(library, ServerCapabilities.ALL)

    override fun server() = fakes.server()

    override fun failingServer() = fakes.failing()

    override fun unreachableServer() = fakes.unreachable()

    override fun stallingServer() = fakes.stalling()
}

class FakeMediaServerImageWithoutFeaturesContractTest : ImageContract() {
    override val library = OtherServerLibrary
    private val fakes = fakes(library, NONE)

    override fun server() = fakes.server()

    override fun failingServer() = fakes.failing()

    override fun unreachableServer() = fakes.unreachable()

    override fun stallingServer() = fakes.stalling()
}

class FakeMediaServerImageWithShortIdsContractTest : ImageContract() {
    override val library = OtherServerLibrary
    private val fakes = fakes(library, ServerCapabilities.ALL)

    override fun server() = fakes.server()

    override fun failingServer() = fakes.failing()

    override fun unreachableServer() = fakes.unreachable()

    override fun stallingServer() = fakes.stalling()
}

class FakeMediaServerUserDataContractTest : UserDataContract() {
    override val library = FakeContractLibrary
    private val fakes = fakes(library, ServerCapabilities.ALL)

    override fun server() = fakes.server()

    override fun failingServer() = fakes.failing()

    override fun unreachableServer() = fakes.unreachable()

    override fun stallingServer() = fakes.stalling()
}

class FakeMediaServerUserDataWithoutFeaturesContractTest : UserDataContract() {
    override val library = OtherServerLibrary
    private val fakes = fakes(library, NONE)

    override fun server() = fakes.server()

    override fun failingServer() = fakes.failing()

    override fun unreachableServer() = fakes.unreachable()

    override fun stallingServer() = fakes.stalling()
}

class FakeMediaServerUserDataWithShortIdsContractTest : UserDataContract() {
    override val library = OtherServerLibrary
    private val fakes = fakes(library, ServerCapabilities.ALL)

    override fun server() = fakes.server()

    override fun failingServer() = fakes.failing()

    override fun unreachableServer() = fakes.unreachable()

    override fun stallingServer() = fakes.stalling()
}

class FakeMediaServerPlaybackContractTest : PlaybackContract() {
    override val library = FakeContractLibrary
    private val fakes = fakes(library, ServerCapabilities.ALL)

    override fun server() = fakes.server()

    override fun failingServer() = fakes.failing()

    override fun unreachableServer() = fakes.unreachable()

    override fun stallingServer() = fakes.stalling()
}

class FakeMediaServerPlaybackWithoutFeaturesContractTest : PlaybackContract() {
    override val library = OtherServerLibrary
    private val fakes = fakes(library, NONE)

    override fun server() = fakes.server()

    override fun failingServer() = fakes.failing()

    override fun unreachableServer() = fakes.unreachable()

    override fun stallingServer() = fakes.stalling()
}

class FakeMediaServerPlaybackWithShortIdsContractTest : PlaybackContract() {
    override val library = OtherServerLibrary
    private val fakes = fakes(library, ServerCapabilities.ALL)

    override fun server() = fakes.server()

    override fun failingServer() = fakes.failing()

    override fun unreachableServer() = fakes.unreachable()

    override fun stallingServer() = fakes.stalling()
}

class FakeMediaServerAdministrationContractTest : AdministrationContract() {
    override val library = FakeContractLibrary
    private val fakes = fakes(library, ServerCapabilities.ALL)

    override fun server() = fakes.server()

    override fun ordinaryUsersServer() = ordinary(fakes.server())

    override fun failingServer() = fakes.failing()

    override fun unreachableServer() = fakes.unreachable()

    override fun stallingServer() = fakes.stalling()
}

class FakeMediaServerAdministrationWithoutFeaturesContractTest : AdministrationContract() {
    override val library = OtherServerLibrary
    private val fakes = fakes(library, NONE)

    override fun server() = fakes.server()

    override fun ordinaryUsersServer() = ordinary(fakes.server())

    override fun failingServer() = fakes.failing()

    override fun unreachableServer() = fakes.unreachable()

    override fun stallingServer() = fakes.stalling()
}

class FakeMediaServerAdministrationWithShortIdsContractTest : AdministrationContract() {
    override val library = OtherServerLibrary
    private val fakes = fakes(library, ServerCapabilities.ALL)

    override fun server() = fakes.server()

    override fun ordinaryUsersServer() = ordinary(fakes.server())

    override fun failingServer() = fakes.failing()

    override fun unreachableServer() = fakes.unreachable()

    override fun stallingServer() = fakes.stalling()
}

private fun ordinary(server: MediaServer) =
    (server as FakeMediaServer).apply { userPermissions = UserPermissions.NONE }

class FakeServerConnectorContractTest : ServerConnectorContract() {
    override val library = FakeContractLibrary

    override fun connector(): ServerConnector =
        FakeServerConnector(library, failingAddresses = setOf(FAILING_ADDRESS))

    override val address = library.address
    override val failingAddress = FAILING_ADDRESS
    override val unreachableAddress = "http://nothing.here"
}

class FakeServerConnectorWithoutFeaturesContractTest : ServerConnectorContract() {
    override val library = OtherServerLibrary

    override fun connector(): ServerConnector =
        FakeServerConnector(library, NONE, failingAddresses = setOf(FAILING_ADDRESS))

    override val address = library.address
    override val failingAddress = FAILING_ADDRESS
    override val unreachableAddress = "http://nothing.here"
}

class FakeServerConnectorWithShortIdsContractTest : ServerConnectorContract() {
    override val library = OtherServerLibrary

    override fun connector(): ServerConnector =
        FakeServerConnector(library, failingAddresses = setOf(FAILING_ADDRESS))

    override val address = library.address
    override val failingAddress = FAILING_ADDRESS
    override val unreachableAddress = "http://nothing.here"
}

private const val FAILING_ADDRESS = "http://failing.server"

/** The library of a server type whose ids are short numbers, with a login that has a password. */
object OtherServerLibrary :
    ContractLibrary(
        ids =
            ContractIds(
                user = "user-1".toUserId(),
                unknownItem = "999999".toItemId(),
                item = { n -> "$n".toItemId() },
                source = { "source_${it.asString()}".toMediaSourceId() },
            ),
        server =
            ServerInfo(
                id = "other-server".toServerId(),
                name = "Other Server",
                version = "4.0",
                product = "Other Product",
            ),
        userName = "somebody",
        password = "secret",
    )

private val NONE =
    ServerCapabilities(
        quickConnect = false,
        publicUsers = false,
        loginDisclaimer = false,
        mediaSegments = false,
        trickplay = false,
        themeSongs = false,
        similarItems = false,
        extras = false,
        itemCollections = false,
        serverResumeThresholds = false,
        autoPlayNextSetting = false,
        sessionSocket = false,
        cappedDownloadTranscode = false,
        administration = false,
    )
