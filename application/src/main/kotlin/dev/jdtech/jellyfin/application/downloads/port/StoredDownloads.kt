package dev.jdtech.jellyfin.application.downloads.port

import dev.jdtech.jellyfin.domain.catalog.model.Episode
import dev.jdtech.jellyfin.domain.catalog.model.Item
import dev.jdtech.jellyfin.domain.catalog.model.ItemSourceType
import dev.jdtech.jellyfin.domain.catalog.model.MediaStreamType
import dev.jdtech.jellyfin.domain.common.model.ItemId
import dev.jdtech.jellyfin.domain.common.model.MediaSourceId
import dev.jdtech.jellyfin.domain.common.model.MediaStreamId
import dev.jdtech.jellyfin.domain.common.model.ServerId
import dev.jdtech.jellyfin.domain.downloads.rule.EarlierVersion

/** A stored source row: a download of one version of an item, finished or not. */
data class StoredSource(
    val id: MediaSourceId,
    val itemId: ItemId,
    val name: String,
    val type: ItemSourceType,
    val path: String,
    val downloadId: Long? = null,
    /** The quality cap (bits/sec) it was asked with, null for the original. */
    val downloadMaxBitrate: Int? = null,
    /** Epoch ms at which the download finished; null while in flight and for older rows. */
    val downloadedAt: Long? = null,
    /** Smart Downloads queued it, which is the only kind it may remove. */
    val smartQueued: Boolean = false,
    /**
     * #1294: the height and the bitrate of the version taken, and whether the server converted it.
     * Null for a download from before they were kept.
     */
    val height: Int? = null,
    val bitrate: Int? = null,
    val transcoded: Boolean? = null,
    /**
     * #1294: the version this download was meant to be like, when it took its version after an
     * earlier download of the series; null when its version was named or was the rule's own pick.
     */
    val like: EarlierVersion? = null,
    /**
     * #1340: somebody picked this version. False when the downloader chose it, and for a download
     * from before this was kept.
     */
    val picked: Boolean = false,
) {
    /** The version a start of this download has to name, null when it may take another. */
    val pickedId: MediaSourceId?
        get() = id.takeIf { picked }
}

/** A stored media stream (an external subtitle) of a downloaded source. */
data class StoredMediaStream(
    val id: MediaStreamId,
    val sourceId: MediaSourceId,
    val title: String,
    val language: String,
    val type: MediaStreamType,
    val codec: String,
    val path: String,
    val downloadId: Long? = null,
)

/**
 * The server a stored item belongs to. [serverId] is null for a row from before rows carried a
 * server.
 */
data class StoredServer(val serverId: ServerId?)

/** CE (#1359): which stored movie or episode; only an episode has a [seasonId] and [seriesId]. */
data class StoredItemRow(
    val id: ItemId,
    val seasonId: ItemId? = null,
    val seriesId: ItemId? = null,
) {
    constructor(
        item: Item,
    ) : this(item.id, (item as? Episode)?.seasonId, (item as? Episode)?.seriesId)
}

/** A download waiting for a slot, kept so a restart queues it again. */
data class StoredPendingDownload(
    val itemId: ItemId,
    /** `MOVIE` or `EPISODE`. */
    val itemKind: String,
    val addedAt: Long,
    /** The last write time, used to expire rows whose item no longer resolves. */
    val savedAt: Long,
    /** The quality cap (bits/sec) chosen for it, null for the original. */
    val maxBitrate: Int? = null,
    /** Smart Downloads queued it, so the download stays removable by it. */
    val smartQueued: Boolean = false,
    /** The version asked for (#1294), null when none was named. */
    val sourceId: MediaSourceId? = null,
    /** What the version should be like when none is named (#1309). */
    val like: EarlierVersion? = null,
)
