package dev.jdtech.jellyfin.server.jellyfin.contract

import dev.jdtech.jellyfin.domain.common.model.asString
import dev.jdtech.jellyfin.domain.common.model.toItemId
import dev.jdtech.jellyfin.domain.common.model.toMediaSourceId
import dev.jdtech.jellyfin.domain.common.model.toServerId
import dev.jdtech.jellyfin.domain.common.model.toUserId
import dev.jdtech.jellyfin.domain.server.model.ServerInfo
import dev.jdtech.jellyfin.testing.ContractIds
import dev.jdtech.jellyfin.testing.ContractLibrary

/**
 * The [ContractLibrary] as a Jellyfin server presents it (#1369): its ids are GUIDs, and the first
 * source of an item has the item's id without dashes.
 *
 * The ids are fixed: the recordings carry these instead of the test server's, and a live run
 * translates between the two ([LiveServer]). They start with twelve zeros, the mark of a fake id in
 * the recordings ([LiveServer.FAKE_PREFIX]). The test server's `contract` user has no password.
 */
object JellyfinContractLibrary :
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
                version = "12.4.0",
                product = "Jellyfin Server",
            ),
        userName = "contract",
        password = "",
    )
