package dev.jdtech.jellyfin.player.cast

import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaLoadRequestData
import com.google.android.gms.cast.MediaQueueItem
import com.google.android.gms.cast.MediaStatus
import com.google.android.gms.cast.framework.media.RemoteMediaClient
import com.google.android.gms.common.api.PendingResult
import com.google.android.gms.common.api.ResultCallback
import com.google.android.gms.common.api.Status
import dev.jdtech.jellyfin.application.catalog.port.ItemCatalog
import dev.jdtech.jellyfin.application.playback.port.PlaybackMedia
import dev.jdtech.jellyfin.application.playback.port.PlaybackReports
import dev.jdtech.jellyfin.application.playback.port.SeriesTrackPreferences
import dev.jdtech.jellyfin.application.playback.service.ResolvePlayback
import dev.jdtech.jellyfin.domain.catalog.model.ItemSource
import dev.jdtech.jellyfin.domain.catalog.model.ItemSourceType
import dev.jdtech.jellyfin.domain.common.model.ItemId
import dev.jdtech.jellyfin.domain.common.model.MediaSourceId
import dev.jdtech.jellyfin.domain.common.model.asString
import dev.jdtech.jellyfin.domain.common.model.toMediaSourceId
import dev.jdtech.jellyfin.domain.common.model.toServerId
import dev.jdtech.jellyfin.domain.common.model.toUserId
import dev.jdtech.jellyfin.domain.playback.port.PlaybackPort
import dev.jdtech.jellyfin.domain.playback.port.PlaybackRequest
import dev.jdtech.jellyfin.domain.server.model.AccountKey
import dev.jdtech.jellyfin.domain.server.model.ServerException
import dev.jdtech.jellyfin.domain.server.port.ActiveServer
import dev.jdtech.jellyfin.domain.server.port.ActiveServerHolder
import dev.jdtech.jellyfin.domain.server.port.MediaServer
import dev.jdtech.jellyfin.player.cast.models.CastAvailability
import dev.jdtech.jellyfin.player.cast.models.CastConnectionState
import dev.jdtech.jellyfin.player.cast.models.Device
import dev.jdtech.jellyfin.player.core.domain.models.Track
import dev.jdtech.jellyfin.player.local.domain.PlaylistManager
import dev.jdtech.jellyfin.settings.domain.AppPreferences
import dev.jdtech.jellyfin.testing.FakeContractLibrary
import dev.jdtech.jellyfin.testing.FakeMediaServer
import dev.jdtech.jellyfin.testing.FakeNetworkConnectivity
import dev.jdtech.jellyfin.testing.FakePlayerSettings
import dev.jdtech.jellyfin.testing.fakeRole
import dev.jdtech.jellyfin.testing.kotlinName
import java.time.Duration
import java.util.concurrent.TimeUnit
import javax.inject.Provider
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.json.JSONObject
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.junit.jupiter.RobolectricExtension
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowSystemClock

