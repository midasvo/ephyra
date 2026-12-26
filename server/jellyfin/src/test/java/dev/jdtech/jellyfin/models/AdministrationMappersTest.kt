package dev.jdtech.jellyfin.models

import android.app.Application
import dev.jdtech.jellyfin.domain.common.model.ServerStreamId
import dev.jdtech.jellyfin.domain.common.model.toUserId
import dev.jdtech.jellyfin.domain.server.model.LibraryScan
import dev.jdtech.jellyfin.domain.server.model.ServerStorage
import dev.jdtech.jellyfin.domain.server.model.ServerStream
import dev.jdtech.jellyfin.domain.server.model.StreamDelivery
import dev.jdtech.jellyfin.domain.server.model.TranscodeReason
import dev.jdtech.jellyfin.domain.server.model.UserPermissions
import dev.jdtech.jellyfin.server.jellyfin.mappers.toLibraryScan
import dev.jdtech.jellyfin.server.jellyfin.mappers.toServerStorage
import dev.jdtech.jellyfin.server.jellyfin.mappers.toServerStream
import dev.jdtech.jellyfin.server.jellyfin.mappers.toUserPermissions
import dev.jdtech.jellyfin.server.jellyfin.mappers.user
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.serialization.json.Json
import org.jellyfin.sdk.model.api.FolderStorageDto
import org.jellyfin.sdk.model.api.LibraryStorageDto
import org.jellyfin.sdk.model.api.SessionInfoDto
import org.jellyfin.sdk.model.api.SystemStorageDto
import org.jellyfin.sdk.model.api.TaskInfo
import org.jellyfin.sdk.model.api.TaskState
import org.jellyfin.sdk.model.api.UserPolicy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.annotation.Config
import org.robolectric.junit.jupiter.RobolectricExtension

/** #1379: the server's administration in our types. Robolectric for the image URLs. */
@ExtendWith(RobolectricExtension::class)
@Config(sdk = [34], application = Application::class)
class AdministrationMappersTest {
    private val json = Json { ignoreUnknownKeys = true }

    private fun stream(
        item: String? = MOVIE,
        playMethod: String = "DirectPlay",
        transcoding: String? = null,
    ): ServerStream? = session(item, playMethod, transcoding).toServerStream("https://jf.example")

    private fun session(
        item: String? = MOVIE,
        playMethod: String = "DirectPlay",
        transcoding: String? = null,
        userName: String = "Robin",
    ): SessionInfoDto {
        val parts =
            listOfNotNull(
                """"Id":"session"""",
                """"UserId":"$USER"""",
                """"UserName":"$userName"""",
                """"DeviceName":"TV"""",
                """"Client":"Ephyra"""",
                """"LastActivityDate":"2026-12-25T18:00:00"""",
                """"LastPlaybackCheckIn":"2026-12-25T18:00:00"""",
                """"IsActive":true""",
                """"SupportsMediaControl":false""",
                """"SupportsRemoteControl":true""",
                """"HasCustomDeviceName":false""",
                """"PlayableMediaTypes":[]""",
                """"SupportedCommands":[]""",
                """"PlayState":{"CanSeek":true,"IsPaused":true,"IsMuted":false,""" +
                    """"RepeatMode":"RepeatNone","PlaybackOrder":"Default",""" +
                    """"PositionTicks":10,"PlayMethod":"$playMethod"}""",
                item?.let { """"NowPlayingItem":$it""" },
                transcoding?.let { """"TranscodingInfo":$it""" },
            )
        return json.decodeFromString(
            SessionInfoDto.serializer(),
            parts.joinToString(",", "{", "}"),
        )
    }

    private fun transcoding(videoDirect: Boolean, audioDirect: Boolean) =
        """{"IsVideoDirect":$videoDirect,"IsAudioDirect":$audioDirect,"Bitrate":4000000,""" +
            """"VideoCodec":"h264","TranscodeReasons":["AudioCodecNotSupported"]}"""

    @Test
    fun `a device that plays nothing is no stream`() {
        assertNull(stream(item = null))
    }

    @Test
    fun `a device that plays nothing still has its user, and one without a name has nobody`() {
        assertEquals(USER.toUserId(), session(item = null).user())
        assertNull(session(item = null, userName = "").user())
    }

    @Test
    fun `an episode has its show, its numbers and the show's poster`() {
        val stream = assertNotNull(stream(item = EPISODE))

        assertEquals(ServerStreamId("session"), stream.id)
        assertEquals("Pilot", stream.title)
        assertEquals("Example Show", stream.showName)
        assertEquals(1 to 3, stream.seasonNumber to stream.episodeNumber)
        assertEquals("https://jf.example/items/$SHOW/Images/Primary?tag=poster", stream.posterUrl)
        assertEquals(0.5f, stream.progress)
        assertEquals(true, stream.paused)
        assertEquals(true, stream.canStop)
        assertEquals(false, stream.canShowMessages)
    }

