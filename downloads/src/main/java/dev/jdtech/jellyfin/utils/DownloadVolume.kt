package dev.jdtech.jellyfin.utils

import android.os.Environment
import android.os.StatFs
import java.io.File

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
