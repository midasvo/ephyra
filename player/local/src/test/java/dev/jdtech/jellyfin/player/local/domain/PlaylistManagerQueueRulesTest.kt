package dev.jdtech.jellyfin.player.local.domain

import dev.jdtech.jellyfin.models.Episode
import dev.jdtech.jellyfin.models.ItemId
import dev.jdtech.jellyfin.models.ItemImages
import dev.jdtech.jellyfin.models.ItemKind
import dev.jdtech.jellyfin.models.ItemSource
import dev.jdtech.jellyfin.models.ItemSourceType
import dev.jdtech.jellyfin.models.Movie
import dev.jdtech.jellyfin.models.Season
import dev.jdtech.jellyfin.models.toItemId
import dev.jdtech.jellyfin.models.toMediaSourceId
import dev.jdtech.jellyfin.repository.ItemCatalog
import dev.jdtech.jellyfin.repository.PlaybackMedia
import dev.jdtech.jellyfin.repository.SeriesTrackPreferences
import dev.jdtech.jellyfin.testing.FakeRoles
import dev.jdtech.jellyfin.testing.asItemIdOrNull
import dev.jdtech.jellyfin.testing.kotlinName
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test

/**
 * #970 (step 17): the rules of the queue that no other test held before it moved to `application`:
 * which items are handed out and when again, a jump, an item that is not queued, a failed episode
 * list, where an item starts, and how a series without next up or a kind without a queue starts.
 */
class PlaylistManagerQueueRulesTest {
    private val seriesId = UUID.randomUUID().toString().toItemId()
    private val season1 = season(1)
    private val season2 = season(2)
    private val first = episode(season1, 1)
    private val second = episode(season1, 2)
    private val third = episode(season1, 3)
    private val nextSeason = episode(season2, 1)
    private val movie = movie()
    private val calls = mutableListOf<String>()

    private var seasons = listOf(season1)
    private var nextUp = emptyList<Episode>()
    private var episodeListFailures = 0
    private val sourceFailures = mutableMapOf<ItemId, Int>()

    @Test
    fun `a movie has no previous or next item`() = runBlocking {
        val manager = manager()
        manager.getInitialItem(movie.id, ItemKind.MOVIE)

        assertNull(manager.getNextPlayerItem())
        assertNull(manager.getPreviousPlayerItem())
        assertEquals(emptyList(), manager.upcomingItems())
    }

    @Test
    fun `the first episode has no previous item`() = runBlocking {
        val manager = manager()
        manager.getInitialItem(first.id, ItemKind.EPISODE)

        assertNull(manager.getPreviousPlayerItem())
    }

    @Test
    fun `a neighbour is handed out once`() = runBlocking {
        val manager = manager()
        manager.getInitialItem(second.id, ItemKind.EPISODE)

        assertEquals(third.id, manager.getNextPlayerItem()?.itemId)
        assertNull(manager.getNextPlayerItem(), "the next item again")
        assertEquals(first.id, manager.getPreviousPlayerItem()?.itemId)
        assertNull(manager.getPreviousPlayerItem(), "the previous item again")
    }

    @Test
    fun `the item that started the queue is not handed out as a neighbour`() = runBlocking {
        val manager = manager()
        manager.getInitialItem(first.id, ItemKind.EPISODE)
        manager.getNextPlayerItem()
        manager.setCurrentMediaItemIndex(second.id)

        assertNull(manager.getPreviousPlayerItem())
    }

    @Test
    fun `a forgotten neighbour is handed out again`() = runBlocking {
        val manager = manager()
        manager.getInitialItem(second.id, ItemKind.EPISODE)
        manager.getNextPlayerItem()

        manager.forget(third.id)

        assertEquals(third.id, manager.getNextPlayerItem()?.itemId)
    }

    @Test
    fun `a neighbour whose stream failed is handed out on the next lookup`() = runBlocking {
        val manager = manager()
        manager.getInitialItem(second.id, ItemKind.EPISODE)
        sourceFailures[third.id] = 1

        assertNull(manager.getNextPlayerItem(), "the failed lookup")
        assertEquals(third.id, manager.getNextPlayerItem()?.itemId)
    }

