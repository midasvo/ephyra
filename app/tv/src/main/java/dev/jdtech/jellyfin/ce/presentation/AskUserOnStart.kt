package dev.jdtech.jellyfin.ce.presentation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue

/**
 * "Ask who is watching" (#245): calls [onAsk] when the app starts in a profile and [ask] is true.
 * Saved, so a rotation does not ask again.
 *
 * #1408: an app that starts without a current user shows the setup screens, and its user picks a
 * profile there. It does not ask after that.
 *
 * Only [setupComplete] starts it again: flipping the switch in Settings does not show the screen
 * there and then.
 */
@Composable
fun AskUserOnStart(setupComplete: Boolean, ask: Boolean, onAsk: () -> Unit) {
    var started by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(setupComplete) {
        if (started) return@LaunchedEffect
        started = true
        if (setupComplete && ask) onAsk()
    }
}
