package dev.jdtech.jellyfin.player.cast

/**
 * Whether what the receiver plays has been picked up. The receiver sends its status often, so after
 * a lookup that failed a status tries again only once [RETRY_AFTER_MS] has passed (#1437). [nowMs]
 * is a monotonic clock in milliseconds.
 */
internal class CastRestoration(private val nowMs: () -> Long) {
    /** Picked up, being picked up, or replaced by something the user started. */
    var done = false

    private var failedAt: Long? = null

    /** Whether to pick it up now. [atOnce]: another server or user is on, so do not wait. */
    fun isDue(atOnce: Boolean): Boolean {
        val waits = failedAt?.let { nowMs() - it < RETRY_AFTER_MS } == true
        return !done && (atOnce || !waits)
    }

    fun failed() {
        done = false
        failedAt = nowMs()
    }

    /** Another Cast session. */
    fun reset() {
        done = false
        failedAt = null
    }

    companion object {
        const val RETRY_AFTER_MS = 5_000L
    }
}