    @Test
    fun `the neighbours of an item that is not queued are none`() = runBlocking {
        val manager = manager()
        manager.getInitialItem(second.id, ItemKind.EPISODE)

        assertNull(manager.getNextPlayerItem(movie.id))
        assertNull(manager.getPreviousPlayerItem(movie.id))
        assertEquals(0, calls.count { it == "getSeasons" })
    }

    @Test
    fun `a jump starts the item over and hands out its neighbours again`() = runBlocking {
        val manager = manager()
        manager.getInitialItem(first.id, ItemKind.EPISODE)
        manager.getNextPlayerItem()

        val jumped = manager.jumpTo(third.id)

        assertEquals(third.id, jumped?.itemId)
        assertEquals(0L, jumped?.playbackPosition)
        assertEquals(emptyList(), manager.upcomingItems())
        assertEquals(second.id, manager.getPreviousPlayerItem()?.itemId)
    }

    @Test
    fun `a jump to an item that is not queued is nothing`() = runBlocking {
        val manager = manager()
        manager.getInitialItem(first.id, ItemKind.EPISODE)
        manager.loadQueue()

        assertNull(manager.jumpTo(movie.id))
        assertEquals(listOf(second.id, third.id), manager.upcomingItems().map { it.id })
    }

    @Test
    fun `nothing is upcoming while the current item is not queued`() = runBlocking {
        val manager = manager()
        manager.getInitialItem(first.id, ItemKind.EPISODE)
        manager.loadQueue()

        manager.setCurrentMediaItemIndex(movie.id)

        assertEquals(emptyList(), manager.upcomingItems())
    }

    @Test
    fun `an item that is not queued is not asked for again on a switch`() = runBlocking {
        val manager = manager()
        val start = manager.getInitialItem(first.id, ItemKind.EPISODE)!!
        val other = start.copy(itemId = movie.id)
        val asked = calls.count { it == "getPlaybackSources" }

        assertSame(other, manager.recreatePlayerItem(other))
        assertEquals(asked, calls.count { it == "getPlaybackSources" })
    }

    @Test
    fun `a failed episode list leaves the playing item alone and is asked for again`() =
        runBlocking {
            episodeListFailures = 1
            val manager = manager()
            manager.getInitialItem(first.id, ItemKind.EPISODE)

            manager.loadQueue()
            assertEquals(emptyList(), manager.upcomingItems())

            manager.loadQueue()
            assertEquals(listOf(second.id, third.id), manager.upcomingItems().map { it.id })
        }

    @Test
    fun `an item starts at its resume position, or at 0 from the beginning`() = runBlocking {
        val resumed = first.copy(playbackPositionTicks = 50_000_000L)
        val manager = manager(episodeOverride = resumed)

        assertEquals(5_000L, manager.getInitialItem(first.id, ItemKind.EPISODE)?.playbackPosition)
        assertEquals(
            0L,
            manager
                .getInitialItem(first.id, ItemKind.EPISODE, startFromBeginning = true)
                ?.playbackPosition,
        )
        assertEquals(1_000L, manager.getInitialItem(movie.id, ItemKind.MOVIE)?.playbackPosition)
    }

    @Test
    fun `a series without next up starts with its first season's first episode`() = runBlocking {
        seasons = listOf(season1, season2)
        val manager = manager()

        val start = manager.getInitialItem(seriesId, ItemKind.SERIES)

        assertEquals(first.id, start?.itemId)
        assertEquals(listOf(second.id, third.id), manager.upcomingItems().map { it.id })
    }

    @Test
    fun `a series with next up starts there and loads its season afterwards`() = runBlocking {
        nextUp = listOf(second)
        val manager = manager()

        val start = manager.getInitialItem(seriesId, ItemKind.SERIES)

        assertEquals(second.id, start?.itemId)
        assertEquals(emptyList(), manager.upcomingItems())
        manager.loadQueue()
        assertEquals(listOf(third.id), manager.upcomingItems().map { it.id })
    }

    @Test
    fun `a series without seasons, or a kind that has no queue, starts nothing`() = runBlocking {
        seasons = emptyList()
        val manager = manager()

        assertNull(manager.getInitialItem(seriesId, ItemKind.SERIES))
        assertNull(manager.getInitialItem(seriesId, ItemKind.BOX_SET))
    }

