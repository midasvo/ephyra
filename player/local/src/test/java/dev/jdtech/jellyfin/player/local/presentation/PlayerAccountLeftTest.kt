package dev.jdtech.jellyfin.player.local.presentation

import android.os.Looper
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import dev.jdtech.jellyfin.application.catalog.port.ItemCatalog
import dev.jdtech.jellyfin.application.log.port.AppLog
import dev.jdtech.jellyfin.application.log.service.PlaybackLog
import dev.jdtech.jellyfin.application.playback.port.PlaybackMedia
import dev.jdtech.jellyfin.application.playback.port.PlaybackReports
import dev.jdtech.jellyfin.application.playback.port.SeriesTrackPreferences
import dev.jdtech.jellyfin.application.playback.service.LastReports
import dev.jdtech.jellyfin.application.playback.service.PlaybackEvents
import dev.jdtech.jellyfin.application.playback.service.PlaybackReporter
import dev.jdtech.jellyfin.di.AppPreferencesMediaSegmentSettings
import dev.jdtech.jellyfin.di.AppPreferencesStillWatchingSettings
import dev.jdtech.jellyfin.domain.common.model.ItemId
import dev.jdtech.jellyfin.domain.common.model.asString
import dev.jdtech.jellyfin.domain.common.model.toItemId
import dev.jdtech.jellyfin.domain.common.model.toServerId
import dev.jdtech.jellyfin.domain.common.model.toUserId
import dev.jdtech.jellyfin.domain.playback.model.PlayerEngineId
import dev.jdtech.jellyfin.domain.server.port.ActiveServer
import dev.jdtech.jellyfin.domain.server.port.ActiveServerHolder
import dev.jdtech.jellyfin.http.MediaHttpClient
import dev.jdtech.jellyfin.player.local.AndroidPlayerDevice
import dev.jdtech.jellyfin.player.local.AndroidPlayerTexts
import dev.jdtech.jellyfin.player.local.DeviceSubtitleFiles
import dev.jdtech.jellyfin.player.local.PlaybackSessionStore
import dev.jdtech.jellyfin.player.local.domain.playlistManager
import dev.jdtech.jellyfin.player.local.domain.resolvePlayback
import dev.jdtech.jellyfin.player.local.engine.EnginePlayer
import dev.jdtech.jellyfin.player.local.engine.PlayerEngine
import dev.jdtech.jellyfin.player.local.engine.PlayerEngineConfig
import dev.jdtech.jellyfin.settings.domain.AppPreferences
import dev.jdtech.jellyfin.settings.presentation.enums.AppVariant
import dev.jdtech.jellyfin.testing.FakeCurrentAccount
import dev.jdtech.jellyfin.testing.FakeNetworkConnectivity
import dev.jdtech.jellyfin.testing.FakeNetworkSignals
import dev.jdtech.jellyfin.testing.FakePlayerSettings
import dev.jdtech.jellyfin.testing.fakeRole
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.OkHttpClient
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.junit.jupiter.RobolectricExtension

/**
 * #1437: the real [PlayerViewModel] in its [PlaybackSessionStore], when another server or user is
 * put on while a movie plays: it stops, its stop goes to the account it was started with, and the
 * session is released when no player screen is there to close itself.
 */
@ExtendWith(RobolectricExtension::class)
@Config(sdk = [34])
class PlayerAccountLeftTest {
    private val movie = "0b0e4e6f1c8a4d1f9a3b2c1d0e9f8a7b".toItemId()
    private val onA =
        ActiveServer("jellyfin", "a".toServerId(), "http://a", "token-a", "alice".toUserId())
    private val active = ActiveServerHolder(onA)
    private val store = PlaybackSessionStore()
    private val player = MoviePlayer(movie)
    private val stops = mutableListOf<String>()
    private lateinit var viewModel: PlayerViewModel

    private val reports =
        object : PlaybackReports {
            override suspend fun postPlaybackStart(
                itemId: ItemId,
                positionTicks: Long?,
                transcoded: Boolean,
                playedOn: ActiveServer?,
            ) = Unit

            override suspend fun postPlaybackProgress(
                itemId: ItemId,
                positionTicks: Long,
                isPaused: Boolean,
                transcoded: Boolean,
                playedOn: ActiveServer?,
            ) = Unit

            override suspend fun postPlaybackStop(
                itemId: ItemId,
                positionTicks: Long,
                playedPercentage: Int?,
                playedOn: ActiveServer?,
            ) {
                stops += "${playedOn?.accessToken} ${positionTicks / 10_000}"
            }
        }

