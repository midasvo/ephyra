package dev.jdtech.jellyfin.ce.presentation.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import dev.jdtech.jellyfin.presentation.theme.spacings

/**
 * CE (#1463): the top of every settings screen. The small line is the page above this one
 * ([parent]), then the [title], then one line on what the screen is for ([summary]).
 *
 * The settings pages, Home rows, External ratings, About and the screensaver settings each had a
 * header of their own, in five sizes, so the title jumped from one screen to the next.
 */
@Composable
fun TvSettingsHeader(
    title: String,
    modifier: Modifier = Modifier,
    parent: String? = null,
    summary: String? = null,
) {
    Column(modifier = modifier) {
        if (parent != null) {
            Text(
                text = parent,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(text = title, style = MaterialTheme.typography.headlineLarge)
        if (summary != null) {
            Text(
                text = summary,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(modifier = Modifier.height(MaterialTheme.spacings.medium))
    }
}
