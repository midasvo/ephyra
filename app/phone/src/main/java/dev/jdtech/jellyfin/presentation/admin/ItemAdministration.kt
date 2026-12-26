package dev.jdtech.jellyfin.presentation.admin

import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.jdtech.jellyfin.admin.R as AdminR
import dev.jdtech.jellyfin.admin.presentation.ItemMetadataAction
import dev.jdtech.jellyfin.admin.presentation.ItemMetadataEvent
import dev.jdtech.jellyfin.admin.presentation.ItemMetadataViewModel
import dev.jdtech.jellyfin.core.R as CoreR
import dev.jdtech.jellyfin.domain.common.model.ItemId
import dev.jdtech.jellyfin.utils.ObserveAsEvents

/** CE (#1379): what an administrator can do with an item from its page. */
data class ItemAdministration(val onRefreshMetadata: (ItemId) -> Unit)

/**
 * Null for everyone but an administrator, for one who hid it, and where nothing provides it
 * (previews, tests).
 */
val LocalItemAdministration = compositionLocalOf<ItemAdministration?> { null }

/** What [LocalItemAdministration] is for the user in use. One for all item pages. */
@Composable
fun rememberItemAdministration(
    viewModel: ItemMetadataViewModel = hiltViewModel(),
): ItemAdministration? {
    val context = LocalContext.current
    val state by viewModel.state.collectAsStateWithLifecycle()

    ObserveAsEvents(viewModel.events) { event ->
        when (event) {
            is ItemMetadataEvent.ShowMessage ->
                Toast.makeText(context, event.text.asString(context.resources), Toast.LENGTH_SHORT)
                    .show()
        }
    }

    return remember(viewModel, state.canRefresh) {
        if (state.canRefresh) {
            ItemAdministration { viewModel.onAction(ItemMetadataAction.OnRefresh(it)) }
        } else null
    }
}

/** The overflow button of an item's page and its menu; nothing for who has nothing in it. */
@Composable
fun ItemAdministrationMenu(itemId: ItemId) {
    val administration = LocalItemAdministration.current ?: return
    var open by remember { mutableStateOf(false) }

    Box {
        FilledTonalIconButton(onClick = { open = true }) {
            Icon(
                painter = painterResource(CoreR.drawable.ic_ellipsis_vertical),
                contentDescription = stringResource(AdminR.string.ce_admin_more_options),
            )
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(AdminR.string.ce_admin_refresh_metadata)) },
                onClick = {
                    open = false
                    administration.onRefreshMetadata(itemId)
                },
            )
        }
    }
}
