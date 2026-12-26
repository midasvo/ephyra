package dev.jdtech.jellyfin.domain.server.model

import dev.jdtech.jellyfin.domain.common.model.ItemId
import dev.jdtech.jellyfin.domain.common.model.ServerStreamId
import dev.jdtech.jellyfin.domain.common.model.UserId

/** CE (#1379): something a device is playing from the server right now, whoever is watching. */
data class ServerStream(
    /** Of the device: it stays the same when that goes on to something else ([isSamePlayback]). */
    val id: ServerStreamId,
    /** What plays. */
    val itemId: ItemId,
    /** The movie or episode; for anything else what the server calls it. */
    val title: String,
    /** The show of an episode. */
    val showName: String? = null,
    val seasonNumber: Int? = null,
    val episodeNumber: Int? = null,
    /** The poster, of the show for an episode. */
    val posterUrl: String? = null,
    /** Who watches. Both are null when nobody is signed in on the device (an API key). */
    val userId: UserId? = null,
    val userName: String?,
    val deviceName: String,
    /** The app on the device, and its version. */
    val clientName: String,
    val clientVersion: String? = null,
    val positionTicks: Long = 0L,
    /** Null for something without an end, such as live TV. */
    val runtimeTicks: Long? = null,
    val paused: Boolean = false,
    val delivery: StreamDelivery = StreamDelivery.DIRECT_PLAY,
    /** Set only while [delivery] is [StreamDelivery.TRANSCODE] or [StreamDelivery.REMUX]. */
    val transcode: StreamTranscode? = null,
    /** Whether the device acts on a stop. The server takes the command either way. */
    val canStop: Boolean = false,
    /** Whether the device shows messages. The server takes them either way. */
    val canShowMessages: Boolean = false,
) {
    /** Whether [other] is the same device, still playing the same item for the same user. */
    fun isSamePlayback(other: ServerStream): Boolean =
        id == other.id && itemId == other.itemId && userId == other.userId

    /** How far along it is, from 0 to 1; null without an end. */
    val progress: Float?
        get() =
            runtimeTicks
                ?.takeIf { it > 0 }
                ?.let { (positionTicks.toDouble() / it).toFloat().coerceIn(0f, 1f) }
}

/** CE (#1379): how a stream gets to its device. */
enum class StreamDelivery {
    /** The file as it is. */
    DIRECT_PLAY,
    /** The file's own video and audio in another container: hardly any work for the server. */
    REMUX,
    /** The video, the audio or both converted while it plays. */
    TRANSCODE,
}

/** CE (#1379): what the server makes of a stream it converts. */
data class StreamTranscode(
    /** Why, as the server's own codes ([TranscodeReason]); empty when it does not say. */
    val reasons: List<TranscodeReason> = emptyList(),
    /** In bits per second. */
    val bitrate: Int? = null,
    /** The video codec sent, null when there is none. */
    val videoCodec: String? = null,
    val audioCodec: String? = null,
    val width: Int? = null,
    val height: Int? = null,
)

/**
 * CE (#1379): why a stream is converted, as the code the server gives (`VideoCodecNotSupported`).
 * Text, not an enum: a reason the app has no words for shows as its code. The Jellyfin adapter only
 * gives the reasons its SDK knows; a newer one fails the whole answer there.
 */
@JvmInline value class TranscodeReason(val code: String)
