package dev.jdtech.jellyfin.di

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dev.jdtech.jellyfin.core.server.CurrentDeviceReportSource
import dev.jdtech.jellyfin.core.server.CurrentImages
import dev.jdtech.jellyfin.core.server.CurrentMediaHttpClient
import dev.jdtech.jellyfin.core.server.CurrentMediaServer
import dev.jdtech.jellyfin.core.server.CurrentServerSession
import dev.jdtech.jellyfin.core.server.ServerConnectors
import dev.jdtech.jellyfin.domain.catalog.port.ImagePort
import dev.jdtech.jellyfin.domain.playback.port.DeviceReportSource
import dev.jdtech.jellyfin.domain.server.model.ServerType
import dev.jdtech.jellyfin.domain.server.port.ActiveServerHolder
import dev.jdtech.jellyfin.domain.server.port.MediaServer
import dev.jdtech.jellyfin.domain.server.port.ServerConnector
import dev.jdtech.jellyfin.domain.server.port.ServerSession
import dev.jdtech.jellyfin.http.MediaHttpClient
import javax.inject.Singleton

/**
 * #770: the selectors between the app and the server adapters. Each adapter puts its [MediaServer]
 * and [ServerConnector] into a map by its [ServerType] (`JellyfinServerModule`); the rest of the
 * app injects the [MediaServer] and the [ServerConnectors] from here. #1366: so do its
 * [ServerSession], [MediaHttpClient] and [DeviceReportSource].
 */
@Module
@InstallIn(SingletonComponent::class)
object ServerModule {
    /**
     * #899: the holder comes with the saved session already on it ([ApiModule]), so the type is
     * there before the first request.
     */
    @Singleton
    @Provides
    fun provideMediaServer(
        servers: Map<ServerType, @JvmSuppressWildcards MediaServer>,
        active: ActiveServerHolder,
    ): MediaServer = CurrentMediaServer(servers, active)

    /** #1367: for the image loaders and the TV screens, which outlive a switch of server. */
    @Singleton
    @Provides
    fun provideImagePort(server: MediaServer): ImagePort = CurrentImages(server)

    /**
     * #1366: one for the whole app; its flows and its request watcher follow a switch of server.
     */
    @Singleton
    @Provides
    fun provideServerSession(
        sessions: Map<ServerType, @JvmSuppressWildcards ServerSession>,
        active: ActiveServerHolder,
    ): ServerSession = CurrentServerSession(sessions, active)

    @Singleton
    @Provides
    fun provideMediaHttpClient(
        clients: Map<ServerType, @JvmSuppressWildcards MediaHttpClient>,
        active: ActiveServerHolder,
    ): MediaHttpClient = CurrentMediaHttpClient(clients, active)

    @Singleton
    @Provides
    fun provideDeviceReportSource(
        sources: Map<ServerType, @JvmSuppressWildcards DeviceReportSource>,
        active: ActiveServerHolder,
    ): DeviceReportSource = CurrentDeviceReportSource(sources, active)

    @Singleton
    @Provides
    fun provideServerConnectors(
        connectors: Map<ServerType, @JvmSuppressWildcards ServerConnector>,
    ): ServerConnectors = ServerConnectors(connectors)
}
