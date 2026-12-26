package dev.jdtech.jellyfin.player.cast

import com.google.android.gms.cast.MediaInfo
import dev.jdtech.jellyfin.application.playback.service.PlaybackOrigin
import dev.jdtech.jellyfin.player.cast.models.CastMediaItem
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random
import org.json.JSONObject

private const val MEDIA_TOKEN = "ephyraMediaToken"
private val senderScope = Random.nextLong().toString(36) + Random.nextLong().toString(36)
private val mediaSequence = AtomicLong()

/** An opaque sender identity, not an item id, credential or playback-report identifier. */
internal fun JSONObject.stampCastMediaToken() {
    put(MEDIA_TOKEN, "$senderScope:${mediaSequence.incrementAndGet().toString(36)}")
}

/** Whether this custom data carries the token [stampCastMediaToken] puts on this app's media. */
internal fun JSONObject.hasCastMediaToken(): Boolean = optString(MEDIA_TOKEN).isNotBlank()

internal fun MediaInfo.castMediaToken(): String? =
    customData?.optString(MEDIA_TOKEN)?.takeIf { it.isNotBlank() }

/** What the receiver loads. [owner] is the account its stream was asked for as (#1437). */
internal class BuiltMedia(
    val mediaInfo: MediaInfo,
    val castItem: CastMediaItem,
    val activeTrackIds: LongArray,
    val owner: PlaybackOrigin,
)
