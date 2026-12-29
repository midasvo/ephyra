package dev.jdtech.jellyfin.ce.presentation.pin

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import dev.jdtech.jellyfin.ce.ui.TvSafeArea
import dev.jdtech.jellyfin.ce.ui.components.TvDialog
import dev.jdtech.jellyfin.presentation.theme.spacings
import dev.jdtech.jellyfin.setup.R as SetupR
import dev.jdtech.jellyfin.setup.presentation.pin.PinPrompt
import dev.jdtech.jellyfin.setup.presentation.users.UsersAction
import dev.jdtech.jellyfin.setup.presentation.users.UsersState

/**
 * CE (#299): asks for a PIN in a dialog on TV. Back cancels. [stepKey] starts the pad over for a
 * new step of the same prompt.
 */
@Composable
fun TvPinDialog(
    prompt: PinPrompt,
    title: String,
    onSubmit: (String) -> Unit,
    onDismiss: () -> Unit,
    message: String? = null,
    footnote: String? = null,
    stepKey: Any? = null,
) {
    val pin = rememberTvPinState(prompt, stepKey)

    // The platform's own width (440 dp here) has no room for the text beside the pad.
    TvDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            shape = MaterialTheme.shapes.large,
            modifier = Modifier.width(640.dp).heightIn(max = TvSafeArea.height),
        ) {
            // #1456: the text is beside the pad, as on the PIN gate. Above and below it, the dialog
            // was higher than the TV safe area at Large.
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(MaterialTheme.spacings.default),
                modifier = Modifier.padding(MaterialTheme.spacings.default),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = title, style = MaterialTheme.typography.headlineSmall)
                    if (message != null) {
                        Spacer(modifier = Modifier.height(MaterialTheme.spacings.extraSmall))
                        Text(
                            text = message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (footnote != null) {
                        Spacer(modifier = Modifier.height(MaterialTheme.spacings.medium))
                        Text(
                            text = footnote,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                // A fixed width, so the pad stays in place when its error message comes and goes.
                TvPinPad(
                    prompt = prompt,
                    pin = pin,
                    onSubmit = onSubmit,
                    modifier = Modifier.width(280.dp),
                )
            }
        }
    }
}

/** CE (#299): the PIN asked before switching to a locked profile from the user list. */
@Composable
fun TvSwitchPinDialog(state: UsersState, onAction: (UsersAction) -> Unit) {
    val prompt = state.pinPrompt ?: return
    TvPinDialog(
        prompt = prompt,
        title = stringResource(SetupR.string.ce_profile_pin_enter, prompt.userName),
        footnote = stringResource(SetupR.string.ce_profile_pin_forgot),
        onSubmit = { onAction(UsersAction.OnPinSubmit(it)) },
        onDismiss = { onAction(UsersAction.OnPinDismiss) },
    )
}
