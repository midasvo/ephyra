package dev.jdtech.jellyfin

import android.app.Application
import androidx.activity.ComponentActivity
import dev.jdtech.jellyfin.core.R as CoreR
import dev.jdtech.jellyfin.databinding.ActivityPlayerBinding
import kotlin.test.assertFalse
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.junit.jupiter.RobolectricExtension

/**
 * #1468: after a D-pad or keyboard key the player view has focus (#448), and Android drew its
 * default focus highlight over the whole video: a grey haze, plain to see on the black bars of an
 * OLED screen, until a touch.
 */
@ExtendWith(RobolectricExtension::class)
@Config(sdk = [34], application = Application::class)
class PlayerFocusHighlightTest {
    @Test
    fun `the player view draws no default focus highlight over the video`() {
        val activity = Robolectric.buildActivity(ComponentActivity::class.java)
        activity.get().setTheme(CoreR.style.Theme_Findroid_Player)
        activity.setup()
        val binding = ActivityPlayerBinding.inflate(activity.get().layoutInflater)

        assertFalse(binding.playerView.defaultFocusHighlightEnabled)
    }
}
