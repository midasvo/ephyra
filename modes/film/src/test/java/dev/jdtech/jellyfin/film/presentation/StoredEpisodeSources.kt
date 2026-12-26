package dev.jdtech.jellyfin.film.presentation

import dev.jdtech.jellyfin.application.catalog.port.StoredItemSources
import dev.jdtech.jellyfin.domain.catalog.model.ItemSource
import dev.jdtech.jellyfin.domain.catalog.model.ItemSourceType
import dev.jdtech.jellyfin.domain.common.model.ItemId
import dev.jdtech.jellyfin.domain.common.model.asString
import dev.jdtech.jellyfin.domain.common.model.toMediaSourceId
import dev.jdtech.jellyfin.testing.fakeProxy
import dev.jdtech.jellyfin.testing.kotlinName
import java.util.concurrent.ConcurrentHashMap

/** The downloads of episodes (#1436). A call to anything else of the store fails the test. */
internal class StoredEpisodeSources {
    val rows = ConcurrentHashMap<ItemId, ItemSource>()

    /** Adds the row of a download of [id], finished unless [partial]. */
    fun add(id: ItemId, partial: Boolean = false) {
        val path = "/downloads/${id.asString()}.mkv"
        rows[id] =
            ItemSource(
                id = id.asString().toMediaSourceId(),
                name = "",
                type = ItemSourceType.LOCAL,
                path = if (partial) "$path.download" else path,
                size = 1L,
                mediaStreams = emptyList(),
            )
    }

    val port =
        fakeProxy(
            StoredItemSources::class.java.classLoader,
            arrayOf(StoredItemSources::class.java),
        ) { _, method, args ->
            when (method.kotlinName) {
                "localSourcesOfServer" -> {
                    val asked = args!![0] as Collection<*>
                    rows.filterKeys { it in asked }.mapValues { listOf(it.value) }
                }
                else -> throw NotImplementedError("StoredItemSources.${method.kotlinName}")
            }
        }
            as StoredItemSources
}
