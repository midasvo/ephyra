package dev.jdtech.jellyfin.presentation.admin

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.jdtech.jellyfin.admin.R as AdminR
import dev.jdtech.jellyfin.admin.presentation.ServerPageAction
import dev.jdtech.jellyfin.core.R as CoreR
import dev.jdtech.jellyfin.domain.server.model.ServerStream
import dev.jdtech.jellyfin.presentation.film.components.ArtworkImage
import dev.jdtech.jellyfin.presentation.theme.FindroidTheme
import dev.jdtech.jellyfin.presentation.theme.spacings

/** CE (#1379): one stream on the Server page: who, where and how, and what can be done about it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StreamSheet(
    stream: ServerStream,
    stopping: Boolean,
    mayControl: Boolean,
    onAction: (ServerPageAction) -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = { onAction(ServerPageAction.OnStreamDismiss) },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        StreamSheetContent(
            stream = stream,
            stopping = stopping,
            mayControl = mayControl,
            onMessageClick = { onAction(ServerPageAction.OnMessageClick(stream.id)) },
            onStopClick = { onAction(ServerPageAction.OnStopClick(stream.id)) },
        )
    }
}

@Composable
internal fun StreamSheetContent(
    stream: ServerStream,
    stopping: Boolean,
    mayControl: Boolean,
    onMessageClick: () -> Unit,
    onStopClick: () -> Unit,
) {
    Column(
        modifier =
            Modifier.fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = MaterialTheme.spacings.default)
                .padding(bottom = MaterialTheme.spacings.default)
                .testTag("ce_admin_stream_sheet"),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.spacings.default),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacings.default)) {
            StreamPoster(stream, width = 80.dp)
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(MaterialTheme.spacings.extraSmall),
            ) {
                Text(
                    text = stream.heading(),
                    modifier = Modifier.semantics { heading() },
                    style = MaterialTheme.typography.titleLarge,
                )
                stream.episodeLine()?.let {
                    Text(text = it, style = MaterialTheme.typography.bodyMedium)
                }
                Detail(stream.userText())
                Detail(
                    listOfNotNull(stream.deviceLine(), stream.clientVersion).joinToString(" "),
                )
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.spacings.extraSmall)) {
            StreamProgress(stream)
            Detail(stream.positionText())
        }
        Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.spacings.extraSmall)) {
            Text(text = stream.deliveryLine(), style = MaterialTheme.typography.titleSmall)
            stream.transcode?.let { transcode ->
                transcode.reasonsText()?.let { Detail(it) }
                transcode.outputLine()?.let { Detail(it) }
            }
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacings.small),
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.spacings.small),
        ) {
            FilledTonalButton(
                onClick = onMessageClick,
                enabled = mayControl && stream.canShowMessages,
            ) {
                Text(stringResource(AdminR.string.ce_admin_send_message))
            }
            Button(
                onClick = onStopClick,
                enabled = mayControl && stream.canStop && !stopping,
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
            ) {
                Text(
                    stringResource(
                        if (stopping) AdminR.string.ce_admin_stopping
                        else AdminR.string.ce_admin_stop,
                    ),
                )
            }
        }
        if (!mayControl) {
            Detail(stringResource(AdminR.string.ce_admin_no_control))
        } else if (!stream.canStop || !stream.canShowMessages) {
            Detail(stringResource(AdminR.string.ce_admin_not_supported, stream.clientName))
        }
    }
}

@Composable
private fun Detail(text: String) {
    if (text.isEmpty()) return
    Text(
        text = text,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.labelMedium,
    )
}

/** Decorative: the title is next to it. */
@Composable
internal fun StreamPoster(stream: ServerStream, width: Dp) {
    ArtworkImage(
        sources = listOf(stream.posterUrl),
        contentDescription = null,
        modifier =
            Modifier.width(width)
                .aspectRatio(2f / 3f)
                .clip(MaterialTheme.shapes.small)
                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
    )
}

/** Nothing for a stream without an end. */
@Composable
internal fun StreamProgress(stream: ServerStream) {
    val progress = stream.progress ?: return
    LinearProgressIndicator(
        progress = { progress },
        modifier = Modifier.fillMaxWidth(),
        trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
        drawStopIndicator = {},
    )
}

/** Asks before a stream is stopped, with what plays, who plays it and where. */
@Composable
internal fun StopDialog(stream: ServerStream, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(AdminR.string.ce_admin_stop)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.spacings.extraSmall)) {
                Text(text = stream.heading(), style = MaterialTheme.typography.titleMedium)
                stream.episodeLine()?.let { Text(it) }
                Text(stream.whoAndWhere())
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(
                    text = stringResource(AdminR.string.ce_admin_stop),
                    color = MaterialTheme.colorScheme.error,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(CoreR.string.cancel)) }
        },
    )
}

/** Apart from the sheet: a stream that ends closes that, and the text would be lost with it. */
@Composable
internal fun MessageDialog(
    stream: ServerStream,
    onSend: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by rememberSaveable { mutableStateOf("") }
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { focusRequester.requestFocus() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(AdminR.string.ce_admin_send_message)) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text(stringResource(AdminR.string.ce_admin_message)) },
                supportingText = { Text(stream.whoAndWhere()) },
                maxLines = 4,
                keyboardOptions =
                    KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
            )
        },
        confirmButton = {
            TextButton(onClick = { onSend(text) }, enabled = text.isNotBlank()) {
                Text(stringResource(AdminR.string.ce_admin_send))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(CoreR.string.cancel)) }
        },
    )
}

@Preview(showBackground = true)
@Composable
private fun StreamSheetContentPreview() {
    FindroidTheme {
        StreamSheetContent(
            stream = previewStreams.first(),
            stopping = false,
            mayControl = true,
            onMessageClick = {},
            onStopClick = {},
        )
    }
}
