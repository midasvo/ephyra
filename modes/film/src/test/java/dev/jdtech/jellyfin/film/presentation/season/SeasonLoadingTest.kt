package dev.jdtech.jellyfin.film.presentation.season

import android.content.SharedPreferences
import androidx.lifecycle.viewModelScope
import dev.jdtech.jellyfin.application.catalog.port.ItemCatalog
import dev.jdtech.jellyfin.application.catalog.port.ItemExtras
import dev.jdtech.jellyfin.application.downloads.port.DownloadDeleter
import dev.jdtech.jellyfin.application.downloads.port.DownloadEntry
import dev.jdtech.jellyfin.application.downloads.port.DownloadQueuePort
import dev.jdtech.jellyfin.application.userdata.port.UserDataUpdates
import dev.jdtech.jellyfin.core.presentation.dummy.dummyEpisode
import dev.jdtech.jellyfin.domain.catalog.model.Episode
import dev.jdtech.jellyfin.domain.catalog.model.Item
import dev.jdtech.jellyfin.domain.catalog.model.ItemImages
import dev.jdtech.jellyfin.domain.catalog.model.ItemSource
import dev.jdtech.jellyfin.domain.catalog.model.ItemSourceType
import dev.jdtech.jellyfin.domain.catalog.model.Season
import dev.jdtech.jellyfin.domain.common.model.ItemId
import dev.jdtech.jellyfin.domain.common.model.toItemId
import dev.jdtech.jellyfin.domain.common.model.toMediaSourceId
import dev.jdtech.jellyfin.domain.common.model.toServerId
import dev.jdtech.jellyfin.domain.downloads.model.DownloadStageView
import dev.jdtech.jellyfin.domain.downloads.rule.EarlierVersion
import dev.jdtech.jellyfin.domain.server.model.ServerCapabilities
import dev.jdtech.jellyfin.film.presentation.DownloadPrompt
import dev.jdtech.jellyfin.film.presentation.EpisodeDownloadChoice
import dev.jdtech.jellyfin.film.presentation.StoredEpisodeSources
import dev.jdtech.jellyfin.settings.domain.AppPreferences
import dev.jdtech.jellyfin.testing.FakeRoles
import dev.jdtech.jellyfin.testing.TestCurrentServerId
import dev.jdtech.jellyfin.testing.asItemIdOrNull
import dev.jdtech.jellyfin.testing.fakeProxy
import dev.jdtech.jellyfin.testing.kotlinName
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/** CE (#505): the season page can tell a season without episodes from one that is still loading. */
@OptIn(ExperimentalCoroutinesApi::class)
class SeasonLoadingTest {
    private val seriesId = "11111111-1111-1111-1111-111111111111".toItemId()
    private val seasonId = "22222222-2222-2222-2222-222222222223".toItemId()

    private var episodesFail = false
    private var storedEpisodes = emptyList<Any>()
    private val deleted = CopyOnWriteArrayList<ItemId>()
    private val deleter =
        object : DownloadDeleter {
            override suspend fun deleteItem(item: Item) {
                deleted += item.id
            }
        }

    private val stored = StoredEpisodeSources()

    /** What the server answers with; with its download when that is stored, as the catalog does. */
    private var served = emptyList<Episode>()
    private val claimed = CopyOnWriteArrayList<ItemId>()
    private val enqueued = CopyOnWriteArrayList<ItemId>()
    private val queued = MutableStateFlow(emptyList<DownloadEntry>())
    private val queue =
        object : DownloadQueuePort by DownloadQueuePort.None {
            override val queueEntries = queued

            override suspend fun enqueueAll(
                items: List<Item>,
                maxBitrate: Int?,
                like: EarlierVersion?,
            ) {
                enqueued += items.map { it.id }
            }

            override suspend fun claim(ids: Collection<ItemId>) {
                claimed += ids
            }
        }

    /** #955: Main on a test scheduler, so the test waits for the whole load, and no real thread. */
    private val dispatcher = StandardTestDispatcher()

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `a season without episodes ends loaded with no episodes`() =
        runTest(dispatcher) {
            val state = loaded { it.loadSeason(seasonId, seriesId = seriesId) }

            assertFalse(state.isLoading)
            assertNotNull(state.season)
            assertTrue(state.episodes.isEmpty())
            assertEquals(null, state.error)
        }

    @Test
    fun `the season is loading until its episodes have come`() =
        runTest(dispatcher) {
            val viewModel = viewModel()
            val seen = mutableListOf<SeasonState>()
            // Unconfined, so it sees every state the load goes through.
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                viewModel.state.collect { seen.add(it) }
            }
            viewModel.loadSeason(seasonId, seriesId = seriesId)
            advanceUntilIdle()
            assertNotNull(viewModel.state.value.season)

