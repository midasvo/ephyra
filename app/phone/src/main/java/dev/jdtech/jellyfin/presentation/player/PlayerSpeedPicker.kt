package dev.jdtech.jellyfin.presentation.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import dev.jdtech.jellyfin.core.R as CoreR
import dev.jdtech.jellyfin.domain.playback.rule.PlaybackSpeeds
import dev.jdtech.jellyfin.player.local.R as PlayerR

/**
 * CE (#1386, ADR 0005): the content of the playback speed dialog: a slider with a minus and a plus
 * button for any speed, and the presets.
 *
 * The buttons and the slider keep the dialog open, so the speed can be tuned by ear; a preset is
 * one tap and closes it ([onPresetPicked]). The slider applies its speed when it is let go: every
 * change makes the audio pipeline start over, which a drag would do dozens of times.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PlayerSpeedPicker(
    initialSpeed: Float,
    onSpeedChanged: (Float) -> Unit,
    onPresetPicked: (Float) -> Unit,
) {
    var speed by remember { mutableFloatStateOf(initialSpeed) }
    val locale = LocalConfiguration.current.locales[0]
    val label = PlaybackSpeeds.label(speed, locale)
    val title = stringResource(PlayerR.string.select_playback_speed)
    val apply = { newSpeed: Float ->
        speed = newSpeed
        onSpeedChanged(newSpeed)
    }

    Column(
        modifier =
            Modifier.fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onSurface,
            // A screen reader says the new speed after a press on a button.
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            StepButton(
                icon = CoreR.drawable.ic_minus_fat,
                description = stringResource(PlayerR.string.ce_decrease_speed),
                enabled = speed > PlaybackSpeeds.MIN,
                onClick = { apply(PlaybackSpeeds.slower(speed)) },
            )
            Slider(
                value = speed,
                onValueChange = { speed = PlaybackSpeeds.nearest(it) },
                onValueChangeFinished = { onSpeedChanged(speed) },
                valueRange = PlaybackSpeeds.MIN..PlaybackSpeeds.MAX,
                // The stops between the two ends. Their marks would be a solid row of dots.
                steps = PlaybackSpeeds.STEP_COUNT - 1,
                colors =
                    SliderDefaults.colors(
                        activeTickColor = Color.Transparent,
                        inactiveTickColor = Color.Transparent,
                    ),
                modifier =
                    Modifier.weight(1f).semantics {
                        contentDescription = title
                        stateDescription = label
                    },
            )
            StepButton(
                icon = CoreR.drawable.ic_plus,
                description = stringResource(PlayerR.string.ce_increase_speed),
                enabled = speed < PlaybackSpeeds.MAX,
                onClick = { apply(PlaybackSpeeds.faster(speed)) },
            )
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        ) {
            PlaybackSpeeds.PRESETS.forEachIndexed { index, preset ->
                FilterChip(
                    selected = index == PlaybackSpeeds.presetIndex(speed),
                    onClick = { onPresetPicked(preset) },
                    label = { Text(PlaybackSpeeds.label(preset, locale)) },
                )
            }
        }
    }
}

@Composable
private fun StepButton(icon: Int, description: String, enabled: Boolean, onClick: () -> Unit) {
    FilledTonalIconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(48.dp)) {
        Icon(
            painter = painterResource(icon),
            contentDescription = description,
            modifier = Modifier.size(20.dp),
        )
    }
}

@Preview(widthDp = 480)
@Composable
private fun PlayerSpeedPickerPreview() {
    PlayerTheme(dynamicColor = false) {
        PlayerSpeedPicker(initialSpeed = 1.1f, onSpeedChanged = {}, onPresetPicked = {})
    }
}
