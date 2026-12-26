package dev.jdtech.jellyfin

import android.app.Application
import android.view.LayoutInflater
import android.view.View
import androidx.test.core.app.ApplicationProvider
import dev.jdtech.jellyfin.player.local.R as LocalR
import kotlin.test.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.robolectric.annotation.Config
import org.robolectric.junit.jupiter.RobolectricExtension

/** #1399: a screen reader called the button that unlocks the player "Select playback speed". */
@ExtendWith(RobolectricExtension::class)
@Config(sdk = [34], application = Application::class)
class PlayerUnlockButtonNameTest {
    @Test
    fun `the unlock button says that it unlocks`() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val controls = LayoutInflater.from(context).inflate(R.layout.exo_locked_controls, null)

        assertEquals(
            context.getString(LocalR.string.ce_player_controls_unlock),
            controls.findViewById<View>(R.id.btn_unlock).contentDescription,
        )
    }
}
