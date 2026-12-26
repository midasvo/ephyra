package dev.jdtech.jellyfin.player.cast

import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaQueueItem
import com.google.android.gms.cast.MediaStatus
import com.google.android.gms.cast.framework.media.RemoteMediaClient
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
                    return emptyList()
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

    /** The app starts on [server] with the receiver playing the movie of [onA]. */
    private fun restoreOn(server: ActiveServer) {
        active = ActiveServerHolder(server)
        val application = RuntimeEnvironment.getApplication()
        val catalog =
            fakeRole<ItemCatalog> { _, method, _ ->
                if (method.kotlinName == "getItem" || method.kotlinName == "getMovie") movie
                else null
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
        Shadow.extract<ShadowReceiverClient>(client).item = castOfA()
        controller.javaClass.getDeclaredField("remoteMediaClient").apply {
            isAccessible = true
            set(controller, client)
        }
        statusUpdated()
    }

    private fun statusUpdated() {
        val callback =
            controller.javaClass.getDeclaredField("remoteMediaClientCallback").let {
                it.isAccessible = true
                it.get(controller) as RemoteMediaClient.Callback
            }
        callback.onStatusUpdated()
    }

    private fun castOfA(): MediaQueueItem {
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
                        .put("itemId", movie.id.asString())
                        .put(CastCustomData.KEY, data.encode()),
                )
                .build()
        return MediaQueueItem.Builder(media).build()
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

    private fun report() {
        controller.send(listOf(CastReport.Progress(movie.id, 4_000L, isPaused = false)))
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

    @Implementation fun getMediaInfo() = item?.media

    @Implementation fun getActiveTrackIds(): LongArray? = null

    @Implementation fun getLoadingItemId() = 0
}
