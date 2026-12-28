package dev.jdtech.jellyfin.ce.ui.components

import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.Composable
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.jdtech.jellyfin.ce.ui.InterfaceScaled

/**
 * CE (#1451): a [Dialog] at the interface size of the screen that opens it. A dialog is a window of
 * its own and takes the density from the context, so a plain one stays at Large. Every dialog of
 * the TV app goes through this one or [TvAlertDialog]; `InterfaceScaleSourceTest` checks it.
 */
@Composable
fun TvDialog(
    onDismissRequest: () -> Unit,
    properties: DialogProperties = DialogProperties(),
    content: @Composable () -> Unit,
) {
    Dialog(onDismissRequest = onDismissRequest, properties = properties) {
        InterfaceScaled(content)
    }
}

/**
 * CE (#1451): Material's [AlertDialog] with its texts and buttons at the interface size. The space
 * around them is Material's own and is the same at every size.
 */
@Composable
fun TvAlertDialog(
    onDismissRequest: () -> Unit,
    title: @Composable () -> Unit,
    text: @Composable () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: @Composable () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = { InterfaceScaled(title) },
        text = { InterfaceScaled(text) },
        confirmButton = { InterfaceScaled(confirmButton) },
        dismissButton = { InterfaceScaled(dismissButton) },
    )
}
