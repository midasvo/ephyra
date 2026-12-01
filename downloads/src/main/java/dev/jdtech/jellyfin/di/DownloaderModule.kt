package dev.jdtech.jellyfin.di

import android.app.Application
import android.content.Context
import androidx.work.WorkManager
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.jdtech.jellyfin.core.presentation.downloader.DownloadQueue
import dev.jdtech.jellyfin.core.presentation.downloader.SmartDownloads
import dev.jdtech.jellyfin.repository.CurrentAccount
import dev.jdtech.jellyfin.repository.CurrentServerId
import dev.jdtech.jellyfin.repository.DataChangeEvents
import dev.jdtech.jellyfin.repository.DownloadDeleter
import dev.jdtech.jellyfin.repository.DownloadList
import dev.jdtech.jellyfin.repository.DownloadMediaStreams
import dev.jdtech.jellyfin.repository.DownloadQueuePort
import dev.jdtech.jellyfin.repository.DownloadSegmentsAndTrickplay
import dev.jdtech.jellyfin.repository.DownloadSettings
import dev.jdtech.jellyfin.repository.DownloadSources
import dev.jdtech.jellyfin.repository.DownloadUserData
import dev.jdtech.jellyfin.repository.DownloadedItemRows
import dev.jdtech.jellyfin.repository.ItemCatalog
import dev.jdtech.jellyfin.repository.PlaybackMedia
import dev.jdtech.jellyfin.repository.QueuedDownloads
import dev.jdtech.jellyfin.repository.ServerAvailability
import dev.jdtech.jellyfin.repository.SmartDownloadChecker
import dev.jdtech.jellyfin.utils.Downloader
import dev.jdtech.jellyfin.utils.DownloaderImpl
import dev.jdtech.jellyfin.utils.NetworkConnectivity
import dev.jdtech.jellyfin.utils.download.DownloadTexts
import dev.jdtech.jellyfin.utils.download.MediaDownloadEngine
import javax.inject.Provider
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

@Module
@InstallIn(SingletonComponent::class)
object DownloaderModule {
    @Singleton
    @Provides
    fun provideDownloader(
        application: Application,
        downloadList: DownloadList,
        itemRows: DownloadedItemRows,
        downloadSources: DownloadSources,
        downloadStreams: DownloadMediaStreams,
        segmentsAndTrickplay: DownloadSegmentsAndTrickplay,
        downloadUserData: DownloadUserData,
        queuedDownloads: QueuedDownloads,
        catalog: Provider<ItemCatalog>,
        media: Provider<PlaybackMedia>,
        account: Provider<CurrentAccount>,
        settings: DownloadSettings,
        currentServerId: CurrentServerId,
        workManagerProvider: Provider<WorkManager>,
        engine: MediaDownloadEngine,
        texts: DownloadTexts,
        dataChanges: DataChangeEvents,
    ): Downloader {
        return DownloaderImpl(
            application,
            downloadList,
            itemRows,
            downloadSources,
            downloadStreams,
            segmentsAndTrickplay,
            downloadUserData,
            queuedDownloads,
            catalog,
            media,
            account,
            settings,
            currentServerId,
            workManagerProvider,
            engine,
            texts,
            dataChanges,
        )
    }

    /**
     * #970, ADR 0003 step 4: the queue with the real clocks, `Dispatchers.IO` and a scope of its
     * own that lives as long as the app. The tests pass virtual ones instead.
     */
    @Singleton
    @Provides
    fun provideDownloadQueue(
        downloader: Downloader,
        settings: DownloadSettings,
        downloadSources: DownloadSources,
        @ApplicationContext context: Context,
        texts: DownloadTexts,
        dataChanges: DataChangeEvents,
        connectivity: NetworkConnectivity,
        serverAvailability: ServerAvailability,
    ): DownloadQueue =
        DownloadQueue(
            downloader = downloader,
            settings = settings,
            downloadSources = downloadSources,
            context = context,
            texts = texts,
            dataChanges = dataChanges,
            connectivity = connectivity,
            serverAvailability = serverAvailability,
            wallClock = System::currentTimeMillis,
            monotonicClock = System::nanoTime,
            io = Dispatchers.IO,
            scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
        )

    @Provides fun provideDownloadDeleter(downloader: Downloader): DownloadDeleter = downloader

    @Provides fun provideDownloadQueuePort(queue: DownloadQueue): DownloadQueuePort = queue

    @Provides
    fun provideSmartDownloadChecker(smartDownloads: SmartDownloads): SmartDownloadChecker =
        smartDownloads
}
