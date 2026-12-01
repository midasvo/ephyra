package dev.jdtech.jellyfin.utils

import dev.jdtech.jellyfin.models.ItemImages
import dev.jdtech.jellyfin.models.Movie
import dev.jdtech.jellyfin.models.asString
import dev.jdtech.jellyfin.models.toItemId
import dev.jdtech.jellyfin.models.toMediaSourceId
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import org.junit.Test

/** CE (#1068): where a downloaded movie, home video or music video is written. */
class DownloadPathTest {
    private val source = "0f0e0d0c0b0a09080706050403020100".toMediaSourceId()

    @Test
    fun `two items with the same name and no year get their own folder`() {
        val first = movie("00000000000000000000000000000001", "Clip", year = null)
        val second = movie("00000000000000000000000000000002", "Clip", year = null)

        assertNotEquals(
            buildDownloadPath(first, source, "mp4"),
            buildDownloadPath(second, source, "mp4"),
        )
    }

    @Test
    fun `the folder keeps the readable name, the file has no id`() {
        val item = movie("00000000000000000000000000000003", "Big: Movie?", year = 2024)

        assertEquals(
            "Big Movie (2024) [${item.id.asString()}]/Big Movie (2024).mkv",
            buildDownloadPath(item, source, "mkv"),
        )
    }

    @Test
    fun `a very long title still gives names that fit in 255 bytes`() {
        val item = movie("00000000000000000000000000000004", "Ä".repeat(300), year = 2024)

        val (folder, file) = buildDownloadPath(item, source, "mkv").split("/")

        assertTrue(folder.toByteArray(Charsets.UTF_8).size <= 255, folder)
        assertTrue("$file.download".toByteArray(Charsets.UTF_8).size <= 255, file)
        assertTrue(folder.endsWith("(2024) [${item.id.asString()}]"))
    }

    @Test
    fun `a title is never cut in the middle of a character`() {
        assertEquals("ab", "abÄ".takeUtf8Bytes(3))
        assertEquals("abÄ", "abÄ".takeUtf8Bytes(4))
        assertEquals("a", "a😀".takeUtf8Bytes(4))
    }

    private fun movie(id: String, name: String, year: Int?) =
        Movie(
            id = id.toItemId(),
            name = name,
            originalTitle = null,
            overview = "",
            sources = emptyList(),
            played = false,
            favorite = false,
            canPlay = true,
            canDownload = true,
            runtimeTicks = 0L,
            playbackPositionTicks = 0L,
            premiereDate = null,
            people = emptyList(),
            genres = emptyList(),
            communityRating = null,
            officialRating = null,
            status = "",
            productionYear = year,
            endDate = null,
            trailer = null,
            images = ItemImages(),
            chapters = emptyList(),
            trickplayInfo = null,
        )
}
