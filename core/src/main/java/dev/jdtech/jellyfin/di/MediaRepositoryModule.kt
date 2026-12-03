package dev.jdtech.jellyfin.di

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dev.jdtech.jellyfin.domain.ports.DeviceCodecs
import dev.jdtech.jellyfin.domain.ports.MediaServer
import dev.jdtech.jellyfin.repository.CurrentAccount
import dev.jdtech.jellyfin.repository.CurrentServerId
import dev.jdtech.jellyfin.repository.DownloadSegmentsAndTrickplay
import dev.jdtech.jellyfin.repository.DownloadUserData
import dev.jdtech.jellyfin.repository.DownloadedFiles
import dev.jdtech.jellyfin.repository.ItemCatalog
import dev.jdtech.jellyfin.repository.ItemExtras
import dev.jdtech.jellyfin.repository.ItemLists
import dev.jdtech.jellyfin.repository.KnownServerState
import dev.jdtech.jellyfin.repository.MediaRepositoryImpl
import dev.jdtech.jellyfin.repository.NextUpMaxDays
import dev.jdtech.jellyfin.repository.PlaybackMedia
import dev.jdtech.jellyfin.repository.PlaybackReports
import dev.jdtech.jellyfin.repository.ResumeThresholdsStore
import dev.jdtech.jellyfin.repository.SeriesTrackPreferences
import dev.jdtech.jellyfin.repository.StoredItemLists
import dev.jdtech.jellyfin.repository.StoredItemSources
import dev.jdtech.jellyfin.repository.StoredItems
import dev.jdtech.jellyfin.repository.StoredLibraryNames
import dev.jdtech.jellyfin.repository.StoredTrackPreferences
import dev.jdtech.jellyfin.repository.StoredUsers
import dev.jdtech.jellyfin.repository.UserDataSyncRequester
import dev.jdtech.jellyfin.repository.UserDataUpdates
import dev.jdtech.jellyfin.utils.TimberFallbackLog
import dev.jdtech.jellyfin.utils.TimberRepositoryLog
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers

/**
 * The repository over the server in use and the stores (#899; #966: here, since the repository is
 * in `application` and `data` is Room only). It takes the server's parts through [MediaServer]
 * (`ServerModule`: the adapter of the active server's type), the store roles `DatabaseModule` in
 * `data` binds, and what `core` binds: [UserDataSyncRequester] (the user data sync),
 * [KnownServerState] (the server reachability), [StoredLibraryNames] (the app's strings) and, #918,
 * what it reads of the settings ([CurrentServerId], [NextUpMaxDays], [ResumeThresholdsStore]). It
 * logs to Timber, runs its I/O on `Dispatchers.IO` and reads the system clock (#1104: given here,
 * since `application` names neither, R26).
 */
@Module
@InstallIn(SingletonComponent::class)
object MediaRepositoryModule {

    @Singleton
    @Provides
    fun provideMediaRepositoryImpl(
        server: MediaServer,
        storedItems: StoredItems,
        storedLists: StoredItemLists,
        storedSources: StoredItemSources,
        storedSegments: DownloadSegmentsAndTrickplay,
        storedUserData: DownloadUserData,
        trackPreferences: StoredTrackPreferences,
        storedUsers: StoredUsers,
        downloadedFiles: DownloadedFiles,
        currentServerId: CurrentServerId,
        nextUpMaxDays: NextUpMaxDays,
        resumeThresholds: ResumeThresholdsStore,
        syncRequester: UserDataSyncRequester,
        knownServerState: KnownServerState,
        storedLibraryNames: StoredLibraryNames,
        deviceCodecs: DeviceCodecs,
    ): MediaRepositoryImpl =
        MediaRepositoryImpl(
            server = server,
            storedItems = storedItems,
            storedLists = storedLists,
            storedSources = storedSources,
            storedSegments = storedSegments,
            storedUserData = storedUserData,
            trackPreferences = trackPreferences,
            storedUsers = storedUsers,
            downloadedFiles = downloadedFiles,
            currentServer = currentServerId,
            nextUpMaxDays = nextUpMaxDays,
            resumeThresholds = resumeThresholds,
            io = Dispatchers.IO,
            clock = System::currentTimeMillis,
            syncRequester = syncRequester,
            knownServerState = knownServerState,
            storedLibraryNames = storedLibraryNames,
            fallbackLog = TimberFallbackLog,
            log = TimberRepositoryLog,
            deviceCodecs = deviceCodecs,
        )

    // #967: one repository, bound as each of its roles. Each binding hands out the one instance
    // above, which holds the play sessions and the resume settings. CE (#281): downloaded items
    // fall back to the stores when the server is away.

    @Provides fun provideCurrentAccount(impl: MediaRepositoryImpl): CurrentAccount = impl

    @Provides fun provideItemCatalog(impl: MediaRepositoryImpl): ItemCatalog = impl

    @Provides fun provideItemLists(impl: MediaRepositoryImpl): ItemLists = impl

    @Provides fun provideItemExtras(impl: MediaRepositoryImpl): ItemExtras = impl

    @Provides fun provideUserDataUpdates(impl: MediaRepositoryImpl): UserDataUpdates = impl

    @Provides
    fun provideSeriesTrackPreferences(impl: MediaRepositoryImpl): SeriesTrackPreferences = impl

    @Provides fun providePlaybackMedia(impl: MediaRepositoryImpl): PlaybackMedia = impl

    @Provides fun providePlaybackReports(impl: MediaRepositoryImpl): PlaybackReports = impl
}
