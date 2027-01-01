package dev.jdtech.jellyfin.presentation.film.components

import android.text.format.Formatter
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import dev.jdtech.jellyfin.core.R as CoreR
import dev.jdtech.jellyfin.domain.catalog.model.Item
import dev.jdtech.jellyfin.domain.catalog.model.Season
import dev.jdtech.jellyfin.domain.catalog.model.Show
import dev.jdtech.jellyfin.film.presentation.downloads.DownloadsToDelete
import dev.jdtech.jellyfin.film.presentation.downloads.downloadsToDelete
import dev.jdtech.jellyfin.presentation.theme.FindroidTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Asks before the download of [item] is deleted. CE (#1490): it says what goes, by
 * [downloadsToDelete]: the name and the size, and for a season or a show how many episodes. Without
 * [downloadsToDelete] that is the copy of [item] itself. Until it is known, and when nothing of it
 * is on this device (only the queue has it), the dialog asks without the details.
 */
@Composable
fun DeleteDownloadDialog(
    item: Item,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
    downloadsToDelete: (suspend () -> DownloadsToDelete)? = null,
) {
    val toDelete by
        produceState<DownloadsToDelete?>(initialValue = null, item.id, downloadsToDelete) {
            value =
                downloadsToDelete?.invoke()
                    ?: withContext(Dispatchers.IO) { downloadsToDelete(listOf(item)) }
        }
    DeleteDownloadDialog(
        message = deleteDownloadMessage(item, toDelete),
        onDelete = onDelete,
        onDismiss = onDismiss,
    )
}

@Composable
private fun deleteDownloadMessage(item: Item, toDelete: DownloadsToDelete?): String {
    if (toDelete == null || toDelete.count == 0 || toDelete.bytes <= 0L) {
        return stringResource(CoreR.string.ce_delete_download_message)
    }
    val size = Formatter.formatShortFileSize(LocalContext.current, toDelete.bytes)
    return when (item) {
        is Season,
        is Show ->
            pluralStringResource(
                CoreR.plurals.ce_delete_downloads_of_message,
                toDelete.count,
                toDelete.count,
                if (item is Season) "${item.seriesName} – ${item.name}" else item.name,
                size,
            )
        else -> stringResource(CoreR.string.ce_delete_download_of_message, item.name, size)
    }
}

@Composable
private fun DeleteDownloadDialog(message: String, onDelete: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        title = { Text(text = stringResource(CoreR.string.delete_download)) },
        text = { Text(text = message) },
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = onDelete) {
                Text(text = stringResource(CoreR.string.delete_download))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(text = stringResource(CoreR.string.cancel)) }
        },
    )
}

@Composable
@Preview
private fun DeleteDownloadDialogPreview() {
    FindroidTheme {
        DeleteDownloadDialog(
            message =
                pluralStringResource(
                    CoreR.plurals.ce_delete_downloads_of_message,
                    12,
                    12,
                    "Bluey – Season 2",
                    "8.4 GB",
                ),
            onDelete = {},
            onDismiss = {},
        )
    }
}