/**
 * #1437: a running cast that the app picks up again (after a restart, or on another phone in the
 * house) while it is on another account than the one that started it.
 *
 * The receiver plays the movie of [onA]. The app never was on that account since it started, so it
 * knows no token for it until [onA] is put on.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@ExtendWith(RobolectricExtension::class)
@Config(
    sdk = [34],
    instrumentedPackages = ["com.google.android.gms.cast"],
    shadows = [ShadowReceiverClient::class, ShadowReceiverStatus::class],
)
class CastRestoreAfterSwitchTest {
    private val movie = FakeContractLibrary.movieWithResume

    private val onA =
        ActiveServer("jellyfin", "a".toServerId(), "http://a", "token-a", "alice".toUserId())
    private val otherUser = onA.copy(accessToken = "token-b", userId = "bob".toUserId())
    private val otherServer =
        ActiveServer("jellyfin", "b".toServerId(), "http://b", "token-c", "carol".toUserId())

    private val episodes = FakeContractLibrary.season1Episodes.take(2)

    private val source =
        ItemSource(
            id = "source".toMediaSourceId(),
            name = "Movie",
            type = ItemSourceType.REMOTE,
            path = "http://a/movie.mkv",
            size = 1,
            mediaStreams = emptyList(),
        )

    private lateinit var active: ActiveServerHolder
    private lateinit var controller: CastPlayerControllerImpl

    /** The reports sent, with the token they went out with. */
    private val sent = mutableListOf<String>()

    /** The accounts a play session was recorded for. */
    private val sessions = mutableListOf<AccountKey?>()

    /** What the server answers a request for a stream with. */
    private var answer = emptyList<ItemSource>()

    /** Runs when the app reads the item, before it has it. */
    private var onRead: () -> Unit = {}

    private lateinit var receiver: ShadowReceiverClient

    /** The tokens a stream was asked for with. */
    private val streams = mutableListOf<String?>()

    private val reports =
        object : PlaybackReports {
            override fun setPlaySession(
                itemId: ItemId,
                playSessionId: String?,
                transcodes: Boolean,
                mediaSourceId: MediaSourceId?,
                account: AccountKey?,
            ) {
                sessions += account
            }

            override suspend fun postPlaybackStart(
                itemId: ItemId,
                positionTicks: Long?,
                transcoded: Boolean,
                playedOn: ActiveServer?,
            ) {
                sent += "start ${playedOn?.accessToken}"
            }

            override suspend fun postPlaybackProgress(
                itemId: ItemId,
                positionTicks: Long,
                isPaused: Boolean,
                transcoded: Boolean,
                playedOn: ActiveServer?,
            ) {
                sent += "progress ${playedOn?.accessToken}"
            }

            override suspend fun postPlaybackStop(
                itemId: ItemId,
                positionTicks: Long,
                playedPercentage: Int?,
                playedOn: ActiveServer?,
            ) {
                sent += "stop ${playedOn?.accessToken}"
            }
        }

    /** The server in use, or the one it is held to by [at]: it notes who asks for a stream. */
    private inner class Server(private val pin: ActiveServer? = null) :
        MediaServer by FakeMediaServer() {
        override fun at(active: ActiveServer): MediaServer = Server(active)

        override val playback: PlaybackPort =
            object : PlaybackPort by FakeMediaServer().playback {
                override suspend fun sources(request: PlaybackRequest): List<ItemSource> {
                    streams += (pin ?: active.value).accessToken
                    return answer
                }
            }
    }

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    /** The app starts on [server] with the receiver playing [playing], started by [onA]. */
    private fun restoreOn(server: ActiveServer, playing: ItemId = movie.id) {
        active = ActiveServerHolder(server)
        val application = RuntimeEnvironment.getApplication()
        val catalog =
            fakeRole<ItemCatalog> { _, method, _ ->
                when (method.kotlinName) {
                    "getItem",
                    "getMovie" -> {
                        onRead()
                        if (playing == movie.id) movie else episodes.first()
                    }
                    "getEpisode" -> episodes.first()
                    "getEpisodes" -> episodes
                    "getSeasons" -> emptyList<Any>()
                    else -> null
                }
            }
        controller =
            CastPlayerControllerImpl(
                context = application,
                mediaServer = Server(),
                catalog = catalog,
                playbackReports = reports,
                playbackReporter = playbackReporterOver(reports),
                sessionManager = FakeSession(),
                playlistManagers = Provider { playlistManager(catalog) },
                appPreferences =
                    AppPreferences(application.getSharedPreferences("cast-restore", 0)),
                castAudio = CastAudioChoice { null },
                activeServer = active,
            )
        controller.ioDispatcher = UnconfinedTestDispatcher()
        val client = Shadow.newInstanceOf(RemoteMediaClient::class.java)
        receiver = Shadow.extract(client)
        receiver.item = castOfA(playing)
        controller.javaClass.getDeclaredField("remoteMediaClient").apply {
            isAccessible = true
            set(controller, client)
        }
        statusUpdated()
    }

    private val callback
        get() =
            controller.javaClass.getDeclaredField("remoteMediaClientCallback").let {
                it.isAccessible = true
                it.get(controller) as RemoteMediaClient.Callback
            }

    private fun statusUpdated() = callback.onStatusUpdated()

    /** The account the receiver is told [media] plays for. */
    private fun accountOn(media: MediaInfo?): AccountKey? =
        CastCustomData.decode(media?.customData?.optString(CastCustomData.KEY))?.account

    private fun castOfA(itemId: ItemId): MediaQueueItem {
        val data =
            CastCustomData.of(
                source,
                CastTracks(emptyList(), emptyList(), emptyList()),
                onA.account,
            )
        val media =
            MediaInfo.Builder("http://a/movie.mkv")
                .setCustomData(
                    JSONObject()
                        .put("itemId", itemId.asString())
                        .put(CastCustomData.KEY, data.encode()),
                )
                .build()
        // The receiver numbers its queue items, and only JSON takes that number.
        val item = MediaQueueItem.Builder(media).build().toJson().put("itemId", 1)
        return MediaQueueItem.Builder(item).build()
    }

    /** `PlaylistManager`'s constructor is for its own module and Hilt. */
    private fun playlistManager(catalog: ItemCatalog): PlaylistManager =
        PlaylistManager::class
            .java
            .declaredConstructors
            .single()
            .newInstance(
                catalog,
                fakeRole<SeriesTrackPreferences> { _, _, _ -> null },
                ResolvePlayback(
                    fakeRole<PlaybackMedia> { _, method, _ ->
                        if (method.kotlinName == "getPlaybackSources") listOf(source) else null
                    },
                    FakePlayerSettings(),
                    FakeNetworkConnectivity(),
                    qualityPerNetwork = true,
                ),
            ) as PlaylistManager

    private fun report(itemId: ItemId = movie.id) {
        controller.send(listOf(CastReport.Progress(itemId, 4_000L, isPaused = false)))
    }

    @Test
    fun `another user of the server has the item, and nothing is reported as them`() {
        restoreOn(otherUser)

        assertEquals(movie.id, controller.currentItem.value?.item?.itemId)
        report()
        assertEquals(emptyList(), sent)
        assertEquals(listOf(onA.account), sessions.distinct())
    }

    @Test
    fun `the reports of the first user go on once that user is back`() {
        restoreOn(otherUser)

        active.onSameServer { it.copy(accessToken = onA.accessToken, userId = onA.userId) }
        report()

        assertEquals(listOf("progress token-a"), sent.distinct())
    }

    @Test
    fun `another user can still pick an audio track, with a stream asked for as them`() {
        restoreOn(otherUser)

        controller.setAudioTrack(Track(1, null, null, null, false, true), movie.id)

        assertEquals(listOf<String?>("token-b"), streams)
    }

    /**
     * The receiver then plays a stream of the other user, which cannot be reported as the first.
     */
    @Test
    fun `a stream asked for as another user is reported as them, also when the first is back`() {
        restoreOn(otherUser)
        answer = listOf(source)

        controller.setAudioTrack(Track(1, null, null, null, false, true), movie.id)
        report()

        assertEquals(listOf("start token-b", "progress token-b"), sent)
        assertEquals(otherUser.account, sessions.last())
        assertEquals(otherUser.account, accountOn(receiver.loads.single().mediaInfo))

        active.onSameServer { it.copy(accessToken = onA.accessToken, userId = onA.userId) }
        sent.clear()
        report()
        assertEquals(listOf("progress token-b"), sent)
    }

    @Test
    fun `a new audio stream the receiver refuses leaves the reports with the first user`() {
        restoreOn(otherUser)
        answer = listOf(source)
        receiver.accepts = false

        controller.setAudioTrack(Track(1, null, null, null, false, true), movie.id)
        report()

        assertEquals(1, receiver.loads.size)
        assertEquals(emptyList(), sent)
    }

    /** [onA]'s cast was picked up, and [otherUser] started another that has no answer yet. */
    private fun startAsOtherUser() {
        restoreOn(onA)
        active.switchTo(otherUser)
        answer = listOf(source)
        receiver.waiting = mutableListOf()
        streams.clear()
        controller.playItem(movie.id, "Movie", startFromBeginning = false)
        assertEquals(listOf<String?>("token-b"), streams)
        sent.clear()
    }

    @Test
    fun `an audio track picked before the receiver answers a start is for who started it`() {
        startAsOtherUser()

        controller.setAudioTrack(Track(1, null, null, null, false, true), movie.id)

        assertEquals(listOf<String?>("token-b", "token-b"), streams)
        assertEquals(otherUser.account, accountOn(receiver.loads.last().mediaInfo))
        receiver.answerAll()
        report()
        assertEquals(listOf("start token-b", "progress token-b"), sent)
    }

    /** The answer to the start is ignored then: the audio track was the newer load. */
    @Test
    fun `an audio track picked after one that failed is for who started the cast too`() {
        startAsOtherUser()
        answer = emptyList()
        controller.setAudioTrack(Track(1, null, null, null, false, true), movie.id)
        receiver.answerAll()
        streams.clear()
        answer = listOf(source)

        controller.setAudioTrack(Track(2, null, null, null, false, true), movie.id)

        assertEquals(listOf<String?>("token-b"), streams)
        assertEquals(otherUser.account, accountOn(receiver.loads.last().mediaInfo))
    }

    @Test
    fun `an episode queued as another user is reported as them, and the one before is not`() {
        answer = listOf(source)
        restoreOn(otherUser, playing = episodes.first().id)

        val queued = receiver.inserted.single()
        assertEquals(otherUser.account, accountOn(queued.media))
        report(episodes.first().id)
        assertEquals(emptyList(), sent)

        receiver.item = queued
        callback.onMetadataUpdated()
        report(episodes.last().id)

        assertEquals(listOf("start token-b", "progress token-b"), sent)
    }

    @Test
    fun `a cast that could not be read is tried again, but not at every status`() {
        var reads = 0
        onRead = {
            reads++
            if (reads == 1) throw ServerException.Unreachable()
        }
        restoreOn(onA)
        assertNull(controller.currentItem.value)

        repeat(3) { statusUpdated() }
        assertEquals(1, reads)

        ShadowSystemClock.advanceBy(Duration.ofSeconds(5))
        statusUpdated()
        assertEquals(movie.id, controller.currentItem.value?.item?.itemId)
    }

    @Test
    fun `a cast that could not be read is tried again at once on another account`() {
        onRead = { throw ServerException.Unreachable() }
        restoreOn(otherUser)
        onRead = {}

        active.onSameServer { it.copy(accessToken = onA.accessToken, userId = onA.userId) }

        assertEquals(movie.id, controller.currentItem.value?.item?.itemId)
    }

    @Test
    fun `a start is dropped when the account changed while it was prepared`() {
        fun loadsAfter(change: () -> Unit): Int {
            restoreOn(onA)
            answer = listOf(source)
            onRead = change
            controller.playItem(movie.id, "Movie", startFromBeginning = false)
            onRead = {}
            return receiver.loads.size
        }
        val toOther = { active.switchTo(otherUser) }

        assertEquals(1, loadsAfter {})
        assertEquals(1, loadsAfter { active.onSameServer { it.copy(baseUrl = "http://a-lan") } })
        assertEquals(0, loadsAfter(toOther))
        // The item can have been read as the other user, though the first one is back.
        assertEquals(
            0,
            loadsAfter {
                toOther()
                active.switchTo(onA)
            },
        )
    }

    @Test
    fun `on another server the cast is left alone, and picked up when its own is back`() {
        restoreOn(otherServer)
        assertNull(controller.currentItem.value)
        assertEquals(emptyList(), sent)

        active.switchTo(onA)

        assertEquals(movie.id, controller.currentItem.value?.item?.itemId)
        report()
        assertEquals(listOf("start token-a", "progress token-a"), sent)
    }

    private class FakeSession : CastSessionManager {
        override val availability = CastAvailability.AVAILABLE
        override val connectionState = MutableStateFlow(CastConnectionState.CONNECTING)
        override val availableDevices = MutableStateFlow<List<Device>>(emptyList())
        override val connectedDevice = MutableStateFlow<Device?>(null)

        override fun init() {}

        override fun updateDiscovery(activeScan: Boolean) {}

        override fun connect(device: Device) {}

        override fun disconnect() {}

        override fun release() {}
    }
}