    @BeforeEach
    fun play() {
        val factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T = viewModel() as T
            }
        viewModel = ViewModelProvider(store, factory)[PlayerViewModel::class.java]
        viewModel.onMediaItemTransition(
            player.currentMediaItem,
            Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED,
        )
        idle()
    }

    @AfterEach
    fun close() {
        store.clear()
        idle()
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun viewModel(): PlayerViewModel {
        val application = RuntimeEnvironment.getApplication()
        val preferences = AppPreferences(application.getSharedPreferences("account-left", 0))
        val media = fakeRole<PlaybackMedia> { _, _, _ -> null }
        val trackPreferences = fakeRole<SeriesTrackPreferences> { _, _, _ -> null }
        val settings = FakePlayerSettings()
        val events = PlaybackEvents()
        val engine =
            object : PlayerEngine {
                override val id = PlayerEngineId.EXOPLAYER

                override fun create(config: PlayerEngineConfig) =
                    object : EnginePlayer {
                        override val player: Player = this@PlayerAccountLeftTest.player

                        override fun setSubtitleDelayMs(delayMs: Int) = Unit
                    }
            }
        return PlayerViewModel(
            device = AndroidPlayerDevice(application),
            texts = AndroidPlayerTexts(application),
            mediaSessions = AndroidPlayerMediaSessions(application),
            playlistManager =
                playlistManager(
                    fakeRole<ItemCatalog> { _, _, _ -> null },
                    trackPreferences,
                    media,
                    settings,
                ),
            media = media,
            savedTrackPreferences = trackPreferences,
            account = FakeCurrentAccount(),
            playerSettings = settings,
            stillWatchingSettings = AppPreferencesStillWatchingSettings(preferences),
            segmentSettings = AppPreferencesMediaSegmentSettings(preferences),
            savedStateHandle = SavedStateHandle(),
            playbackEvents = events,
            sessionStore = store,
            mediaHttpClient = MediaHttpClient { OkHttpClient() },
            appVariant = AppVariant.PHONE,
            engines = mapOf(PlayerEngineId.EXOPLAYER to engine),
            playbackReporter =
                PlaybackReporter(
                    reports,
                    events,
                    CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
                    Dispatchers.Unconfined,
                    AppLog.NONE,
                    active,
                    LastReports(),
                ),
            resolvePlayback = resolvePlayback(media, settings),
            networkSignals = FakeNetworkSignals(),
            connectivity = FakeNetworkConnectivity(),
            playbackLog = PlaybackLog(),
            deviceSubtitleFiles = fakeRole<DeviceSubtitleFiles> { _, _, _ -> Unit },
        )
    }

    @Test
    fun `without a player screen the video stops, reports to its account and is released`() {
        active.switchTo(onA.copy(serverId = "b".toServerId(), accessToken = "token-b"))
        idle()

        assertTrue(player.wasPaused)
        assertEquals(listOf("token-a 60000"), stops)
        assertTrue(player.isReleased)
        assertFalse(store.hasSession)
    }

    @Test
    fun `an attached player screen is told to close, and releases the player itself`() {
        store.onUiAttached()

        active.onSameServer { it.copy(accessToken = "token-b", userId = "bob".toUserId()) }
        idle()

        assertTrue(player.wasPaused)
        assertTrue(viewModel.accountLeft.value)
        assertFalse(player.isReleased)
        assertTrue(store.hasSession)

        store.clear()
        idle()
        assertTrue(player.isReleased)
        assertEquals(listOf("token-a 60000"), stops)
    }

    @Test
    fun `another address and token of the same account change nothing`() {
        active.onSameServer { it.copy(baseUrl = "http://a.local", accessToken = "token-a2") }
        idle()

        assertFalse(player.wasPaused)
        assertFalse(viewModel.accountLeft.value)
        assertTrue(store.hasSession)
        assertEquals(emptyList(), stops)
    }

    /** One minute into a movie of ten, playing. */
    private class MoviePlayer(itemId: ItemId) : SimpleBasePlayer(Looper.getMainLooper()) {
        var wasPaused = false
        var isReleased = false

        private val movie =
            MediaItemData.Builder("movie")
                .setMediaItem(MediaItem.Builder().setMediaId(itemId.asString()).build())
                .setDurationUs(600_000 * C.MICROS_PER_SECOND / C.MILLIS_PER_SECOND)
                .build()

        override fun getState(): State =
            State.Builder()
                .setAvailableCommands(Player.Commands.Builder().addAllCommands().build())
                .setPlaylist(listOf(movie))
                .setContentPositionMs { 60_000L }
                .setPlaybackState(if (isReleased) STATE_IDLE else STATE_READY)
                .setPlayWhenReady(!wasPaused, PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
                .build()

        override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
            if (!playWhenReady) wasPaused = true
            return Futures.immediateVoidFuture()
        }

        override fun handleRelease(): ListenableFuture<*> {
            isReleased = true
            return Futures.immediateVoidFuture()
        }
    }
}
