package dev.jdtech.jellyfin.ce.ui.components

import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState

/**
 * CE (#1425): a row that is clicked as a whole and only draws a `Switch` or `RadioButton`, which
 * has no semantics without a callback. These tell a screen reader what the row is and its state.
 * They go on the clickable itself and leave focus and clicks alone.
 */
fun Modifier.switchState(on: Boolean): Modifier = semantics {
    role = Role.Switch
    toggleableState = ToggleableState(on)
}

/** The same for a row, or a button, that is one of several to choose from. */
fun Modifier.radioState(selected: Boolean): Modifier = semantics {
    role = Role.RadioButton
    this.selected = selected
}
