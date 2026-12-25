package dev.jdtech.jellyfin.testing

import dev.jdtech.jellyfin.domain.common.model.ItemId
import dev.jdtech.jellyfin.domain.common.model.MediaSourceId
import dev.jdtech.jellyfin.domain.common.model.UserId

/**
 * The ids of a [ContractLibrary], in the form of one server type (#1369). The suites only compare
 * them.
 */
class ContractIds(
    val user: UserId,
    /** An id no item of the server has, in the form of one it could have. */
    val unknownItem: ItemId,
    /** The id of the library's item with this number; no two numbers give the same id. */
    val item: (n: Int) -> ItemId,
    /** The id of the source an item has by itself: its only one, or its first version. */
    val source: (ItemId) -> MediaSourceId,
)
