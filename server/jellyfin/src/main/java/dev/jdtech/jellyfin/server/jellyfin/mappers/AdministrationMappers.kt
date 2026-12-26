package dev.jdtech.jellyfin.server.jellyfin.mappers

import dev.jdtech.jellyfin.domain.common.model.ServerStreamId
import dev.jdtech.jellyfin.domain.common.model.UserId
import dev.jdtech.jellyfin.domain.server.model.LibraryScan
import dev.jdtech.jellyfin.domain.server.model.MediaCounts
import dev.jdtech.jellyfin.domain.server.model.ServerStorage
import dev.jdtech.jellyfin.domain.server.model.ServerStream
import dev.jdtech.jellyfin.domain.server.model.StreamDelivery
import dev.jdtech.jellyfin.domain.server.model.StreamTranscode
import dev.jdtech.jellyfin.domain.server.model.SystemStatus
import dev.jdtech.jellyfin.domain.server.model.TranscodeReason
import dev.jdtech.jellyfin.domain.server.model.UserPermissions
import dev.jdtech.jellyfin.server.jellyfin.toItemId
import dev.jdtech.jellyfin.server.jellyfin.toUserId
import kotlin.math.abs
import org.jellyfin.sdk.model.api.FolderStorageDto
import org.jellyfin.sdk.model.api.GeneralCommandType
import org.jellyfin.sdk.model.api.ItemCounts
import org.jellyfin.sdk.model.api.PlayMethod
import org.jellyfin.sdk.model.api.SessionInfoDto
import org.jellyfin.sdk.model.api.SystemInfo
import org.jellyfin.sdk.model.api.SystemStorageDto
import org.jellyfin.sdk.model.api.TaskInfo
import org.jellyfin.sdk.model.api.TaskState
import org.jellyfin.sdk.model.api.TranscodingInfo
import org.jellyfin.sdk.model.api.UserPolicy

// CE (#1379): the server's administration in our types.

/** Nothing for a user without a policy, which the server gives to nobody but the user. */
internal fun UserPolicy?.toUserPermissions(): UserPermissions =
    if (this == null) UserPermissions.NONE
    else
        UserPermissions(
            administrator = isAdministrator,
            deleteContent = enableContentDeletion,
            manageSubtitles = enableSubtitleManagement,
            manageCollections = enableCollectionManagement,
            controlOtherDevices = enableRemoteControlOfOtherUsers,
        )

internal fun SystemInfo.toSystemStatus(): SystemStatus =
    SystemStatus(
        name = serverName.orEmpty(),
        version = version,
        restartNeeded = hasPendingRestart,
        // Obsolete on the server, which may leave it at no: then the app says nothing of updates.
        updateAvailable = @Suppress("DEPRECATION") (hasUpdateAvailable == true),
    )

/**
 * The disks of the libraries' folders, each once. The server says -1 for a folder it cannot read.
 * Null when it can read none.
 */
internal fun SystemStorageDto.toServerStorage(): ServerStorage? =
    libraries
        .flatMap { it.folders }
        .filter { it.freeSpace >= 0 && it.usedSpace >= 0 }
        .distinctBy { if (it.isDrive) it.deviceId?.uppercase() else it.deviceId ?: it.path }
        .fold(emptyList<FolderStorageDto>()) { disks, disk ->
            if (disks.any { it.isSameDiskAs(disk) }) disks else disks + disk
        }
        .takeIf { it.isNotEmpty() }
        ?.let { disks ->
            ServerStorage(disks.sumOf { it.freeSpace }, disks.sumOf { it.totalSpace })
        }

private val FolderStorageDto.totalSpace: Long
    get() = freeSpace + usedSpace

/**
 * The server's device id is where the disk is mounted ("/media"), or its drive letter on Windows
 * ("D:\"). In a container every mount is a device of its own, also when they are folders of one
 * disk: then they are equally large and, but for what is written between two reads, equally full.
 *
 * Two real disks with the same size and nearly the same free space look just like that, and count
 * as one: nothing in the answer tells them apart. Windows has no such mounts, so there each drive
 * letter counts by itself. That can still be wrong: two letters can be one network share.
 */
