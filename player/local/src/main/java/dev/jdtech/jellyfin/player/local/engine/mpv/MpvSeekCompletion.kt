package dev.jdtech.jellyfin.player.local.engine.mpv

/** A corrective seek must finish even while paused, when the playback stall watch is inactive. */
internal class MpvSeekCompletion(private val timeoutMs: Long = MpvStallWatch.GIVE_UP_MS) {
    private var startedMs: Long? = null
    private var retryFromBeginning = false

    fun awaitRestart(nowMs: Long) {
        startedMs = nowMs
    }

    fun clear() {
        startedMs = null
    }

    fun newLoad() {
        clear()
        retryFromBeginning = false
    }

    fun retryPositionMs(currentPositionMs: Long): Long =
        if (retryFromBeginning) 0L else currentPositionMs

    fun timedOut(nowMs: Long): Boolean {
        val started = startedMs ?: return false
        if (nowMs - started < timeoutMs) return false
        clear()
        retryFromBeginning = true
        return true
    }
}
