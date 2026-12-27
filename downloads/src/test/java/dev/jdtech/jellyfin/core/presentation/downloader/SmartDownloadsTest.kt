package dev.jdtech.jellyfin.core.presentation.downloader

import dev.jdtech.jellyfin.application.catalog.port.ItemCatalog
import dev.jdtech.jellyfin.application.device.port.NetworkConnectivity
import dev.jdtech.jellyfin.application.downloads.port.DownloadFailureNotice
import dev.jdtech.jellyfin.application.downloads.port.DownloadList
import dev.jdtech.jellyfin.application.downloads.port.DownloadPump
import dev.jdtech.jellyfin.application.downloads.port.DownloadQueueTexts
import dev.jdtech.jellyfin.application.downloads.port.DownloadSources
import dev.jdtech.jellyfin.application.downloads.port.DownloadStart
import dev.jdtech.jellyfin.application.downloads.port.DownloadText
import dev.jdtech.jellyfin.application.downloads.port.DownloadUserData
import dev.jdtech.jellyfin.application.downloads.port.StoredSource
import dev.jdtech.jellyfin.application.downloads.service.DownloadQueue
import dev.jdtech.jellyfin.application.playback.service.PlaybackEvents
import dev.jdtech.jellyfin.application.server.port.CurrentAccount
import dev.jdtech.jellyfin.domain.catalog.model.Episode
import dev.jdtech.jellyfin.domain.catalog.model.ItemImages
import dev.jdtech.jellyfin.domain.catalog.model.ItemSource
import dev.jdtech.jellyfin.domain.catalog.model.ItemSourceType
import dev.jdtech.jellyfin.domain.catalog.model.Season
import dev.jdtech.jellyfin.domain.common.model.ItemId
import dev.jdtech.jellyfin.domain.common.model.toItemId
import dev.jdtech.jellyfin.domain.common.model.toMediaSourceId
import dev.jdtech.jellyfin.domain.common.model.toServerId
import dev.jdtech.jellyfin.domain.common.model.toUserId
import dev.jdtech.jellyfin.domain.downloads.model.DownloadFailure
import dev.jdtech.jellyfin.domain.downloads.model.DownloadStage
import dev.jdtech.jellyfin.domain.downloads.rule.EarlierVersion
import dev.jdtech.jellyfin.testing.FakeDownloader
import dev.jdtech.jellyfin.testing.FakeRoles
import dev.jdtech.jellyfin.testing.TestCurrentServerId
import dev.jdtech.jellyfin.testing.TestDownloadSettings
import dev.jdtech.jellyfin.testing.kotlinName
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.UUID
import javax.inject.Provider
import kotlin.test.assertEquals
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Test

/**
 * One pass of Smart Downloads over a series (#1309): what it removes, what it queues, and what goes
 * with a queued episode. The plan itself is [SmartDownloadPlannerTest]'s.
 */
class SmartDownloadsTest {
    private val seriesId = UUID.randomUUID().toString().toItemId()
    private val seasonId = UUID.randomUUID().toString().toItemId()
    private val serverId = "server-a".toServerId()
    private val userId = UUID.randomUUID().toString().toUserId()

    private val downloader = FakeDownloader()
    private val settings =
        TestDownloadSettings(smartDownloads = true, smartDownloadsSince = 1L).apply {
            smartDownloadsKeepReady = 1
        }

    private var episodes: List<Episode> = emptyList()
    private var stored: Map<ItemId, List<StoredSource>> = emptyMap()

    /** The reads of an episode's rows so far, and what the user claims after the first. */
    private val reads = mutableMapOf<ItemId, Int>()
    private var claimedMeanwhile: ItemId? = null
    private val catalogCalls = mutableListOf<String>()

    private val roles =
        FakeRoles(
            ItemCatalog::class,
            CurrentAccount::class,
            DownloadList::class,
            DownloadSources::class,
            DownloadUserData::class,
        ) { _, method, args ->
            when (method.kotlinName) {
                "getSeasons" -> listOf(season)
                "getEpisodes" -> episodes
                "getUserId" -> userId
                "hasUserDataToBeSynced" -> false
                "sourcesOfServer" -> {
                    val id = (args!![0] as String).toItemId()
                    val read = reads.merge(id, 1, Int::plus)!!
                    stored[id].orEmpty().map {
                        if (id == claimedMeanwhile && read > 1) it.copy(smartQueued = false) else it
                    }
                }
                "itemSource" -> (args!![0] as StoredSource).asItemSource()
                else -> {
                    catalogCalls += method.kotlinName
                    throw IllegalStateException(method.kotlinName)
                }
            }
        }

    // Offline for the queue, so that what Smart Downloads queued stays queued and can be read.
    private val currentServer = TestCurrentServerId(serverId)
    private val queueNetwork = Network(online = false)