private fun FolderStorageDto.isSameDiskAs(other: FolderStorageDto): Boolean =
    !(isDrive && other.isDrive) &&
        totalSpace == other.totalSpace &&
        abs(freeSpace - other.freeSpace) <= totalSpace / 1_000

private val FolderStorageDto.isDrive: Boolean
    get() = deviceId?.matches(DRIVE_LETTER) == true

private val DRIVE_LETTER = Regex("""[A-Za-z]:\\?""")

internal fun ItemCounts.toMediaCounts(): MediaCounts =
    MediaCounts(movies = movieCount, shows = seriesCount, episodes = episodeCount)

/** The scan among the server's tasks; not running when the server has no such task. */
internal fun List<TaskInfo>.toLibraryScan(): LibraryScan {
    val task = firstOrNull { it.key == LIBRARY_SCAN_TASK }
    if (task == null || task.state == TaskState.IDLE) return LibraryScan(running = false)
    return LibraryScan(
        running = true,
        progress = task.currentProgressPercentage?.let { (it / 100).toFloat().coerceIn(0f, 1f) },
    )
}

private const val LIBRARY_SCAN_TASK = "RefreshLibrary"

/** Who is signed in on the device, also when it plays nothing. Without a name there is nobody. */
internal fun SessionInfoDto.user(): UserId? =
    userName?.takeIf { it.isNotBlank() }?.let { userId.toUserId() }

/** Null for a device that plays nothing, and for one without an id to address it by. */
internal fun SessionInfoDto.toServerStream(baseUrl: String): ServerStream? {
    val item = nowPlayingItem ?: return null
    val images = item.toItemImages(baseUrl)
    val delivery = delivery()
    return ServerStream(
        id = ServerStreamId(id ?: return null),
        itemId = item.id.toItemId(),
        title = item.name.orEmpty(),
        showName = item.seriesName,
        seasonNumber = item.parentIndexNumber.takeIf { item.seriesName != null },
        episodeNumber = item.indexNumber.takeIf { item.seriesName != null },
        posterUrl = images.showPrimary ?: images.primary,
        userId = user(),
        userName = userName?.takeIf { it.isNotBlank() },
        deviceName = deviceName.orEmpty(),
        clientName = client.orEmpty(),
        clientVersion = applicationVersion?.takeIf { it.isNotBlank() },
        positionTicks = playState?.positionTicks ?: 0L,
        runtimeTicks = item.runTimeTicks,
        paused = playState?.isPaused == true,
        delivery = delivery,
        transcode =
            transcodingInfo?.takeIf { delivery != StreamDelivery.DIRECT_PLAY }?.toStreamTranscode(),
        canStop = supportsRemoteControl,
        canShowMessages = supportedCommands.contains(GeneralCommandType.DISPLAY_MESSAGE),
    )
}

/** As the web client's dashboard tells them apart. */
private fun SessionInfoDto.delivery(): StreamDelivery {
    val transcoding = transcodingInfo
    return when {
        transcoding != null && transcoding.isVideoDirect && transcoding.isAudioDirect ->
            StreamDelivery.REMUX
        transcoding?.isVideoDirect == true || playState?.playMethod == PlayMethod.TRANSCODE ->
            StreamDelivery.TRANSCODE
        else -> StreamDelivery.DIRECT_PLAY
    }
}

private fun TranscodingInfo.toStreamTranscode(): StreamTranscode =
    StreamTranscode(
        reasons = transcodeReasons.map { TranscodeReason(it.serialName) },
        bitrate = bitrate?.takeIf { it > 0 },
        videoCodec = videoCodec?.takeIf { it.isNotBlank() },
        audioCodec = audioCodec?.takeIf { it.isNotBlank() },
        width = width,
        height = height,
    )
