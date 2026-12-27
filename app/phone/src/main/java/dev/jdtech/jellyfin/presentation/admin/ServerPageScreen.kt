package dev.jdtech.jellyfin.presentation.admin

import android.text.format.Formatter
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.recalculateWindowInsets
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.PreviewScreenSizes
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.withResumed
import dev.jdtech.jellyfin.admin.R as AdminR
import dev.jdtech.jellyfin.admin.presentation.ServerPageAction
import dev.jdtech.jellyfin.admin.presentation.ServerPageEvent
import dev.jdtech.jellyfin.admin.presentation.ServerPageState
import dev.jdtech.jellyfin.admin.presentation.ServerPageViewModel
import dev.jdtech.jellyfin.core.R as CoreR
import dev.jdtech.jellyfin.domain.common.model.ServerStreamId
import dev.jdtech.jellyfin.domain.common.model.toItemId
import dev.jdtech.jellyfin.domain.common.rule.Ticks
import dev.jdtech.jellyfin.domain.server.model.LibraryScan
import dev.jdtech.jellyfin.domain.server.model.MediaCounts
import dev.jdtech.jellyfin.domain.server.model.ProfileLockType
import dev.jdtech.jellyfin.domain.server.model.ServerStorage
import dev.jdtech.jellyfin.domain.server.model.ServerStream
import dev.jdtech.jellyfin.domain.server.model.StreamDelivery
import dev.jdtech.jellyfin.domain.server.model.StreamTranscode
import dev.jdtech.jellyfin.domain.server.model.SystemStatus
import dev.jdtech.jellyfin.domain.server.model.TranscodeReason
import dev.jdtech.jellyfin.models.UiText
import dev.jdtech.jellyfin.presentation.setup.pin.PatternDialog
import dev.jdtech.jellyfin.presentation.setup.pin.PinDialog
import dev.jdtech.jellyfin.presentation.theme.FindroidTheme
import dev.jdtech.jellyfin.presentation.theme.spacings
import dev.jdtech.jellyfin.presentation.utils.plus
import dev.jdtech.jellyfin.setup.R as SetupR
import dev.jdtech.jellyfin.setup.presentation.pin.PinPrompt
import dev.jdtech.jellyfin.setup.presentation.pin.ProfileLockCheckAction
import dev.jdtech.jellyfin.setup.presentation.pin.ProfileLockCheckViewModel
import dev.jdtech.jellyfin.utils.ObserveAsEvents
import java.text.NumberFormat
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * CE (#1379): the Server page, for an administrator. A profile with a PIN or pattern asks for it
 * first, on every visit; nothing is asked of the server before that.
 */
@Composable
fun ServerPageScreen(
    navigateBack: () -> Unit,
    lockViewModel: ProfileLockCheckViewModel = hiltViewModel(),
) {
    val lock by lockViewModel.state.collectAsStateWithLifecycle()

    if (lock.open) {
        ServerPage(navigateBack)
    } else {
        ServerPageLayout(
            state = ServerPageState(),
            onAction = { if (it is ServerPageAction.OnBackClick) navigateBack() },
        )
        lock.prompt?.let { LockDialog(it, lockViewModel::onAction, onDismiss = navigateBack) }
    }
}

@Composable
private fun LockDialog(
    prompt: PinPrompt,
    onAction: (ProfileLockCheckAction) -> Unit,
    onDismiss: () -> Unit,
) {
    when (prompt.lockType) {
        ProfileLockType.PIN ->
            PinDialog(
                prompt = prompt,
                title = stringResource(SetupR.string.ce_profile_pin_enter, prompt.userName),
                footnote = stringResource(SetupR.string.ce_profile_pin_forgot),
                onSubmit = { onAction(ProfileLockCheckAction.OnPinSubmit(it)) },
                onDismiss = onDismiss,
            )
        ProfileLockType.PATTERN ->
            PatternDialog(
                prompt = prompt,
                title = stringResource(SetupR.string.ce_profile_pattern_enter, prompt.userName),
                footnote = stringResource(SetupR.string.ce_profile_pattern_forgot),
                onSubmit = { onAction(ProfileLockCheckAction.OnPatternSubmit(it)) },
                onDismiss = onDismiss,
            )
    }
}

@Composable
private fun ServerPage(
    navigateBack: () -> Unit,
    viewModel: ServerPageViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val state by viewModel.state.collectAsStateWithLifecycle()

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(viewModel, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { viewModel.poll() }
    }
    val scope = rememberCoroutineScope()
    ObserveAsEvents(viewModel.events) { event ->
        when (event) {
            is ServerPageEvent.ShowMessage ->
                Toast.makeText(context, event.text.asString(context.resources), Toast.LENGTH_SHORT)
                    .show()
            // It comes once, and navigating back does nothing while the window is paused.
            is ServerPageEvent.Close -> scope.launch { lifecycle.withResumed { navigateBack() } }
        }
    }

    ServerPageLayout(
        state = state,
        onAction = { action ->
            when (action) {
                is ServerPageAction.OnBackClick -> navigateBack()
                is ServerPageAction.OnDashboardClick ->
                    // A phone without a browser has nothing to open it with.
                    runCatching { uriHandler.openUri(action.url) }.onFailure { Timber.w(it) }
                else -> viewModel.onAction(action)
            }
        },
    )
    state.openStream?.let {
        StreamSheet(
            stream = it,
            stopping = it.id in state.stopping,
            mayControl = state.mayControl(it),
            onAction = viewModel::onAction,
        )
    }
    state.messageStream?.let { stream ->
        MessageDialog(
            stream = stream,
            onSend = { viewModel.onAction(ServerPageAction.OnSendMessage(it)) },
            onDismiss = { viewModel.onAction(ServerPageAction.OnMessageDismiss) },
        )
    }
    state.stopDialogStream?.let {
        StopDialog(
            stream = it,
            onConfirm = { viewModel.onAction(ServerPageAction.OnStopConfirm) },
            onDismiss = { viewModel.onAction(ServerPageAction.OnStopDismiss) },
        )
    }
    if (state.restartDialogOpen) {
        RestartDialog(
            serverName = state.status?.name.orEmpty(),
            streams = state.streams.size,
            onConfirm = { viewModel.onAction(ServerPageAction.OnRestartConfirm) },
            onDismiss = { viewModel.onAction(ServerPageAction.OnRestartDismiss) },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ServerPageLayout(state: ServerPageState, onAction: (ServerPageAction) -> Unit) {
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()

    Scaffold(
        modifier =
            Modifier.fillMaxSize()
                .recalculateWindowInsets()
                .nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(AdminR.string.ce_admin_server)) },
                navigationIcon = {
                    IconButton(onClick = { onAction(ServerPageAction.OnBackClick) }) {
                        Icon(
                            painter = painterResource(CoreR.drawable.ic_arrow_left),
                            contentDescription = stringResource(CoreR.string.navigate_back),
                        )
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().testTag("ce_admin_server_page"),
            contentPadding = PaddingValues(all = MaterialTheme.spacings.default) + innerPadding,
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.spacings.medium),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val status = state.status
            state.error?.let { error ->
                item(key = "error") { ErrorLine(error) { onAction(ServerPageAction.OnRetry) } }
            }
            if (status == null) {
                if (state.error == null) item(key = "loading") { CircularProgressIndicator() }
                return@LazyColumn
            }
            item(key = "header") { Header(status, state) }
            if (state.restarting) {
                item(key = "restarting") { Restarting() }
            } else if (state.streams.isNotEmpty() || state.error == null) {
                // After an error an empty list does not mean that nothing plays.
                nowPlaying(state.streams, onAction)
            }
            item(key = "actions") { Actions(state, onAction) }
        }
    }
}

/** As wide as the settings' cards. */
private val pageItem = Modifier.widthIn(max = 640.dp).fillMaxWidth()

@Composable
private fun PageCard(modifier: Modifier = pageItem, content: @Composable () -> Unit) {
    Card(
        modifier = modifier,
        colors =
            CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        content()
    }
}

@Composable
private fun ErrorLine(error: UiText, onRetry: () -> Unit) {
    PageCard {
        Row(
            modifier =
                Modifier.padding(
                    start = MaterialTheme.spacings.default,
                    end = MaterialTheme.spacings.small,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = error.asString(),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
            )
            TextButton(onClick = onRetry) { Text(stringResource(CoreR.string.retry)) }
        }
    }
}

@Composable
private fun Header(status: SystemStatus, state: ServerPageState) {
    val context = LocalContext.current
    PageCard {
        Column(
            modifier = Modifier.padding(MaterialTheme.spacings.default),
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.spacings.small),
        ) {
            Text(
                text = status.name,
                modifier = Modifier.semantics { heading() },
                style = MaterialTheme.typography.headlineSmall,
            )
            status.version?.let {
                MetadataLine(stringResource(AdminR.string.ce_admin_version, it))
            }
            if (status.restartNeeded || status.updateAvailable) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacings.small),
                    verticalArrangement = Arrangement.spacedBy(MaterialTheme.spacings.small),
                ) {
                    if (status.restartNeeded) {
                        Chip(stringResource(AdminR.string.ce_admin_restart_needed))
                    }
                    if (status.updateAvailable) {
                        Chip(stringResource(AdminR.string.ce_admin_update_available))
                    }
                }
            }
            state.storage?.let {
                MetadataLine(
                    stringResource(
                        AdminR.string.ce_admin_free_space,
                        Formatter.formatShortFileSize(context, it.freeBytes),
                        Formatter.formatShortFileSize(context, it.totalBytes),
                    ),
                )
            }
            state.counts?.let { Counts(it) }
        }
    }
}

