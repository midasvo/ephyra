package dev.jdtech.jellyfin.presentation.admin

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import dev.jdtech.jellyfin.admin.R as AdminR
import dev.jdtech.jellyfin.core.R as CoreR
import dev.jdtech.jellyfin.domain.common.rule.Ticks
import dev.jdtech.jellyfin.domain.server.model.ServerStream
import dev.jdtech.jellyfin.domain.server.model.StreamDelivery
import dev.jdtech.jellyfin.domain.server.model.StreamTranscode
import dev.jdtech.jellyfin.domain.server.model.TranscodeReason
import java.util.Locale

// CE (#1379): what the Server page says about a stream, for the cards and the sheet.

/** The show for an episode, else the title. */
internal fun ServerStream.heading(): String = showName ?: title

/** "S1 E3 · The title" for an episode, null for anything else. */
@Composable
internal fun ServerStream.episodeLine(): String? {
    if (showName == null) return null
    val season = seasonNumber
    val episode = episodeNumber
    val number =
        if (season == null || episode == null) ""
        else stringResource(CoreR.string.season_episode_number, season, episode)
    return listOf(number, title).filter { it.isNotEmpty() }.joinToString(" · ")
}

@Composable
internal fun ServerStream.userText(): String =
    userName ?: stringResource(AdminR.string.ce_admin_no_user)

/** "Living room · Ephyra". */
internal fun ServerStream.deviceLine(): String =
    listOf(deviceName, clientName).filter { it.isNotEmpty() }.distinct().joinToString(" · ")

/** "Robin · Living room · Ephyra". */
@Composable
internal fun ServerStream.whoAndWhere(): String =
    listOf(userText(), deviceLine()).filter { it.isNotEmpty() }.joinToString(" · ")

/** "Transcoding · 4.0 Mbps", with "Paused" in front when it is. */
@Composable
internal fun ServerStream.deliveryLine(): String =
    listOfNotNull(
            if (paused) stringResource(AdminR.string.ce_admin_paused) else null,
            stringResource(
                when (delivery) {
                    StreamDelivery.DIRECT_PLAY -> AdminR.string.ce_admin_direct_play
                    StreamDelivery.REMUX -> AdminR.string.ce_admin_remux
                    StreamDelivery.TRANSCODE -> AdminR.string.ce_admin_transcoding
                },
            ),
            transcode?.bitrate?.let(::megabits),
        )
        .joinToString(" · ")

/** The reasons in words, one that this build has no words for as the server's code. */
@Composable
internal fun StreamTranscode.reasonsText(): String? =
    reasons.map { it.text() }.distinct().joinToString(", ").ifEmpty { null }

/** "H264 1280×720 · AAC", what the server makes of it. */
internal fun StreamTranscode.outputLine(): String? {
    val (width, height) = width to height
    val size = if (width != null && height != null) " $width×$height" else ""
    return listOfNotNull(
            videoCodec?.let { it.uppercase(Locale.ROOT) + size },
            audioCodec?.uppercase(Locale.ROOT),
        )
        .joinToString(" · ")
        .ifEmpty { null }
}

/** "12:05 / 1:32:10", only the position for something without an end. */
internal fun ServerStream.positionText(): String =
    listOfNotNull(positionTicks, runtimeTicks).joinToString(" / ") { clock(it) }

private fun clock(ticks: Long): String {
    val seconds = Ticks.toSeconds(ticks).toLong()
    val hours = seconds / 3_600
    val minutes = seconds / 60 % 60
    return if (hours > 0) "%d:%02d:%02d".format(hours, minutes, seconds % 60)
    else "%d:%02d".format(minutes, seconds % 60)
}

private fun megabits(bitrate: Int): String = "%.1f Mbps".format(bitrate / 1_000_000.0)

@Composable
private fun TranscodeReason.text(): String =
    reasonResource(code)?.let { stringResource(it) } ?: code

internal fun reasonResource(code: String): Int? =
    when (code) {
        "ContainerNotSupported" -> AdminR.string.ce_admin_reason_container
        "VideoCodecNotSupported" -> AdminR.string.ce_admin_reason_video_codec
        "VideoProfileNotSupported",
        "VideoLevelNotSupported",
        "VideoBitDepthNotSupported" -> AdminR.string.ce_admin_reason_video_profile
        "VideoRangeTypeNotSupported" -> AdminR.string.ce_admin_reason_video_range
        "VideoResolutionNotSupported" -> AdminR.string.ce_admin_reason_resolution
        "AudioCodecNotSupported" -> AdminR.string.ce_admin_reason_audio_codec
        "AudioChannelsNotSupported" -> AdminR.string.ce_admin_reason_audio_channels
        "SubtitleCodecNotSupported" -> AdminR.string.ce_admin_reason_subtitle_codec
        "ContainerBitrateExceedsLimit",
        "VideoBitrateNotSupported",
        "AudioBitrateNotSupported" -> AdminR.string.ce_admin_reason_bitrate
        "DirectPlayError" -> AdminR.string.ce_admin_reason_direct_play_error
        else -> null
    }
