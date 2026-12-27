package dev.jdtech.jellyfin.utils

import android.os.Environment
import android.os.StatFs
import java.io.File
import timber.log.Timber

/**
 * The app's folder on the volume with [index] among these (`getExternalFilesDirs`), or on the first
 * one when that volume is not there. Null when that one is not mounted either.
 */
internal fun Array<File?>.mountedVolume(index: Int): File? =
    listOfNotNull(getOrNull(index), getOrNull(0)).firstOrNull {
        Environment.getExternalStorageState(it) == Environment.MEDIA_MOUNTED
    }

/** The free bytes on this folder's volume, with the files in it named in [whenGone] removed. */
internal fun File.availableBytes(whenGone: List<String>): Long =
    StatFs(path).availableBytes +
        whenGone.distinct().map(::File).filter { it.startsWith(this) }.sumOf { it.length() }

/**
 * Renames `<fromPath>` to `<toPath>`. Falls back to copy+delete because renameTo can fail across
 * some external storage filesystems (FAT32/exFAT).
 */
internal fun renameDownloadFile(fromPath: String, toPath: String): Boolean {
    val src = File(fromPath)
    val dst = File(toPath)
    if (src.renameTo(dst)) return true
    return try {
        src.copyTo(dst, overwrite = true)
        src.delete()
        true
    } catch (e: Exception) {
        Timber.e(e, "copyTo fallback also failed: $fromPath -> $toPath")
        // CE (#848): a copy that ran out of space leaves part of the file: only the source
        // is complete.
        if (src.exists() && dst.isFile) dst.delete()
        false
    }
}
