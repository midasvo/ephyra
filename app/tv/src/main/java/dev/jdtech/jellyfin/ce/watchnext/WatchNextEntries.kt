package dev.jdtech.jellyfin.ce.watchnext

import dev.jdtech.jellyfin.domain.catalog.model.Episode
import dev.jdtech.jellyfin.domain.catalog.model.ImageSize
import dev.jdtech.jellyfin.domain.catalog.model.Item
import dev.jdtech.jellyfin.domain.catalog.model.Movie
import dev.jdtech.jellyfin.domain.catalog.port.ImagePort
import dev.jdtech.jellyfin.domain.common.model.asString
import dev.jdtech.jellyfin.domain.common.rule.Ticks
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * The Watch Next candidates for the server's Continue Watching [resume] items and [nextUp]
 * episodes, in that order. Items that can't be shown in the row (no duration, nothing to resume)
 * are left out.
 *
 * [hideSpoilers] (#618): an unwatched episode goes to the launcher without its still, its title and
 * its overview, which the launcher shows outside the app. A reveal in the app doesn't reach it.
 */
fun watchNextCandidates(
    resume: List<Item>,
    nextUp: List<Episode>,
    images: ImagePort,
    hideSpoilers: Boolean = false,
): List<WatchNextEntry> =
    resume.mapNotNull { it.toWatchNextEntry(WatchNextKind.CONTINUE, images, hideSpoilers) } +
        nextUp.mapNotNull { it.toWatchNextEntry(WatchNextKind.NEXT, images, hideSpoilers) }

fun Item.toWatchNextEntry(
    kind: WatchNextKind,
    imagePort: ImagePort,
    hideSpoilers: Boolean = false,
): WatchNextEntry? {
    if (runtimeTicks <= 0) return null
    if (kind == WatchNextKind.CONTINUE && (played || playbackPositionTicks <= 0)) return null
    val durationMs = Ticks.toMilliseconds(runtimeTicks)
    val positionMs =
        if (kind == WatchNextKind.CONTINUE) Ticks.toMilliseconds(playbackPositionTicks) else 0
    return when (this) {
        is Episode -> {
            // The episode's own thumbnail is landscape; the series poster is the fallback.
            val hidden = hideSpoilers && !played
            val landscape =
                if (hidden) images.showBackdrop else images.primary ?: images.showBackdrop
            WatchNextEntry(
                itemId = id.asString(),
                kind = kind,
                itemType = WatchNextItemType.EPISODE,
                // Without a series name the launcher still needs a title: the episode's would
                // give it away, so it says nothing more than the season and episode numbers do.
                title = seriesName.ifBlank { if (hidden) "" else name },
                episodeTitle = if (hidden) null else name,
                seasonNumber = parentIndexNumber,
                episodeNumber = indexNumber,
                description = if (hidden) "" else overview.take(MAX_DESCRIPTION_LENGTH),
                posterUri =
                    (landscape ?: images.showPrimary)?.let {
                        imagePort.artwork(it, portrait = landscape == null)
                    },
                posterIsPortrait = landscape == null,
                durationMs = durationMs,
                positionMs = positionMs,
                lastEngagementMs = lastPlayedDate?.toEpochMs(),
            )
        }
        is Movie -> {
            val landscape = images.backdrop
            WatchNextEntry(
                itemId = id.asString(),
                kind = kind,
                itemType = WatchNextItemType.MOVIE,
                title = name,
                description = overview.take(MAX_DESCRIPTION_LENGTH),
                posterUri =
                    (landscape ?: images.primary)?.let {
                        imagePort.artwork(it, portrait = landscape == null)
                    },
                posterIsPortrait = landscape == null,
                durationMs = durationMs,
                positionMs = positionMs,
                lastEngagementMs = lastPlayedDate?.toEpochMs(),
            )
        }
        else -> null
    }
}

/**
 * The launcher downloads the artwork itself, at a card's size. Asking the server for a small copy
 * saves the box from downloading and scaling full-size backdrops.
 */
private fun ImagePort.artwork(url: String, portrait: Boolean): String =
    sizedUrl(
        url,
        if (portrait) ImageSize(width = null, height = ARTWORK_SIZE)
        else ImageSize(width = ARTWORK_SIZE, height = null),
    )

/** The Jellyfin SDK reads dates into the device's time zone. */
private fun LocalDateTime.toEpochMs(): Long =
    atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

private const val MAX_DESCRIPTION_LENGTH = 300
private const val ARTWORK_SIZE = 480
