package dev.jdtech.jellyfin.core.server

import dev.jdtech.jellyfin.domain.playback.model.DeviceDecoders
import dev.jdtech.jellyfin.domain.playback.model.ProbedCodecs
import dev.jdtech.jellyfin.domain.playback.port.DeviceReportSource
import dev.jdtech.jellyfin.domain.server.model.ServerType
import dev.jdtech.jellyfin.domain.server.port.ActiveServer
import dev.jdtech.jellyfin.domain.server.port.ActiveServerHolder
import dev.jdtech.jellyfin.domain.server.port.UnsupportedServerTypeException
import dev.jdtech.jellyfin.http.MediaHttpClient
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.jupiter.api.Test

/** #1366: the media client and the device report are the ones of the active type's adapter. */
class CurrentPlayerAndReportPortsTest {
    private val active = ActiveServerHolder()

    private fun use(type: String?) = active.switchTo(ActiveServer(type = type))

    @Test
    fun `the media client is the active type's`() {
        val jellyfin = OkHttpClient()
        val emby = OkHttpClient()
        val current =
            CurrentMediaHttpClient(
                mapOf(
                    ServerType.JELLYFIN to MediaHttpClient { jellyfin },
                    ServerType.EMBY to MediaHttpClient { emby },
                ),
                active,
            )

        assertSame(jellyfin, current.client())
        use("emby")
        assertSame(emby, current.client())
        use("jellyfin")
        assertSame(jellyfin, current.client())
    }

    @Test
    fun `a type without an adapter gets a plain media client, for the downloads`() {
        val jellyfin = OkHttpClient()
        val current =
            CurrentMediaHttpClient(
                mapOf(ServerType.JELLYFIN to MediaHttpClient { jellyfin }),
                active,
            )

        for (type in listOf("emby", "plex")) {
            use(type)
            assertNotSame(jellyfin, current.client())
            assertSame(current.client(), current.client())
        }
    }

    @Test
    fun `the device report is the active type's, with what was asked`() = runBlocking {
        val current =
            CurrentDeviceReportSource(
                mapOf(
                    ServerType.JELLYFIN to Report("jellyfin"),
                    ServerType.EMBY to Report("emby"),
                ),
                active,
            )

        assertEquals("jellyfin 1.0 debug true false", current.build())
        use("emby")
        assertEquals("emby 1.0 debug true false", current.build())
    }

    @Test
    fun `a type without an adapter fails the device report`() = runBlocking {
        val current =
            CurrentDeviceReportSource(mapOf(ServerType.JELLYFIN to Report("jellyfin")), active)

        for (type in listOf("emby", "plex")) {
            use(type)
            val failure = assertFailsWith<UnsupportedServerTypeException> { current.build() }
            assertEquals(type, failure.storedType)
        }
    }

    private suspend fun DeviceReportSource.build() =
        buildJson(
            appVersion = "1.0",
            buildType = "debug",
            transcodeDolbyVision = true,
            directPlayDolbyVision = false,
            decoders = DeviceDecoders(ProbedCodecs.EMPTY, displaySupportsDolbyVision = false),
        )

    private class Report(private val name: String) : DeviceReportSource {
        override suspend fun buildJson(
            appVersion: String,
            buildType: String,
            transcodeDolbyVision: Boolean,
            directPlayDolbyVision: Boolean,
            decoders: DeviceDecoders,
        ) = "$name $appVersion $buildType $transcodeDolbyVision $directPlayDolbyVision"
    }
}