    private val queue =
        DownloadQueue(
            downloader = downloader,
            settings = settings,
            downloadSources = roles.role(),
            pump = DownloadPump {},
            failureNotice = DownloadFailureNotice {},
            texts = DownloadQueueTexts { DownloadText.Dynamic("") },
            connectivity = queueNetwork,
            currentServerId = currentServer,
        )

    private val smart =
        SmartDownloads(
            queue,
            downloader,
            settings,
            currentServer,
            roles.role(),
            roles.role(),
            roles.role(),
            Provider { roles.role() },
            Provider { roles.role() },
            Network(online = true),
            PlaybackEvents(),
        )

    @Test
    fun `the episode queued in place of a watched one takes the series' choice with it`(): Unit =
        runBlocking {
            // The third episode followed a choice of 360p, was watched, and is the series' only
            // download: this pass removes it. The fourth is next.
            val choice = EarlierVersion("360p", 360, 1_900_000)
            episodes =
                listOf(episode(1, played = true), episode(2, played = true), watched(3), episode(4))
            stored = mapOf(episodes[2].id to listOf(download(episodes[2], "360p", like = choice)))

            smart.check(seriesId, finishedRecently = true)

            assertEquals(listOf(episodes[2].id), downloader.deleted.toList())
            val facts = queue.entries.value.single().stage.facts
            assertEquals(episodes[3].id, facts.itemId)
            assertEquals(true, facts.smartQueued)
            // No version is named: the downloader compares the choice with the episode's own
            // versions when the download starts, so nothing is read from the server here.
            assertEquals(null, facts.sourceId)
            assertEquals(choice, facts.like)
            assertEquals(emptyList(), catalogCalls)
        }

    @Test
    fun `a removed download that named its version hands down what it took`(): Unit = runBlocking {
        episodes = listOf(episode(1, played = true), watched(2), episode(3))
        stored = mapOf(episodes[1].id to listOf(download(episodes[1], "720p", like = null)))

        smart.check(seriesId, finishedRecently = true)

        val facts = queue.entries.value.single().stage.facts
        assertEquals(EarlierVersion("720p", 720, 4_000_000), facts.like)
        assertEquals(null, facts.maxBitrate)
    }

    @Test
    fun `a watched episode with two versions goes in one pass`(): Unit = runBlocking {
        val watched = watched(1)
        episodes = listOf(watched)
        stored = mapOf(watched.id to listOf("720p", "360p").map { download(watched, it, null) })

        smart.check(seriesId, finishedRecently = true)

        // One call: the downloader deletes every version of the episode.
        assertEquals(listOf(watched.id), downloader.deleted.toList())
    }

    @Test
    fun `a watched episode keeps the version the user asked for`(): Unit = runBlocking {
        val watched = watched(1)
        episodes = listOf(watched)
        val own = download(watched, "360p", null).copy(smartQueued = false)
        stored = mapOf(watched.id to listOf(download(watched, "720p", null), own))

        smart.check(seriesId, finishedRecently = true)

        assertEquals(emptyList(), downloader.deleted.toList())
    }

    // #1432: the user asks for the season after the pass has made its plan.
    @Test
    fun `a watched episode the user claims during the pass is not removed`(): Unit = runBlocking {
        episodes = listOf(watched(1), watched(2))
        stored = episodes.associate { it.id to listOf(download(it, "360p", null)) }
        claimedMeanwhile = episodes[1].id

        smart.check(seriesId, finishedRecently = true)

        assertEquals(listOf(episodes[0].id), downloader.deleted.toList())
    }

    @Test
    fun `without a server in use there is nothing to check and nothing is queued`(): Unit =
        runBlocking {
            episodes = listOf(episode(1, played = true), episode(2))
            currentServer.id = null

            // The fake has no answer for the list of series, so asking for it fails.
            smart.checkAll()
            smart.check(seriesId, finishedRecently = true)

            assertEquals(emptyList(), queue.entries.value)
        }

    @Test
    fun `with no download of the series nothing goes with a queued episode`(): Unit = runBlocking {
        episodes = listOf(episode(1, played = true), episode(2))

        smart.check(seriesId, finishedRecently = true)

        val facts = queue.entries.value.single().stage.facts
        assertEquals(episodes[1].id, facts.itemId)
        assertEquals(null, facts.like)
    }

