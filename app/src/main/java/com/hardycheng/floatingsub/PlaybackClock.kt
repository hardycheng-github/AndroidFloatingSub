package com.hardycheng.floatingsub

class PlaybackClock {
    enum class Mode { AUTO, MANUAL }

    enum class Command { PAUSE, PLAY }

    var mode: Mode = Mode.AUTO
        private set

    var offsetMs: Long = 0L

    private var anchorPositionMs = 0L
    private var anchorElapsedMs = 0L
    private var speed = 1f
    private var lastSpeed = 1f
    private var paused = false
    private var started = false
    private var lastCommand: Command? = null
    private var lastCommandElapsedMs = 0L
    private var lastAppliedPositionMs = Long.MIN_VALUE
    private var notPlayingSinceMs = -1L

    fun isPaused(): Boolean = paused

    fun rawPositionMs(now: Long): Long {
        if (!started) {
            return 0L
        }
        if (paused) {
            return anchorPositionMs
        }
        val delta = ((now - anchorElapsedMs) * speed).toLong()
        return anchorPositionMs + delta
    }

    fun displayPositionMs(now: Long): Long = rawPositionMs(now) + offsetMs

    fun userPause(now: Long) {
        anchorPositionMs = rawPositionMs(now)
        anchorElapsedMs = now
        paused = true
        started = true
        lastCommand = Command.PAUSE
        lastCommandElapsedMs = now
    }

    fun seekPaused(positionMs: Long, now: Long) {
        anchorPositionMs = positionMs
        anchorElapsedMs = now
        paused = true
        started = true
        lastCommand = null
    }

    fun userPlay(now: Long) {
        anchorPositionMs = rawPositionMs(now)
        anchorElapsedMs = now
        paused = false
        started = true
        if (mode == Mode.MANUAL) {
            speed = 1f
        }
        lastCommand = Command.PLAY
        lastCommandElapsedMs = now
    }

    fun abandonCommandAndFollow(now: Long) {
        val position = rawPositionMs(now)
        lastCommand = null
        paused = false
        started = true
        anchorPositionMs = position
        anchorElapsedMs = now
        if (mode == Mode.AUTO) {
            speed = lastSpeed
        }
    }

    fun switchToManual(now: Long) {
        val position = rawPositionMs(now)
        mode = Mode.MANUAL
        speed = 1f
        paused = false
        started = true
        anchorPositionMs = position
        anchorElapsedMs = now
        lastCommand = null
    }

    fun switchToAuto(now: Long) {
        val position = rawPositionMs(now)
        mode = Mode.AUTO
        anchorPositionMs = position
        anchorElapsedMs = now
        speed = lastSpeed
        paused = false
        started = true
        lastCommand = null
    }

    fun onMedia(
        positionKnown: Boolean,
        positionMs: Long,
        playing: Boolean,
        mediaSpeed: Float,
        now: Long
    ) {
        if (mode != Mode.AUTO) {
            return
        }
        if (!positionKnown) {
            if (!started) {
                started = true
                anchorPositionMs = 0L
                anchorElapsedMs = now
                speed = lastSpeed
                paused = false
            } else if (!paused) {
                speed = lastSpeed
            }
            return
        }
        if (mediaSpeed > 0f) {
            lastSpeed = mediaSpeed
        }
        if (shouldIgnoreMedia(playing, now)) {
            return
        }
        if (playing) {
            notPlayingSinceMs = -1L
            val sameSample = started && !paused && positionMs == lastAppliedPositionMs
            if (!sameSample) {
                anchorPositionMs = positionMs
                anchorElapsedMs = now
                lastAppliedPositionMs = positionMs
            }
            speed = if (lastSpeed > 0f) lastSpeed else 1f
            paused = false
            started = true
            return
        }
        if (notPlayingSinceMs < 0L) {
            notPlayingSinceMs = now
        }
        val pauseConfirmed = paused || now - notPlayingSinceMs >= PAUSE_CONFIRM_MS
        if (!pauseConfirmed) {
            return
        }
        anchorPositionMs = positionMs
        anchorElapsedMs = now
        lastAppliedPositionMs = positionMs
        speed = if (lastSpeed > 0f) lastSpeed else 1f
        paused = true
        started = true
    }

    private fun shouldIgnoreMedia(playing: Boolean, now: Long): Boolean {
        val command = lastCommand ?: return false
        if (now - lastCommandElapsedMs > TRUST_WINDOW_MS) {
            return false
        }
        val contradicts = (command == Command.PAUSE && playing) ||
            (command == Command.PLAY && !playing)
        return contradicts
    }

    companion object {
        const val TRUST_WINDOW_MS = 1_500L
        const val PAUSE_CONFIRM_MS = 400L
    }
}