@Composable
private fun Counts(counts: MediaCounts) {
    val number = NumberFormat.getIntegerInstance()
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacings.large),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.spacings.small),
    ) {
        for ((count, label) in
            listOf(
                counts.movies to CoreR.string.movies_label,
                counts.shows to CoreR.string.shows_label,
                counts.episodes to CoreR.string.episodes_label,
            )) {
            Column(modifier = Modifier.semantics(mergeDescendants = true) {}) {
                Text(number.format(count), style = MaterialTheme.typography.titleMedium)
                MetadataLine(stringResource(label))
            }
        }
    }
}

@Composable
private fun MetadataLine(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        modifier = modifier,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.labelMedium,
    )
}

@Composable
private fun Chip(text: String) {
    Text(
        text = text,
        modifier =
            Modifier.clip(MaterialTheme.shapes.small)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .padding(
                    horizontal = MaterialTheme.spacings.small,
                    vertical = MaterialTheme.spacings.extraSmall,
                ),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.labelMedium,
    )
}

@Composable
private fun Restarting() {
    PageCard {
        Row(
            modifier = Modifier.padding(MaterialTheme.spacings.default),
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacings.default),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
            Text(
                text = stringResource(AdminR.string.ce_admin_restarting),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

private fun LazyListScope.nowPlaying(
    streams: List<ServerStream>,
    onAction: (ServerPageAction) -> Unit,
) {
    item(key = "now playing") {
        Text(
            text = stringResource(AdminR.string.ce_admin_now_playing),
            modifier = pageItem.padding(top = MaterialTheme.spacings.small).semantics { heading() },
            style = MaterialTheme.typography.titleMedium,
        )
    }
    if (streams.isEmpty()) {
        item(key = "nothing") {
            Text(
                text = stringResource(AdminR.string.ce_admin_nothing_playing),
                modifier = pageItem,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
    items(streams, key = { "stream ${it.id.value}" }) { stream ->
        StreamCard(
            stream = stream,
            onClick = { onAction(ServerPageAction.OnStreamClick(stream.id)) },
            modifier = pageItem.animateItem(),
        )
    }
}

@Composable
private fun StreamCard(stream: ServerStream, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Card(
        onClick = onClick,
        modifier = modifier.testTag("ce_admin_stream"),
        colors =
            CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Row(
            modifier = Modifier.padding(MaterialTheme.spacings.medium),
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacings.medium),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StreamPoster(stream, width = 64.dp)
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(MaterialTheme.spacings.extraSmall),
            ) {
                Text(
                    text = stream.heading(),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleMedium,
                )
                stream.episodeLine()?.let {
                    Text(
                        text = it,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                MetadataLine(stream.whoAndWhere())
                MetadataLine(
                    listOfNotNull(stream.deliveryLine(), stream.transcode?.reasonsText())
                        .joinToString(" · "),
                )
                StreamProgress(stream)
            }
        }
    }
}

@Composable
private fun Actions(state: ServerPageState, onAction: (ServerPageAction) -> Unit) {
    PageCard {
        ScanRow(
            scan = state.scan,
            scanning = state.scanning,
            enabled = !state.restarting,
            onClick = { onAction(ServerPageAction.OnScanClick) },
        )
        state.dashboardUrl?.let { url ->
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            ActionRow(
                icon = CoreR.drawable.ic_external_link,
                text = stringResource(AdminR.string.ce_admin_dashboard),
                onClick = { onAction(ServerPageAction.OnDashboardClick(url)) },
            )
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        ActionRow(
            icon = CoreR.drawable.ic_rotate_ccw,
            text = stringResource(AdminR.string.ce_admin_restart),
            onClick = { onAction(ServerPageAction.OnRestartClick) },
            enabled = !state.restarting,
            color = MaterialTheme.colorScheme.error,
        )
    }
}

@Composable
private fun ScanRow(scan: LibraryScan, scanning: Boolean, enabled: Boolean, onClick: () -> Unit) {
    ActionRow(
        icon = CoreR.drawable.ic_search,
        text =
            stringResource(
                if (scanning) AdminR.string.ce_admin_scanning else AdminR.string.ce_admin_scan,
            ),
        onClick = onClick,
        enabled = enabled && !scanning,
        // Under way, not unavailable: only the button is off.
        dimmed = !enabled,
        trailing =
            scan.progress
                ?.takeIf { scanning }
                ?.let { NumberFormat.getPercentInstance().format(it.toDouble()) },
    ) {
        if (scanning) {
            val progress = scan.progress
            val modifier =
                Modifier.fillMaxWidth()
                    .padding(top = MaterialTheme.spacings.small)
                    .testTag("ce_admin_scan_progress")
            val trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
            if (progress == null) {
                LinearProgressIndicator(modifier = modifier, trackColor = trackColor)
            } else {
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = modifier,
                    trackColor = trackColor,
                    drawStopIndicator = {},
                )
            }
        }
    }
}

@Composable
private fun ActionRow(
    icon: Int,
    text: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    dimmed: Boolean = !enabled,
    color: Color = MaterialTheme.colorScheme.onSurface,
    trailing: String? = null,
    below: @Composable () -> Unit = {},
) {
    Surface(
        onClick = onClick,
        modifier = Modifier.semantics { role = Role.Button },
        enabled = enabled,
        color = Color.Transparent,
        contentColor = if (dimmed) color.copy(alpha = 0.38f) else color,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(MaterialTheme.spacings.default),
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacings.default),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painter = painterResource(icon), contentDescription = null)
            Column(modifier = Modifier.weight(1f)) {
                Row(horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacings.small)) {
                    Text(
                        text = text,
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    trailing?.let { MetadataLine(it, Modifier.align(Alignment.CenterVertically)) }
                }
                below()
            }
        }
    }
}

@Composable
internal fun RestartDialog(
    serverName: String,
    streams: Int,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(AdminR.string.ce_admin_restart_title, serverName)) },
        text = {
            Text(
                listOfNotNull(
                        if (streams == 0) null
                        else
                            pluralStringResource(
                                AdminR.plurals.ce_admin_restart_streams,
                                streams,
                                streams,
                            ),
                        stringResource(AdminR.string.ce_admin_restart_away),
                    )
                    .joinToString(" "),
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(
                    text = stringResource(AdminR.string.ce_admin_restart_confirm),
                    color = MaterialTheme.colorScheme.error,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(CoreR.string.cancel)) }
        },
    )
}