    // #1326: the start of the queued episode failed, and the series' last download is gone since.
    // The next pass queues the episode again; the choice its failed entry holds is all there is.
    @Test
    fun `an episode queued again after a failed start keeps the series' choice`(): Unit =
        runBlocking {
            val choice = EarlierVersion("360p", 360, 1_900_000)
            episodes = listOf(episode(1, played = true), watched(2), episode(3))
            stored = mapOf(episodes[1].id to listOf(download(episodes[1], "360p", like = choice)))
            queueNetwork.online = true
            downloader.startResult = DownloadStart.Failed(DownloadFailure.NoSources)

            smart.check(seriesId, finishedRecently = true)
            withTimeout(2_000) {
                while (queue.entries.value.singleOrNull()?.stage !is DownloadStage.Failed) delay(5)
            }
            assertEquals(choice, queue.entries.value.single().stage.facts.like)

            // The watched download was removed by that pass.
            stored = emptyMap()
            queueNetwork.online = false
            smart.check(seriesId, finishedRecently = true)

            val facts = queue.entries.value.single().stage.facts
            assertEquals(episodes[2].id, facts.itemId)
            assertEquals(choice, facts.like)
        }

    // #1341: the user picked a version for the next episode and its start failed. The pass that
    // wants that episode leaves the user's download as it is: it does not put its own in its
    // place, and the retry is the user's.
    @Test
    fun `a failed download the user asked for is left as it was asked`(): Unit = runBlocking {
        val choice = EarlierVersion("360p", 360, 1_900_000)
        episodes = listOf(episode(1, played = true), watched(2), episode(3))
        stored = mapOf(episodes[1].id to listOf(download(episodes[1], "360p", like = choice)))
        val picked = "720p".toMediaSourceId()
        queueNetwork.online = true
        downloader.startResult = DownloadStart.Failed(DownloadFailure.NoSources)
        queue.enqueue(episodes[2], maxBitrate = 4_000_000, sourceId = picked)
        withTimeout(2_000) {
            while (queue.entries.value.singleOrNull()?.stage !is DownloadStage.Failed) delay(5)
        }

        queueNetwork.online = false
        smart.check(seriesId, finishedRecently = true)

        val entry = queue.entries.value.single()
        assertEquals(true, entry.stage is DownloadStage.Failed)
        val facts = entry.stage.facts
        assertEquals(episodes[2].id, facts.itemId)
        assertEquals(picked, facts.sourceId)
        assertEquals(4_000_000, facts.maxBitrate)
        assertEquals(false, facts.smartQueued)
        assertEquals(null, facts.like)
    }

    /** Played after it was downloaded and after Smart Downloads was turned on. */
    private fun watched(number: Int) = episode(number, played = true, lastPlayedAt = 5_000L)

    private fun download(episode: Episode, name: String, like: EarlierVersion?) =
        StoredSource(
            id = "${episode.indexNumber}-$name".toMediaSourceId(),
            itemId = episode.id,
            name = name,
            type = ItemSourceType.LOCAL,
            path = "/downloads/Show/S01E0${episode.indexNumber}.mkv",
            downloadId = episode.indexNumber.toLong(),
            downloadedAt = 1_000L,
            smartQueued = true,
            height = name.removeSuffix("p").toInt(),
            bitrate = if (name == "720p") 4_000_000 else 1_900_000,
            transcoded = false,
            like = like,
        )

    private fun StoredSource.asItemSource() =
        ItemSource(
            id = id,
            name = name,
            type = type,
            path = path,
            size = 1L,
            mediaStreams = emptyList(),
        )

    private val season =
        Season(
            id = seasonId,
            name = "Season 1",
            seriesId = seriesId,
            seriesName = "Show",
            originalTitle = null,
            overview = "",
            sources = emptyList(),
            indexNumber = 1,
            episodes = emptyList(),
            unplayedItemCount = null,
            played = false,
            favorite = false,
            canPlay = true,
            canDownload = true,
            images = ItemImages(),
        )

    private fun episode(number: Int, played: Boolean = false, lastPlayedAt: Long? = null) =
        Episode(
            id = UUID.randomUUID().toString().toItemId(),
            name = "Episode $number",
            originalTitle = null,
            overview = "",
            indexNumber = number,
            indexNumberEnd = null,
            parentIndexNumber = 1,
            sources = emptyList(),
            played = played,
            favorite = false,
            canPlay = true,
            canDownload = true,
            runtimeTicks = 0L,
            playbackPositionTicks = 0L,
            premiereDate = null,
            seriesId = seriesId,
            seriesName = "Show",
            seasonId = seasonId,
            seasonName = null,
            communityRating = null,
            people = emptyList(),
            missing = false,
            lastPlayedDate =
                lastPlayedAt?.let {
                    LocalDateTime.ofInstant(Instant.ofEpochMilli(it), ZoneId.systemDefault())
                },
            images = ItemImages(),
            chapters = emptyList(),
            trickplayInfo = null,
        )

    private class Network(@Volatile var online: Boolean) : NetworkConnectivity {
        override fun isOnline() = online

        override fun isMetered() = false

        override fun isRoaming() = false
    }
}
