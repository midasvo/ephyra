package dev.jdtech.jellyfin.domain.downloads.rule

import dev.jdtech.jellyfin.domain.catalog.model.Episode
import dev.jdtech.jellyfin.domain.catalog.model.Item
import dev.jdtech.jellyfin.domain.catalog.model.Movie
import dev.jdtech.jellyfin.domain.common.model.MediaSourceId
import dev.jdtech.jellyfin.domain.common.model.MediaStreamId
import dev.jdtech.jellyfin.domain.common.model.asString
import dev.jdtech.jellyfin.domain.downloads.model.DownloadFiles

// The names of the files a download writes (ADR 0003 step 8). `DownloaderImpl` in `downloads` puts
// them under the storage it picked, with the `.download` suffix of `DownloadFiles` while they are
// written.

/**
 * Builds a Plex-style relative path for a download.
 *
 * Movies: `Movie Name (2024) [<item id>]/Movie Name (2024) [<source id>].mkv`. Episodes: `Series
 * Name [<series id>]/S01/S01E05 - Episode Name [<item id>] [<source id>].mkv`. CE (#1068, #1079):
 * the item ids keep two items with the same name apart (two home videos called "Clip" without a
 * year, a remake from the same year, two shows with one name in different libraries, episodes
 * without a number, which are all S00E00, or whose long names are the same up to the cut), and
 * (#1412) the source id two versions of one item: with one path, a new download deleted the other's
 * partial file and its finish replaced the other's finished one.
 *
 * Only a new download asks for its path. After that the path is what its row says: a download from
 * before a change of this form keeps the path it has.
 */
fun buildDownloadPath(item: Item, sourceId: MediaSourceId, extension: String): String {
    // An id is opaque text: one with a `/` in it would name a folder.
    val version = sanitize(sourceId.asString()).takeUtf8Bytes(MAX_SOURCE_ID_BYTES)
    return when (item) {
        is Episode -> {
            val series =
                sanitize(item.seriesName.ifBlank { "Unknown Series" })
                    .takeUtf8Bytes(MAX_TITLE_BYTES)
            val sNum = "S%02d".format(item.parentIndexNumber)
            val eNum = "E%02d".format(item.indexNumber)
            val file =
                fileName(
                    before = "$sNum$eNum - ",
                    title = sanitize(item.name),
                    after = " [${item.id.asString()}] [$version].$extension",
                )
            "$series [${item.seriesId.asString()}]/$sNum/$file"
        }
        is Movie -> {
            val year = item.productionYear?.let { " ($it)" }.orEmpty()
            val title = sanitize(item.name)
            val folder = title.takeUtf8Bytes(MAX_TITLE_BYTES) + year
            val file = fileName(before = "", title, after = "$year [$version].$extension")
            "$folder [${item.id.asString()}]/$file"
        }
        else -> "${item.id.asString()}.$version.$extension"
    }
}

/**
 * [title] between [before] and [after], cut so that the name with the `.download` suffix stays
 * within [MAX_NAME_BYTES].
 */
private fun fileName(before: String, title: String, after: String): String {
    val rest = DownloadFiles.partialPath(before + after).toByteArray(Charsets.UTF_8).size
    return before +
        title.takeUtf8Bytes((MAX_NAME_BYTES - rest).coerceIn(0, MAX_TITLE_BYTES)) +
        after
}

/** The longest file or folder name of ext4 and most others, in bytes. */
private const val MAX_NAME_BYTES = 255

/**
 * A movie, series or episode title in a path is cut to this many UTF-8 bytes: with the year and the
 * id, a folder name stays under [MAX_NAME_BYTES]. In a file name it can be shorter ([fileName]).
 */
private const val MAX_TITLE_BYTES = 180

/**
 * A source id in a file name is cut to this many bytes. The ids of today have 32 or 36. Two that
 * would only differ after the cut give one path, and the second download is refused.
 */
private const val MAX_SOURCE_ID_BYTES = 64

/**
 * The title in an external track's file name (`<title>.<source id>.<stream id>.<ext>.download`,
 * about 80 bytes besides the title) is cut to this many bytes, for the same 255.
 */
private const val MAX_SIDECAR_TITLE_BYTES = 150

/**
 * The longest start of this string that is at most [max] bytes in UTF-8, never half a character.
 */
internal fun String.takeUtf8Bytes(max: Int): String {
    var bytes = 0
    var end = 0
    while (end < length) {
        val codePoint = codePointAt(end)
        val size = String(Character.toChars(codePoint)).toByteArray(Charsets.UTF_8).size
        if (bytes + size > max) break
        bytes += size
        end += Character.charCount(codePoint)
    }
    return substring(0, end).trim()
}

/** Strips characters that are illegal in FAT32/exFAT/NTFS filenames. */
private fun sanitize(name: String): String =
    name.replace(Regex("[\\\\/:*?\"<>|]"), "").trim().ifEmpty { "Unknown" }

/** Extracts the file extension from a stream URL, falling back to "mkv". */
fun guessExtension(url: String): String {
    // Jellyfin URLs look like .../stream.mkv?static=true&...
    val path = url.substringBefore('?')
    val ext = path.substringAfterLast('.', "").lowercase()
    return if (ext.length in 1..5 && ext.all { it.isLetterOrDigit() }) ext else "mkv"
}

/**
 * The file name of an external track of [itemName]'s source [sourceId], before the `.download`
 * suffix: `<title>.<source id>.<stream id>.<ext>`. The extension is the one of [streamUrl] when it
 * has one of one to five characters, else `sub`.
 */
fun sidecarFileName(
    itemName: String,
    sourceId: MediaSourceId,
    streamId: MediaStreamId,
    streamUrl: String,
): String {
    val streamExt = streamUrl.substringAfterLast('.', "").takeIf { it.length in 1..5 } ?: "sub"
    return "${sanitize(itemName).takeUtf8Bytes(MAX_SIDECAR_TITLE_BYTES)}.${sourceId.asString()}.${streamId.asString()}.$streamExt"
}