internal val previewStreams =
    listOf(
        ServerStream(
            id = ServerStreamId("1"),
            itemId = "pilot".toItemId(),
            title = "Pilot",
            showName = "Example Show",
            seasonNumber = 1,
            episodeNumber = 1,
            userName = "Robin",
            deviceName = "Living room",
            clientName = "Ephyra",
            clientVersion = "2.0.0",
            positionTicks = 12 * Ticks.PER_MINUTE,
            runtimeTicks = 45 * Ticks.PER_MINUTE,
            delivery = StreamDelivery.TRANSCODE,
            transcode =
                StreamTranscode(
                    reasons = listOf(TranscodeReason("VideoCodecNotSupported")),
                    bitrate = 4_200_000,
                    videoCodec = "h264",
                    audioCodec = "aac",
                    width = 1280,
                    height = 720,
                ),
            canStop = true,
            canShowMessages = true,
        ),
        ServerStream(
            id = ServerStreamId("2"),
            itemId = "movie".toItemId(),
            title = "Example Movie",
            userName = "Sam",
            deviceName = "Tablet",
            clientName = "Jellyfin Web",
            positionTicks = 30 * Ticks.PER_MINUTE,
            runtimeTicks = 90 * Ticks.PER_MINUTE,
            paused = true,
        ),
    )

@PreviewScreenSizes
@Composable
private fun ServerPageLayoutPreview() {
    FindroidTheme {
        ServerPageLayout(
            state =
                ServerPageState(
                    status =
                        SystemStatus(
                            "Home",
                            "10.11.0",
                            restartNeeded = true,
                            updateAvailable = true,
                        ),
                    storage = ServerStorage(400L shl 30, 2_000L shl 30),
                    counts = MediaCounts(movies = 812, shows = 64, episodes = 3_120),
                    streams = previewStreams,
                    scan = LibraryScan(running = true, progress = 0.4f),
                    dashboardUrl = "http://server/web/#/dashboard",
                ),
            onAction = {},
        )
    }
}