    @Test
    fun `how a stream is delivered follows what the server converts`() {
        assertEquals(StreamDelivery.DIRECT_PLAY, stream()?.delivery)
        assertEquals(StreamDelivery.DIRECT_PLAY, stream(playMethod = "DirectStream")?.delivery)
        assertEquals(StreamDelivery.TRANSCODE, stream(playMethod = "Transcode")?.delivery)

        fun converted(videoDirect: Boolean, audioDirect: Boolean) =
            stream(
                    playMethod = "Transcode",
                    transcoding = transcoding(videoDirect, audioDirect),
                )
                ?.delivery

        assertEquals(StreamDelivery.REMUX, converted(videoDirect = true, audioDirect = true))
        assertEquals(StreamDelivery.TRANSCODE, converted(videoDirect = true, audioDirect = false))
        assertEquals(StreamDelivery.TRANSCODE, converted(videoDirect = false, audioDirect = true))
    }

    @Test
    fun `a transcode has its reasons as the server's codes`() {
        val transcode =
            stream(playMethod = "Transcode", transcoding = transcoding(false, false))?.transcode

        assertEquals(listOf(TranscodeReason("AudioCodecNotSupported")), transcode?.reasons)
        assertEquals(4_000_000, transcode?.bitrate)
    }

    private fun folder(device: String?, free: Long, used: Long, path: String = "/$device/$free") =
        FolderStorageDto(path = path, freeSpace = free, usedSpace = used, deviceId = device)

    private fun storage(vararg folders: FolderStorageDto): ServerStorage? {
        val own = folder("own", 1, 1)
        return SystemStorageDto(
                programDataFolder = own,
                webFolder = own,
                imageCacheFolder = own,
                cacheFolder = own,
                logFolder = own,
                internalMetadataFolder = own,
                transcodingTempFolder = own,
                libraries =
                    folders.map {
                        LibraryStorageDto(
                            id = java.util.UUID(0, 1),
                            name = "Library",
                            folders = listOf(it),
                        )
                    },
            )
            .toServerStorage()
    }

    @Test
    fun `the disks of the libraries count once each`() {
        assertEquals(
            ServerStorage(freeBytes = 500, totalBytes = 3_000),
            storage(
                folder("a", free = 300, used = 700),
                folder("a", free = 300, used = 700, path = "/a/other"),
                folder("b", free = 200, used = 1_800),
            ),
        )
    }

    @Test
    fun `two mounts of one disk in a container count once`() {
        // Written to between the two reads.
        assertEquals(
            ServerStorage(freeBytes = 400_000, totalBytes = 1_000_000),
            storage(
                folder("/media", free = 400_000, used = 600_000),
                folder("/config", free = 399_990, used = 600_010),
            ),
        )
    }

    @Test
    fun `two drives of one size on Windows count each`() {
        assertEquals(
            ServerStorage(freeBytes = 800_000, totalBytes = 2_000_000),
            storage(
                folder("D:\\", free = 400_000, used = 600_000),
                folder("E:\\", free = 400_000, used = 600_000),
            ),
        )
    }

    @Test
    fun `a drive counts once, however its letter is written`() {
        assertEquals(
            ServerStorage(freeBytes = 400_000, totalBytes = 1_000_000),
            storage(
                folder("D:\\", free = 400_000, used = 600_000),
                folder("d:\\", free = 400_000, used = 600_000),
            ),
        )
    }

    @Test
    fun `two mounted disks of one size and fill count once, a known limit`() {
        // The answer is the same as for two mounts of one disk.
        assertEquals(
            ServerStorage(freeBytes = 400_000, totalBytes = 1_000_000),
            storage(
                folder("/mnt/disk1", free = 400_000, used = 600_000),
                folder("/mnt/disk2", free = 400_000, used = 600_000),
            ),
        )
    }

    @Test
    fun `a folder the server cannot read is left out`() {
        assertEquals(
            ServerStorage(freeBytes = 300, totalBytes = 1_000),
            storage(folder(null, free = -1, used = -1), folder("a", free = 300, used = 700)),
        )
        assertNull(storage(folder(null, free = -1, used = -1)))
        assertNull(storage())
    }

    private fun task(key: String, state: TaskState, progress: Double? = null) =
        TaskInfo(key = key, state = state, currentProgressPercentage = progress, isHidden = false)

    @Test
    fun `the scan is the server's library task`() {
        val other = task("Other", TaskState.RUNNING, 90.0)

        assertEquals(LibraryScan(running = false), listOf(other).toLibraryScan())
        assertEquals(
            LibraryScan(running = false),
            listOf(other, task("RefreshLibrary", TaskState.IDLE)).toLibraryScan(),
        )
        assertEquals(
            LibraryScan(running = true, progress = 0.25f),
            listOf(other, task("RefreshLibrary", TaskState.RUNNING, 25.0)).toLibraryScan(),
        )
    }

    @Test
    fun `without a policy nothing is allowed`() {
        assertEquals(UserPermissions.NONE, (null as UserPolicy?).toUserPermissions())
    }

    private companion object {
        const val USER = "00000000-0000-0000-0000-000000000001"
        const val SHOW = "00000000-0000-0000-0000-000000000002"
        const val MOVIE =
            """{"Id":"00000000-0000-0000-0000-000000000003","Type":"Movie","Name":"A Movie"}"""
        const val EPISODE =
            """{"Id":"00000000-0000-0000-0000-000000000004","Type":"Episode","Name":"Pilot",""" +
                """"SeriesName":"Example Show","SeriesId":"$SHOW","ParentIndexNumber":1,""" +
                """"IndexNumber":3,"RunTimeTicks":20,"SeriesPrimaryImageTag":"poster"}"""
    }
}
