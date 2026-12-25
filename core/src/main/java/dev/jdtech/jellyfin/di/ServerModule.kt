package dev.jdtech.jellyfin.di

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dev.jdtech.jellyfin.core.server.CurrentImages
import dev.jdtech.jellyfin.core.server.CurrentMediaServer
import dev.jdtech.jellyfin.core.server.ServerConnectors
import dev.jdtech.jellyfin.domain.catalog.port.ImagePort
import dev.jdtech.jellyfin.domain.server.model.ServerType
import dev.jdtech.jellyfin.domain.server.port.ActiveServerHolder
import dev.jdtech.jellyfin.domain.server.port.MediaServer
import dev.jdtech.jellyfin.domain.server.port.ServerConnector
import javax.inject.Singleton

/**
 * #770: the selectors between the app and the server adapters. Each adapter puts its [MediaServer]
 * and [ServerConnector] into a map by its [ServerType] (`JellyfinServerModule`); the rest of the
 * app injects the [MediaServer] and the [ServerConnectors] from here.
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

    @Singleton
    @Provides
    fun provideServerConnectors(
        connectors: Map<ServerType, @JvmSuppressWildcards ServerConnector>,
    ): ServerConnectors = ServerConnectors(connectors)
}
