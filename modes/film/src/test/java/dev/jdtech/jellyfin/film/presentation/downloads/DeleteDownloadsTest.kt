package dev.jdtech.jellyfin.film.presentation.downloads

import dev.jdtech.jellyfin.application.downloads.port.DownloadDeleter
import dev.jdtech.jellyfin.application.downloads.port.DownloadQueuePort
import dev.jdtech.jellyfin.core.presentation.dummy.dummyEpisode
import dev.jdtech.jellyfin.domain.catalog.model.Item
import dev.jdtech.jellyfin.domain.catalog.model.ItemSource
import dev.jdtech.jellyfin.domain.catalog.model.ItemSourceType
import dev.jdtech.jellyfin.domain.common.model.ItemId
import dev.jdtech.jellyfin.domain.common.model.toItemId
import dev.jdtech.jellyfin.domain.common.model.toMediaSourceId
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test

/** CE (#1359): the delete the season, show and Downloads pages share. */
class DeleteDownloadsTest {
    private val deleted = mutableListOf<ItemId>()
    private val removed = mutableListOf<ItemId>()
    private val deleter =
        object : DownloadDeleter {
            override suspend fun deleteItem(item: Item) {
                deleted += item.id
            }
        }
    private val queue =
        object : DownloadQueuePort by DownloadQueuePort.None {
            override fun remove(id: ItemId) {
                removed += id
            }
        }

    private fun version(id: String, type: ItemSourceType) =
        ItemSource(id.toMediaSourceId(), id, type, "/$id.mkv", 1L, emptyList())

    private fun episode(number: Int, vararg sources: ItemSource) =
        dummyEpisode.copy(
            id = "00000000-0000-0000-0000-00000000000$number".toItemId(),
            sources = sources.toList(),
        )

    @Test
    fun `an episode is deleted once whatever its versions, one that is not stored is not`() =
        runBlocking {
            val twoVersions =
                episode(1, version("a", ItemSourceType.LOCAL), version("b", ItemSourceType.LOCAL))
            val onServer = episode(2, version("c", ItemSourceType.REMOTE))
            val both =
                episode(3, version("d", ItemSourceType.REMOTE), version("d", ItemSourceType.LOCAL))

            deleter.deleteDownloads(listOf(twoVersions, onServer, both), queue)

            assertEquals(listOf(twoVersions.id, both.id), deleted)
            // Also what only waits in the queue.
            assertEquals(listOf(twoVersions.id, onServer.id, both.id), removed)
        }

    @Test
    fun `the dialog counts the episodes with a copy here and the bytes of all their versions`() {
        val twoVersions =
            episode(1, version("a", ItemSourceType.LOCAL), version("b", ItemSourceType.LOCAL))
        val onServer = episode(2, version("c", ItemSourceType.REMOTE))
        val both =
            episode(3, version("d", ItemSourceType.REMOTE), version("e", ItemSourceType.LOCAL))
        val sizes = mapOf("/a.mkv" to 100L, "/b.mkv" to 20L, "/d.mkv" to 999L, "/e.mkv" to 3L)

        val toDelete = downloadsToDelete(listOf(twoVersions, onServer, both)) { sizes[it] ?: 0L }

        assertEquals(DownloadsToDelete(count = 2, bytes = 123L), toDelete)
    }

    @Test
    fun `a file two rows share counts once`() {
        val shared =
            ItemSource("x".toMediaSourceId(), "x", ItemSourceType.LOCAL, "/a.mkv", 1L, emptyList())
        val twoRows = episode(1, version("a", ItemSourceType.LOCAL), shared)

        assertEquals(
            DownloadsToDelete(count = 1, bytes = 100L),
            downloadsToDelete(listOf(twoRows)) { 100L },
        )
    }

    @Test
    fun `a file that is gone counts as nothing`() {
        val stored = episode(1, version("a", ItemSourceType.LOCAL))

        assertEquals(DownloadsToDelete(count = 1, bytes = 0L), downloadsToDelete(listOf(stored)))
    }
}
