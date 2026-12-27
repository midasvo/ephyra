package dev.jdtech.jellyfin.application.downloads.service

import dev.jdtech.jellyfin.application.downloads.port.StoredSource
import dev.jdtech.jellyfin.domain.catalog.model.ItemSourceType
import dev.jdtech.jellyfin.domain.common.model.toItemId
import dev.jdtech.jellyfin.domain.common.model.toMediaSourceId
import kotlin.test.assertEquals
import org.junit.jupiter.api.Test

/** CE (#1109, #1304, #1340): what a start does with the partial downloads its item has. */
class PartialDownloadsTest {
    private fun partial(name: String, downloadId: Long, file: String = name) =
        StoredSource(
            id = name.toMediaSourceId(),
            itemId = "movie".toItemId(),
            name = name,
            type = ItemSourceType.LOCAL,
            path = "/d/$file.mkv.download",
            downloadId = downloadId,
        )

    private val large = partial("720p", 1L)
    private val small = partial("360p", 2L)

    private fun List<StoredSource>.start(resume: Long?, version: StoredSource?, cap: Int? = null) =
        partialFor(resume, version?.id, cap, like = null)

    @Test
    fun `a start that names its partial goes on with it, whatever else it carries`() {
        assertEquals(PartialForStart(small), listOf(large, small).start(2L, small))
        assertEquals(PartialForStart(small), listOf(large, small).start(2L, null, cap = 1))
    }

    @Test
    fun `a new request goes on with the partial it asks for, and replaces any other`() {
        assertEquals(PartialForStart(large), listOf(large).start(null, large))
        assertEquals(PartialForStart(large), listOf(large).start(null, null))
        assertEquals(PartialForStart(replace = listOf(large)), listOf(large).start(null, small))
        assertEquals(
            PartialForStart(replace = listOf(large)),
            listOf(large).start(null, null, cap = 1),
        )
    }

    @Test
    fun `a start whose own partial is gone leaves the partial of another version alone`() {
        assertEquals(PartialForStart(), listOf(large).start(2L, small))
        // Without a version it takes any, as before.
        assertEquals(PartialForStart(large), listOf(large).start(2L, null))
        assertEquals(PartialForStart(), emptyList<StoredSource>().start(2L, small))
    }

    @Test
    fun `two rows that share one file go on as the first, also when each names its version`() {
        val first = partial("720p", 1L, file = "movie")
        val second = partial("360p", 2L, file = "movie")

        assertEquals(PartialForStart(first), listOf(first, second).start(1L, first))
        assertEquals(PartialForStart(first), listOf(first, second).start(2L, second))
    }

    @Test
    fun `a new request replaces every partial in the file, and the one of its version`() {
        val first = partial("720p", 1L, file = "movie")
        val second = partial("360p", 2L, file = "movie")

        assertEquals(
            PartialForStart(replace = listOf(first, second)),
            listOf(first, second).start(null, null, cap = 1),
        )
        assertEquals(
            PartialForStart(replace = listOf(large, small)),
            listOf(large, small).start(null, small, cap = 1),
        )
        // One in a file of its own that nobody asks for stays.
        assertEquals(
            PartialForStart(replace = listOf(large)),
            listOf(large, small).start(null, null, cap = 1),
        )
    }
}
