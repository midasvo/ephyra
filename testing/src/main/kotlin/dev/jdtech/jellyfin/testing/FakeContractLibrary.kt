package dev.jdtech.jellyfin.testing

import dev.jdtech.jellyfin.domain.common.model.asString
import dev.jdtech.jellyfin.domain.common.model.toItemId
import dev.jdtech.jellyfin.domain.common.model.toMediaSourceId
import dev.jdtech.jellyfin.domain.common.model.toServerId
import dev.jdtech.jellyfin.domain.common.model.toUserId
import dev.jdtech.jellyfin.domain.server.model.ServerInfo

/**
 * The [ContractLibrary] a [FakeMediaServer] and a [FakeServerConnector] hold unless a test gives
 * them another (#1369), and the items other modules' tests take. An adapter's contract tests do not
 * use it: they make a library with the ids of their server.
 */
object FakeContractLibrary :
    ContractLibrary(
        ids =
            ContractIds(
                user = "00000000-0000-0000-0000-000000000001".toUserId(),
                unknownItem = "00000000-0000-0000-0000-00000000dead".toItemId(),
                item = { n -> "00000000-0000-0000-0000-%012d".format(n).toItemId() },
                source = { it.asString().replace("-", "").toMediaSourceId() },
            ),
        server =
            ServerInfo(
                id = "00000000000000000000000000000002".toServerId(),
                name = "Ephyra Test",
                version = "1.0.0",
                product = "Fake Server",
            ),
    )
