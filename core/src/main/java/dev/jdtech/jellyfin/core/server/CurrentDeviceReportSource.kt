package dev.jdtech.jellyfin.core.server

import dev.jdtech.jellyfin.domain.playback.model.DeviceDecoders
import dev.jdtech.jellyfin.domain.playback.port.DeviceReportSource
import dev.jdtech.jellyfin.domain.server.model.ServerType
import dev.jdtech.jellyfin.domain.server.port.ActiveServerHolder
import dev.jdtech.jellyfin.domain.server.port.UnsupportedServerTypeException

/**
 * #1366: the [DeviceReportSource] of the server in use. For a type without an adapter it throws
 * [UnsupportedServerTypeException], which the About screen shows as a failed export.
 */
class CurrentDeviceReportSource(
    private val sources: Map<ServerType, DeviceReportSource>,
    private val active: ActiveServerHolder,
) : DeviceReportSource {
    override suspend fun buildJson(
        appVersion: String,
        buildType: String,
        transcodeDolbyVision: Boolean,
        directPlayDolbyVision: Boolean,
        decoders: DeviceDecoders,
    ): String {
        val storedType = active.value.type
        val source =
            sources.forStoredType(storedType)
                ?: throw UnsupportedServerTypeException(storedType ?: ServerType.JELLYFIN.value)
        return source.buildJson(
            appVersion = appVersion,
            buildType = buildType,
            transcodeDolbyVision = transcodeDolbyVision,
            directPlayDolbyVision = directPlayDolbyVision,
            decoders = decoders,
        )
    }
}
