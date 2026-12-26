package dev.jdtech.jellyfin.viewmodels

/**
 * Remembers the setup state the back stack was last reconciled for. Deliberately not observable
 * state: it is written during composition, which must not schedule recompositions.
 */
class AppliedSetupMode(private var setupComplete: Boolean, private var hasServers: Boolean) {
    enum class Change {
        NONE,
        SETUP_COMPLETED,
        RESTART_SETUP,
    }

    /**
     * What the back stack needs now. CE (#1359): the setup flow also starts over when its last
     * server goes. Removing the server in use ends the setup before the server's row is gone, or at
     * the same moment, and the app landed on an empty server list or on the welcome screen
     * depending on which came first. Now it is always the welcome screen.
     */
    fun apply(setupComplete: Boolean, hasServers: Boolean): Change {
        val change =
            when {
                setupComplete && !this.setupComplete -> Change.SETUP_COMPLETED
                !setupComplete && this.setupComplete -> Change.RESTART_SETUP
                !setupComplete && this.hasServers && !hasServers -> Change.RESTART_SETUP
                else -> Change.NONE
            }
        this.setupComplete = setupComplete
        this.hasServers = hasServers
        return change
    }
}