/** The Cast SDK's client of a receiver that plays [item]; the real one needs Play Services. */
@Implements(RemoteMediaClient::class)
class ShadowReceiverClient {
    var item: MediaQueueItem? = null
        set(value) {
            field = value
            status = Shadow.newInstanceOf(MediaStatus::class.java)
            Shadow.extract<ShadowReceiverStatus>(status).item = value
        }

    private var status: MediaStatus? = null

    /** What was sent to the receiver, which answers at once: yes, or no without [accepts]. */
    val loads = mutableListOf<MediaLoadRequestData>()
    val inserted = mutableListOf<MediaQueueItem>()
    var accepts = true

    /** When set, the answers to the loads wait here for [answerAll]. */
    var waiting: MutableList<() -> Unit>? = null

    fun answerAll() {
        val answers = waiting.orEmpty().toList()
        waiting = null
        answers.forEach { it() }
    }

    @Implementation
    fun load(request: MediaLoadRequestData): PendingResult<RemoteMediaClient.MediaChannelResult> {
        loads += request
        return Answered(accepts, waiting)
    }

    @Implementation
    fun queueInsertItems(
        items: Array<MediaQueueItem>,
        before: Int,
        customData: JSONObject?,
    ): PendingResult<RemoteMediaClient.MediaChannelResult> {
        inserted += items
        return Answered(true)
    }