    @Test
    fun `a shuffled season does not go on with the next season`() = runBlocking {
        seasons = listOf(season1, season2)
        val manager = manager()
        manager.getInitialItem(season1.id, ItemKind.SEASON, shuffle = true)
        val ids = listOf(first.id, second.id, third.id)
        var current = manager.upcomingItems().let { ids - it.map { item -> item.id }.toSet() }[0]

        repeat(2) {
            manager.setCurrentMediaItemIndex(current)
            current = manager.getNextPlayerItem()!!.itemId
        }
        manager.setCurrentMediaItemIndex(current)

        assertNull(manager.getNextPlayerItem())
        assertEquals(0, calls.count { it == "getSeasons" })
    }

    private fun manager(episodeOverride: Episode? = null): PlaylistManager {
        val all = listOf(first, second, third, nextSeason)
        val episodes = { id: Any? ->
            all.first { it.id == id.asItemIdOrNull() }
                .let { if (it.id == episodeOverride?.id) episodeOverride else it }
        }
        val repository =
            FakeRoles(ItemCatalog::class, SeriesTrackPreferences::class, PlaybackMedia::class) {
                _,
                method,
                args ->
                calls += method.kotlinName
                when (method.kotlinName) {
                    "getMovie" -> movie
                    "getEpisode" -> episodes(args[0])
                    "getSeason" -> listOf(season1, season2).first { it.id == args[0].asItemIdOrNull() }
                    "getSeasons" -> seasons
                    "getNextUp" -> nextUp
                    "getEpisodes" -> {
                        if (episodeListFailures > 0) {
                            episodeListFailures--
                            error("episode list failed")
                        }
                        when (args[1].asItemIdOrNull()) {
                            season1.id -> listOf(first, second, third)
                            season2.id -> listOf(nextSeason)
                            else -> all
                        }
                    }
                    "getPlaybackSources" -> {
                        val id = args[0].asItemIdOrNull()!!
                        val left = sourceFailures[id] ?: 0
                        if (left > 0) {
                            sourceFailures[id] = left - 1
                            error("sources failed")
                        }
                        listOf(source())
                    }
                    "getSeriesTrackPreferences" -> emptyList<Any>()
                    else -> error("Unexpected call to ${method.kotlinName}")
                }
            }
        return playlistManager(repository)
    }

    private fun season(number: Int) =
        Season(
            id = UUID.randomUUID().toString().toItemId(),
            name = "Season $number",
            seriesId = seriesId,
            seriesName = "Show",
            originalTitle = null,
            overview = "",
            sources = emptyList(),
            indexNumber = number,
            episodes = emptyList(),
            played = false,
            favorite = false,
            canPlay = true,
            canDownload = false,
            unplayedItemCount = null,
            images = ItemImages(),
        )

    private fun episode(season: Season, number: Int) =
        Episode(
            id = UUID.randomUUID().toString().toItemId(),
            name = "Episode $number",
            originalTitle = null,
            overview = "",
            indexNumber = number,
            indexNumberEnd = null,
            parentIndexNumber = season.indexNumber,
            sources = emptyList(),
            played = false,
            favorite = false,
            canPlay = true,
            canDownload = false,
            runtimeTicks = 100_000_000L,
            playbackPositionTicks = 0L,
            premiereDate = null,
            seriesId = seriesId,
            seriesName = "Show",
            seasonId = season.id,
            seasonName = season.name,
            communityRating = null,
            people = emptyList(),
            missing = false,
            images = ItemImages(),
            chapters = emptyList(),
            trickplayInfo = null,
        )

    private fun movie() =
        Movie(
            id = UUID.randomUUID().toString().toItemId(),
            name = "Movie",
            originalTitle = null,
            overview = "",
            sources = emptyList(),
            played = false,
            favorite = false,
            canPlay = true,
            canDownload = false,
            runtimeTicks = 100_000_000L,
            playbackPositionTicks = 10_000_000L,
            premiereDate = null,
            people = emptyList(),
            genres = emptyList(),
            communityRating = null,
            officialRating = null,
            status = "",
            productionYear = null,
            endDate = null,
            trailer = null,
            images = ItemImages(),
            chapters = emptyList(),
            trickplayInfo = null,
        )

    private fun source() =
        ItemSource(
            id = "source".toMediaSourceId(),
            name = "Source",
            type = ItemSourceType.REMOTE,
            path = "http://server/video",
            size = 0L,
            mediaStreams = emptyList(),
        )
}
