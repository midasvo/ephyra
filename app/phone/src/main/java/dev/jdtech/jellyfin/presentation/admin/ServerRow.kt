package dev.jdtech.jellyfin.presentation.admin

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import dev.jdtech.jellyfin.admin.R as AdminR
import dev.jdtech.jellyfin.admin.presentation.ServerRowViewModel
import dev.jdtech.jellyfin.admin.presentation.ServerSummary
import dev.jdtech.jellyfin.core.R as CoreR
import dev.jdtech.jellyfin.presentation.theme.FindroidTheme
import dev.jdtech.jellyfin.presentation.theme.spacings
import dev.jdtech.jellyfin.presentation.utils.LocalServerStatus

/**
 * CE (#1379): the Server row for the top of the settings, null when it is not there: for a user who
 * is no administrator or has hidden it, and while the server is away.
 */
@Composable
fun serverRow(
    onClick: () -> Unit,
    viewModel: ServerRowViewModel = hiltViewModel(),
): (@Composable () -> Unit)? {
    val state by viewModel.state.collectAsStateWithLifecycle()
    if (!state.visible || LocalServerStatus.current.unreachable) return null

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(viewModel, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { viewModel.poll() }
    }
    return { ServerRow(summary = state.summary, onClick = onClick) }
}

/** Looks like the settings' own rows. */
@Composable
internal fun ServerRow(
    summary: ServerSummary?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        onClick = onClick,
        modifier = modifier.widthIn(max = 640.dp).fillMaxWidth().testTag("ce_admin_server_row"),
        colors =
            CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Row(
            modifier = Modifier.padding(MaterialTheme.spacings.medium),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painter = painterResource(CoreR.drawable.ic_server), contentDescription = null)
            Spacer(modifier = Modifier.width(MaterialTheme.spacings.default))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(AdminR.string.ce_admin_server),
                    style = MaterialTheme.typography.titleMedium,
                )
                Spacer(modifier = Modifier.height(MaterialTheme.spacings.extraSmall))
                // Empty until the server answers, so the rows below do not move then.
                Text(
                    text = summary?.let { summaryText(it) }.orEmpty(),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

/** "2 streams · 1 transcoding · Restart needed". */
@Composable
private fun summaryText(summary: ServerSummary): String =
    listOfNotNull(
            if (summary.streams == 0) stringResource(AdminR.string.ce_admin_nothing_playing)
            else
                pluralStringResource(
                    AdminR.plurals.ce_admin_streams,
                    summary.streams,
                    summary.streams,
                ),
            if (summary.transcoding == 0) null
            else stringResource(AdminR.string.ce_admin_transcoding_count, summary.transcoding),
            if (summary.restartNeeded) stringResource(AdminR.string.ce_admin_restart_needed)
            else null,
        )
        .joinToString(" · ")

@Preview
@Composable
private fun ServerRowPreview() {
    FindroidTheme {
        ServerRow(
            summary = ServerSummary(streams = 2, transcoding = 1, restartNeeded = true),
            onClick = {},
        )
    }
}
