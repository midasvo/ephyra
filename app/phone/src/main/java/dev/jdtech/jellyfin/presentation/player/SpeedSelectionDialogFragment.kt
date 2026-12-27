package dev.jdtech.jellyfin.presentation.player

import android.app.Dialog
import android.os.Bundle
import androidx.compose.ui.platform.ComposeView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.fragment.app.DialogFragment
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import dev.jdtech.jellyfin.BasePlayerActivity
import dev.jdtech.jellyfin.player.local.R
import dev.jdtech.jellyfin.player.local.presentation.PlayerViewModel

class SpeedSelectionDialogFragment : DialogFragment() {
    private val viewModel: PlayerViewModel
        get() = (requireActivity() as BasePlayerActivity).viewModel

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val activity = requireActivity() as BasePlayerActivity
        // CE (#1386): in the same Material dialog as the other choices, so it opens and looks
        // alike.
        val content =
            ComposeView(activity).apply {
                setContent {
                    PlayerTheme(activity.dynamicColors) {
                        PlayerSpeedPicker(
                            initialSpeed = viewModel.playbackSpeed,
                            onSpeedChanged = viewModel::selectSpeed,
                            onPresetPicked = { speed ->
                                viewModel.selectSpeed(speed)
                                dismiss()
                            },
                        )
                    }
                }
            }
        return MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.select_playback_speed)
            .setView(content)
            .create()
    }

    override fun onDestroy() {
        super.onDestroy()
        // Fix for hiding the system bars on API < 30
        activity?.window?.let {
            WindowCompat.getInsetsController(it, it.decorView).apply {
                systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                hide(WindowInsetsCompat.Type.systemBars())
            }
        }
    }
}
