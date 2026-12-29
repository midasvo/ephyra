package dev.jdtech.jellyfin.ce.ui.components

import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.OutlinedButton
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import dev.jdtech.jellyfin.ce.ui.TvSafeArea
import dev.jdtech.jellyfin.ce.ui.focus.ephyraButtonBorder
import dev.jdtech.jellyfin.presentation.theme.FindroidTheme
import dev.jdtech.jellyfin.presentation.theme.spacings
import dev.jdtech.jellyfin.setup.R as SetupR

/**
 * CE (#1453): asks before something is removed. Focus starts on Cancel. The user and server lists
 * use it, and open it with a long press.
 */
@Composable
fun TvConfirmDialog(
    title: String,
    text: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val cancelRequester = remember { FocusRequester() }
    val heldOk = remember { HeldOk() }

    TvDialog(onDismissRequest = onDismiss) {
        Surface(
            shape = MaterialTheme.shapes.large,
            modifier =
                Modifier.heightIn(max = TvSafeArea.height).onPreviewKeyEvent {
                    heldOk.consumes(it.nativeKeyEvent)
                },
        ) {
            Column(modifier = Modifier.padding(MaterialTheme.spacings.default)) {
                Text(text = title, style = MaterialTheme.typography.headlineMedium)
                Spacer(modifier = Modifier.height(MaterialTheme.spacings.small))
                // The buttons get their room first, however long the name in the text is.
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier =
                        Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                )
                Spacer(modifier = Modifier.height(MaterialTheme.spacings.default))
                Row(horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacings.medium)) {
                    OutlinedButton(
                        onClick = onDismiss,
                        border = ephyraButtonBorder(),
                        modifier = Modifier.focusRequester(cancelRequester),
                    ) {
                        Text(text = stringResource(SetupR.string.cancel))
                    }
                    Button(onClick = onConfirm) { Text(text = confirmLabel) }
                }
            }
        }
    }

    LaunchedEffect(Unit) { cancelRequester.requestFocus() }
}

/**
 * The long press that opens the dialog ends in it: the repeats and the release of OK would press
 * Cancel. Only a press that starts in the dialog counts.
 */
internal class HeldOk {
    private var startedHere = false

    fun consumes(event: AndroidKeyEvent): Boolean {
        if (event.keyCode !in OK_KEYS) return false
        if (event.action == AndroidKeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            startedHere = true
        }
        return !startedHere
    }

    private companion object {
        val OK_KEYS =
            setOf(
                AndroidKeyEvent.KEYCODE_DPAD_CENTER,
                AndroidKeyEvent.KEYCODE_ENTER,
                AndroidKeyEvent.KEYCODE_NUMPAD_ENTER,
            )
    }
}

@Preview(device = "id:tv_1080p")
@Composable
private fun TvConfirmDialogPreview() {
    FindroidTheme {
        TvConfirmDialog(
            title = "Remove server",
            text = "Are you sure you want to remove the server Demo?",
            confirmLabel = "Confirm",
            onConfirm = {},
            onDismiss = {},
        )
    }
}
