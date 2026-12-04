package dev.jdtech.jellyfin.player.local.engine.mpv

/** A corrective seek must finish even while paused, when the playback stall watch is inactive. */
internal class MpvSeekCompletion(private val timeoutMs: Long = MpvStallWatch.GIVE_UP_MS) {
    private var startedMs: Long? = null
    private var pendingTargetMs = 0L
    private var retryTargetMs: Long? = null

    fun awaitRestart(nowMs: Long) {
        startedMs = nowMs
        pendingTargetMs = 0L
    }

    fun supersede(nowMs: Long, positionMs: Long): Boolean {
        if (startedMs == null) return false
        startedMs = nowMs
        pendingTargetMs = positionMs
        return true
    }

    fun clear() {
        startedMs = null
    }

    fun newLoad() {
        clear()
        retryTargetMs = null
    }

    fun retryPositionMs(currentPositionMs: Long): Long = retryTargetMs ?: currentPositionMs

    fun timedOut(nowMs: Long): Boolean {
        val started = startedMs ?: return false
        if (nowMs - started < timeoutMs) return false
        clear()
        retryTargetMs = pendingTargetMs
        return true
    }
}
