package dev.jdtech.jellyfin.viewmodels

import dev.jdtech.jellyfin.viewmodels.AppliedSetupMode.Change
import kotlin.test.assertEquals
import org.junit.jupiter.api.Test

/** CE (#1359): when the navigation starts the setup flow over. */
class AppliedSetupModeTest {
    @Test
    fun `removing the only server ends on the start of the setup, in whichever order it is seen`() {
        val inSteps = AppliedSetupMode(setupComplete = true, hasServers = true)
        assertEquals(Change.RESTART_SETUP, inSteps.apply(setupComplete = false, hasServers = true))
        assertEquals(Change.RESTART_SETUP, inSteps.apply(setupComplete = false, hasServers = false))
        assertEquals(Change.NONE, inSteps.apply(setupComplete = false, hasServers = false))

        val atOnce = AppliedSetupMode(setupComplete = true, hasServers = true)
        assertEquals(Change.RESTART_SETUP, atOnce.apply(setupComplete = false, hasServers = false))
        assertEquals(Change.NONE, atOnce.apply(setupComplete = false, hasServers = false))
    }

    @Test
    fun `adding a server and signing in does not start the setup over`() {
        val mode = AppliedSetupMode(setupComplete = false, hasServers = false)
        assertEquals(Change.NONE, mode.apply(setupComplete = false, hasServers = true))
        assertEquals(Change.SETUP_COMPLETED, mode.apply(setupComplete = true, hasServers = true))
        assertEquals(Change.NONE, mode.apply(setupComplete = true, hasServers = true))
    }
}
