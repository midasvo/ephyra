package dev.jdtech.jellyfin.ce.presentation.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.FilterChip
import androidx.tv.material3.Icon
import androidx.tv.material3.IconButton
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import androidx.tv.material3.Text
import dev.jdtech.jellyfin.ce.ui.components.TvDialog
import dev.jdtech.jellyfin.ce.ui.components.radioState
import dev.jdtech.jellyfin.core.R as CoreR
import dev.jdtech.jellyfin.domain.playback.rule.PlaybackSpeeds
import dev.jdtech.jellyfin.player.local.R as PlayerR
import dev.jdtech.jellyfin.presentation.theme.FindroidTheme
import dev.jdtech.jellyfin.presentation.theme.spacings

/**
 * CE (#1386, ADR 0005): the playback speeds for the TV player: a minus and a plus button for any
 * speed, above a row with the presets. A remote has no slider to drag, so the buttons do that part.
 *
 * The buttons keep the dialog open; a preset closes it, as in [TvSelectionDialog]. The preset that
 * plays has focus when it opens, or the one closest to a speed between them.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun TvSpeedDialog(initialSpeed: Float, onSpeedChanged: (Float) -> Unit, onDismiss: () -> Unit) {
    var speed by remember { mutableFloatStateOf(initialSpeed) }
    val locale = LocalConfiguration.current.locales[0]
    val apply = { newSpeed: Float ->
        speed = newSpeed
        onSpeedChanged(newSpeed)
    }
    val chips = remember { PlaybackSpeeds.PRESETS.map { FocusRequester() } }
    // The platform's own width (440 dp here) cuts off the last presets.
    TvDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier.width(600.dp),
            shape = RoundedCornerShape(12.dp),
            colors = SurfaceDefaults.colors(containerColor = MaterialTheme.colorScheme.surface),
        ) {
            Column(modifier = Modifier.padding(MaterialTheme.spacings.large)) {
                Text(
                    text = stringResource(PlayerR.string.select_playback_speed),
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(modifier = Modifier.height(MaterialTheme.spacings.medium))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacings.medium),
                ) {
                    Text(
                        text = PlaybackSpeeds.label(speed, locale),
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier =
                            Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                    )
                    // Down goes to the preset closest to the speed, not to the one below the
                    // button.
                    val below = chips[PlaybackSpeeds.nearestPresetIndex(speed)]
                    StepButton(
                        icon = CoreR.drawable.ic_minus_fat,
                        description = stringResource(PlayerR.string.ce_decrease_speed),
                        down = below,
                        onClick = { apply(PlaybackSpeeds.slower(speed)) },
                    )
                    StepButton(
                        icon = CoreR.drawable.ic_plus,
                        description = stringResource(PlayerR.string.ce_increase_speed),
                        down = below,
                        onClick = { apply(PlaybackSpeeds.faster(speed)) },
                    )
                }
                Spacer(modifier = Modifier.height(MaterialTheme.spacings.medium))

                val initial = remember { PlaybackSpeeds.nearestPresetIndex(initialSpeed) }
                LaunchedEffect(Unit) { chips[initial].requestFocus() }
                val selectedIndex = PlaybackSpeeds.presetIndex(speed)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    PlaybackSpeeds.PRESETS.forEachIndexed { index, preset ->
                        FilterChip(
                            selected = index == selectedIndex,
                            onClick = {
                                apply(preset)
                                onDismiss()
                            },
                            modifier =
                                Modifier.radioState(index == selectedIndex)
                                    .focusRequester(chips[index]),
                        ) {
                            Text(text = PlaybackSpeeds.label(preset, locale), maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StepButton(
    icon: Int,
    description: String,
    down: FocusRequester,
    onClick: () -> Unit,
) {
    IconButton(onClick = onClick, modifier = Modifier.focusProperties { this.down = down }) {
        Icon(
            painter = painterResource(icon),
            contentDescription = description,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Preview(device = "id:tv_1080p")
@Composable
private fun TvSpeedDialogPreview() {
    FindroidTheme { TvSpeedDialog(initialSpeed = 1.1f, onSpeedChanged = {}, onDismiss = {}) }
}