            // Every state before the last one, the season shown early included, is still loading.
            val loading = seen.drop(1).dropLast(1)
            assertTrue(loading.isNotEmpty(), message = "no state while loading: $seen")
            assertTrue(
                loading.all { it.isLoading },
                message = "not loading before the episodes came: $seen",
            )
            assertFalse(seen.last().isLoading)
        }

    @Test
    fun `a failed load is no longer loading`() =
        runTest(dispatcher) {
            episodesFail = true
            val state = loaded { it.loadSeason(seasonId, seriesId = seriesId) }

            assertNotNull(state.error)
            assertFalse(state.isLoading)
        }

    @Test
    fun `episodes from the server are not stored only`() =
        runTest(dispatcher) {
            storedEpisodes = listOf(dummyEpisode)
            val state = loaded { it.loadSeason(seasonId, seriesId = seriesId) }

            assertFalse(state.isLoading)
            assertFalse(state.storedOnly, message = "the server's list keeps a removed download")
        }

    @Test
    fun `the stored episodes stand in for a server that fails, and say so`() =
        runTest(dispatcher) {
            // #281: without Offline Mode, a removed download leaves such a list at once.
            storedEpisodes = listOf(dummyEpisode)
            episodesFail = true
            val state = loaded { it.loadSeason(seasonId, seriesId = seriesId) }

            assertFalse(state.isLoading)
            assertEquals(listOf(dummyEpisode.id), state.episodes.map { it.id })
            assertTrue(state.storedOnly, message = "the list is the stored episodes")
        }

    @Test
    fun `the downloads-only page is stored only`() =
        runTest(dispatcher) {
            storedEpisodes = listOf(dummyEpisode)
            val state = loaded {
                it.loadSeason(seasonId, downloadsOnly = true, seriesId = seriesId)
            }

            assertFalse(state.isLoading)
            assertTrue(state.storedOnly)
        }

    @Test
    fun `deleting the season's downloads deletes an episode with two versions once`() =
        runTest(dispatcher) {
            val versions =
                listOf("a", "b").map { id ->
                    ItemSource(
                        id = id.toMediaSourceId(),
                        name = id,
                        type = ItemSourceType.LOCAL,
                        path = "/downloads/$id.mkv",
                        size = 1L,
                        mediaStreams = emptyList(),
                    )
                }
            storedEpisodes = listOf(dummyEpisode.copy(sources = versions))
            val viewModel = viewModel()
            viewModel.loadSeason(seasonId, downloadsOnly = true, seriesId = seriesId)
            advanceUntilIdle()

            val work = viewModel.viewModelScope.coroutineContext.job
            // The view model follows the queue for as long as it lives.
            val lasting = work.children.toSet()

            viewModel.deleteSeasonDownloads()
            // On a real IO thread, and then the reload: both end before Main is reset.
            while (true) (work.children.firstOrNull { it !in lasting } ?: break).join()

            assertEquals(listOf(dummyEpisode.id), deleted.toList())
        }

    // #1432: every episode is downloaded, by Smart Downloads maybe, so nothing is queued or asked.
    @Test
    fun `a download of a season that is all there claims its episodes`() =
        runTest(dispatcher) {
            storedEpisodes = listOf(dummyEpisode)
            stored.add(dummyEpisode.id)
            val viewModel = viewModel()
            viewModel.loadSeason(seasonId, downloadsOnly = true, seriesId = seriesId)
            advanceUntilIdle()

            viewModel.downloadSeason()

            assertEquals(SeasonEvent.DownloadResult(0, 1, 0), viewModel.events.first())
            assertEquals(listOf(dummyEpisode.id), claimed.toList())
        }

    // #1436: the page reads its list again only once every download of the season has ended.
    @Test
    fun `an episode that finished or was removed after the page loaded counts as it is now`() =
        runTest(dispatcher) {
            val (finishing, running, removed, new) = List(4) { newEpisode() }
            served = listOf(finishing, running, removed, new)
            stored.add(finishing.id, partial = true)
            stored.add(removed.id)
            queued.value =
                listOf(finishing, running).map { DownloadEntry(it, DownloadStageView.RUNNING) }
            val viewModel = viewModel()
            viewModel.loadSeason(seasonId, seriesId = seriesId)
            advanceUntilIdle()

            stored.rows.clear()
            stored.add(finishing.id)
            queued.value =
                listOf(
                    DownloadEntry(finishing, DownloadStageView.FINISHED),
                    DownloadEntry(running, DownloadStageView.RUNNING),
                )
            advanceUntilIdle()
            viewModel.downloadSeason()
            viewModel.downloadPrompt.first { it is DownloadPrompt.Quality }
            viewModel.chooseQuality(maxBitrate = null)

            assertEquals(SeasonEvent.DownloadResult(2, 2, 0), viewModel.events.first())
            assertEquals(listOf(removed.id, new.id), enqueued.toList())
            assertEquals(listOf(finishing.id, running.id), claimed.toList())
        }

    @Test
    fun `the question about watched episodes counts what is queued after it`() =
        runTest(dispatcher) {
            // The page still shows the watched one that finished as not downloaded.
            val finished = newEpisode().copy(played = true)
            val watched = newEpisode().copy(played = true)
            val (running, new) = List(2) { newEpisode() }
            served = listOf(finished, watched, running, new)
            queued.value =
                listOf(finished, running).map { DownloadEntry(it, DownloadStageView.RUNNING) }
            val viewModel = viewModel()
            viewModel.loadSeason(seasonId, seriesId = seriesId)
            advanceUntilIdle()
            stored.add(finished.id)
            queued.value = listOf(DownloadEntry(running, DownloadStageView.RUNNING))
            advanceUntilIdle()

            viewModel.downloadSeason()
            val asked = viewModel.downloadPrompt.first { it != null }
            viewModel.chooseEpisodes(unwatchedOnly = false)
            viewModel.downloadPrompt.first { it is DownloadPrompt.Quality }
            viewModel.chooseQuality(maxBitrate = null)

            assertEquals(DownloadPrompt.Episodes(EpisodeDownloadChoice(2, 1)), asked)
            assertEquals(SeasonEvent.DownloadResult(2, 2, 0), viewModel.events.first())
            assertEquals(listOf(watched.id, new.id), enqueued.toList())
        }

    private fun newEpisode() =
        dummyEpisode.copy(
            id = UUID.randomUUID().toString().toItemId(),
            sources = emptyList(),
            played = false,
            canDownload = true,
        )

    private fun withDownload(episode: Episode): Episode {
        val row = stored.rows.firstOrNull { it.itemId == episode.id } ?: return episode
        val source = ItemSource(row.id, row.name, row.type, row.path, 1L, emptyList())
        return episode.copy(sources = listOf(source))
    }

    /** Runs [load] on a new view model and waits until it has ended. */
    private fun TestScope.loaded(load: (SeasonViewModel) -> Unit): SeasonState {
        val viewModel = viewModel()
        load(viewModel)
        advanceUntilIdle()
        return viewModel.state.value
    }

    private fun viewModel(): SeasonViewModel {
        val repository = repository()
        return SeasonViewModel(
            catalog = repository.role(),
            userData = repository.role(),
            capabilities = { ServerCapabilities.ALL },
            downloadDeleter = deleter,
            downloadQueue = queue,
            downloadSources = stored.port,
            currentServer = TestCurrentServerId("server".toServerId()),
        )
    }

    private fun repository(): FakeRoles =
        FakeRoles(ItemCatalog::class, UserDataUpdates::class, ItemExtras::class) { _, method, args
            ->
            // #769: Jellyfin can do everything.
            when (method.kotlinName) {
                "getSeason" -> season()
                "getEpisode" -> served.first { it.id == args!![0].asItemIdOrNull() }
                "getEpisodes" -> {
                    val offline = args!![args.size - 2] as Boolean
                    if (!offline && episodesFail) throw IllegalStateException("No connection")
                    if (offline) storedEpisodes else served.map(::withDownload)
                }
                else ->
                    throw NotImplementedError(
                        "${method.declaringClass.simpleName}.${method.kotlinName}",
                    )
            }
        }

    private fun season() =
        Season(
            id = seasonId,
            name = "Season 3",
            seriesId = seriesId,
            seriesName = "Test Show",
            originalTitle = null,
            overview = "",
            sources = emptyList(),
            indexNumber = 3,
            episodes = emptyList(),
            played = false,
            favorite = false,
            canPlay = true,
            canDownload = false,
            unplayedItemCount = null,
            images = ItemImages(),
        )

    private fun appPreferences(): AppPreferences {
        val preferences =
            fakeProxy(
                SharedPreferences::class.java.classLoader,
                arrayOf(SharedPreferences::class.java),
            ) { _, method, args ->
                when (method.kotlinName) {
                    "getBoolean",
                    "getString",
                    "getInt",
                    "getLong",
                    "getFloat",
                    "getStringSet" -> args!![1]
                    else ->
                        throw UnsupportedOperationException(
                            "SharedPreferences.${method.kotlinName}",
                        )
                }
            }
                as SharedPreferences
        return AppPreferences(preferences)
    }

    private inline fun <reified T : Any> unused(): T =
        fakeProxy(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
            throw NotImplementedError("${T::class.java.simpleName}.${method.kotlinName}")
        }
            as T
}