    private class Answered(
        private val accepts: Boolean,
        private val waiting: MutableList<() -> Unit>? = null,
    ) : PendingResult<RemoteMediaClient.MediaChannelResult>() {
        private val result =
            object : RemoteMediaClient.MediaChannelResult {
                override fun getStatus() = if (accepts) Status(0) else Status(13)

                override fun getCustomData(): JSONObject? = null

                override fun getMediaError() = null
            }

        override fun await() = result

        override fun await(time: Long, units: TimeUnit) = result

        override fun cancel() = Unit

        override fun isCanceled() = false

        override fun setResultCallback(
            callback: ResultCallback<in RemoteMediaClient.MediaChannelResult>,
        ) {
            waiting?.add { callback.onResult(result) } ?: callback.onResult(result)
        }

        override fun setResultCallback(
            callback: ResultCallback<in RemoteMediaClient.MediaChannelResult>,
            time: Long,
            units: TimeUnit,
        ) = callback.onResult(result)
    }

    @Implementation fun getCurrentItem() = item

    @Implementation fun getMediaStatus() = status

    @Implementation fun getPlayerState() = MediaStatus.PLAYER_STATE_PLAYING

    @Implementation fun isPlaying() = true

    @Implementation fun getApproximateStreamPosition() = 4_000L

    @Implementation fun getStreamDuration() = 720_000L

    @Implementation
    fun addProgressListener(listener: RemoteMediaClient.ProgressListener?, periodMs: Long) = true

    @Implementation fun removeProgressListener(listener: RemoteMediaClient.ProgressListener?) = Unit
}

@Implements(MediaStatus::class)
class ShadowReceiverStatus {
    var item: MediaQueueItem? = null

    @Implementation fun getPlayerState() = MediaStatus.PLAYER_STATE_PLAYING

    @Implementation fun getCurrentItemId() = 1

    @Implementation fun getQueueItemById(id: Int) = item

    @Implementation fun getQueueItems() = listOfNotNull(item)

    @Implementation fun getMediaInfo() = item?.media

    @Implementation fun getActiveTrackIds(): LongArray? = null

    @Implementation fun getLoadingItemId() = 0
}
