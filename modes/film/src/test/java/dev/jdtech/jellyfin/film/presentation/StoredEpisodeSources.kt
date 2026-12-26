package dev.jdtech.jellyfin.film.presentation

import dev.jdtech.jellyfin.application.downloads.port.DownloadSources
import dev.jdtech.jellyfin.application.downloads.port.StoredSource
import dev.jdtech.jellyfin.domain.catalog.model.ItemSourceType
import dev.jdtech.jellyfin.domain.common.model.ItemId
import dev.jdtech.jellyfin.domain.common.model.asString
import dev.jdtech.jellyfin.domain.common.model.toMediaSourceId
import dev.jdtech.jellyfin.testing.fakeProxy
import dev.jdtech.jellyfin.testing.kotlinName
import java.util.concurrent.CopyOnWriteArrayList

/** The rows of a series' downloads (#1436). A call to anything else of the store fails the test. */
internal class StoredEpisodeSources {
    val rows = CopyOnWriteArrayList<StoredSource>()

    /** Adds the row of a download of [id], finished unless [partial]. */
    fun add(id: ItemId, partial: Boolean = false) {
        val path = "/downloads/${id.asString()}.mkv"
        rows +=
            StoredSource(
                id = id.asString().toMediaSourceId(),
                itemId = id,
                name = "",
                type = ItemSourceType.LOCAL,
                path = if (partial) "$path.download" else path,
            )
    }

    val port =
        fakeProxy(DownloadSources::class.java.classLoader, arrayOf(DownloadSources::class.java)) {
            _,
            method,
            _ ->
            when (method.kotlinName) {
                "sourcesOfSeries" -> rows.toList()
                else -> throw NotImplementedError("DownloadSources.${method.kotlinName}")
            }
        }
            as DownloadSources
}
