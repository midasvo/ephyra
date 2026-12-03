package dev.jdtech.jellyfin.player.local.engine.mpv

/** A corrective seek must finish even while paused, when the playback stall watch is inactive. */
internal class MpvSeekCompletion(private val timeoutMs: Long = MpvStallWatch.GIVE_UP_MS) {
    private var startedMs: Long? = null

    fun awaitRestart(nowMs: Long) {
        startedMs = nowMs
    }

    fun clear() {
        startedMs = null
    }

    fun timedOut(nowMs: Long): Boolean {
        val started = startedMs ?: return false
        if (nowMs - started < timeoutMs) return false
        clear()
        return true
    }
}
