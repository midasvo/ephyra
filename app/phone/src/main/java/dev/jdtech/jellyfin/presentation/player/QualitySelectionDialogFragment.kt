package dev.jdtech.jellyfin.presentation.player

import android.app.Dialog
import android.os.Bundle
import android.view.View
import android.widget.TextView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.fragment.app.DialogFragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import dev.jdtech.jellyfin.BasePlayerActivity
import dev.jdtech.jellyfin.R as AppR
import dev.jdtech.jellyfin.player.local.R
import dev.jdtech.jellyfin.player.local.domain.NowPlaying
import dev.jdtech.jellyfin.player.local.presentation.PlayerViewModel
import dev.jdtech.jellyfin.settings.domain.VideoQualities
import java.lang.IllegalStateException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class QualitySelectionDialogFragment : DialogFragment() {
    private val viewModel: PlayerViewModel
        get() = (requireActivity() as BasePlayerActivity).viewModel

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val qualityBitrates = VideoQualities.bitrates
        val qualityTexts = qualityBitrates.map { bitrate ->
            VideoQualities.label(bitrate) ?: getString(R.string.video_quality_original)
        }

        return activity?.let { activity ->
            // CE (#1016): the title carries a line that says what plays now.
            val title = activity.layoutInflater.inflate(AppR.layout.dialog_quality_title, null)
            val nowPlaying = title.findViewById<TextView>(AppR.id.quality_now_playing)
            showNowPlaying(nowPlaying)
            val builder = MaterialAlertDialogBuilder(activity)
            builder.setCustomTitle(title).setSingleChoiceItems(
                qualityTexts.toTypedArray(),
                qualityBitrates.indexOf(viewModel.maxBitrate),
            ) { dialog, which ->
                viewModel.selectMaxBitrate(qualityBitrates[which])
                dialog.dismiss()
            }
            // The size is known once a frame is decoded, and the next item can start while the
            // dialog is open: read it again every second.
            lifecycleScope.launch {
                repeatOnLifecycle(Lifecycle.State.STARTED) {
                    while (true) {
                        showNowPlaying(nowPlaying)
                        delay(NOW_PLAYING_REFRESH_MS)
                    }
                }
            }
            builder.create()
        } ?: throw IllegalStateException("Activity cannot be null")
    }

    private fun showNowPlaying(view: TextView) {
        val text = viewModel.nowPlaying()?.text(words)
        view.text = text
        view.visibility = if (text == null) View.GONE else View.VISIBLE
    }

    private val words =
        object : NowPlaying.Words {
            override val original: String
                get() = getString(R.string.ce_now_playing_original)

            override val converted: String
                get() = getString(R.string.ce_now_playing_converted)

            override val download: String
                get() = getString(R.string.ce_now_playing_download)

            override fun upTo(bitrate: String) = getString(R.string.ce_now_playing_up_to, bitrate)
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

    private companion object {
        const val NOW_PLAYING_REFRESH_MS = 1_000L
    }
}
