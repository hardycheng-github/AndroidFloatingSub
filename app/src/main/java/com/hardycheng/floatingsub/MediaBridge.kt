package com.hardycheng.floatingsub

import android.media.session.MediaController
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

class MediaBridge {
    val clock = PlaybackClock()
    var controller: MediaController? = null
    var onUncontrollable: (() -> Unit)? = null

    private val handler = Handler(Looper.getMainLooper())
    private var pendingResume: Runnable? = null
    private var progress: ProgressSample? = null

    fun toggle() {
        if (clock.isPaused()) {
            requestPlay(fromLongPress = false)
        } else {
            requestPause()
        }
    }

    fun hasMedia(): Boolean = progress != null

    fun requestPause() {
        val now = SystemClock.elapsedRealtime()
        cancelPending()
        clock.userPause(now)
        val current = controller
        if (current == null) {
            return
        }
        val state = current.playbackState
        val canPause = state != null && state.actions and PlaybackState.ACTION_PAUSE != 0L
        if (!canPause) {
            onUncontrollable?.invoke()
            if (clock.mode == PlaybackClock.Mode.AUTO) {
                clock.abandonCommandAndFollow(now)
            }
            return
        }
        current.transportControls.pause()
    }

    fun requestPlay(fromLongPress: Boolean) {
        val now = SystemClock.elapsedRealtime()
        cancelPending()
        clock.userPlay(now)
        val current = controller
        if (current == null) {
            return
        }
        val state = current.playbackState
        val canPlay = state != null && state.actions and PlaybackState.ACTION_PLAY != 0L
        if (!canPlay) {
            onUncontrollable?.invoke()
            if (clock.mode == PlaybackClock.Mode.AUTO) {
                clock.abandonCommandAndFollow(now)
            }
            return
        }
        val pauseReported = state?.state == PlaybackState.STATE_PAUSED
        if (fromLongPress && !pauseReported) {
            val task = Runnable {
                pendingResume = null
                current.transportControls.play()
            }
            pendingResume = task
            handler.postDelayed(task, RESUME_DELAY_MS)
        } else {
            current.transportControls.play()
        }
    }

    fun onProgress(state: PlaybackState) {
        if (pendingResume != null && state.state == PlaybackState.STATE_PAUSED) {
            cancelPending()
            controller?.transportControls?.play()
        }
        val playing = state.state == PlaybackState.STATE_PLAYING ||
            state.state == PlaybackState.STATE_BUFFERING
        val now = SystemClock.elapsedRealtime()
        progress = ProgressSample(
            positionMs = state.position,
            lastUpdateElapsedMs = alignUpdateElapsed(
                lastUpdate = state.lastPositionUpdateTime,
                nowElapsedMs = now,
                nowWallMs = System.currentTimeMillis()
            ),
            speed = state.playbackSpeed,
            playing = playing
        )
        clock.onMedia(
            positionKnown = true,
            positionMs = estimatedPositionMs(now),
            playing = playing,
            mediaSpeed = state.playbackSpeed,
            now = now
        )
    }

    fun estimatedPositionMs(nowElapsedMs: Long): Long {
        val sample = progress ?: return clock.rawPositionMs(nowElapsedMs)
        return estimateMediaPosition(
            positionMs = sample.positionMs,
            lastUpdateElapsedMs = sample.lastUpdateElapsedMs,
            playbackSpeed = sample.speed,
            playing = sample.playing,
            nowElapsedMs = nowElapsedMs
        )
    }

    fun clearProgress() {
        progress = null
    }

    fun onMediaMissing() {
        clearProgress()
        clock.onMedia(
            positionKnown = false,
            positionMs = 0L,
            playing = false,
            mediaSpeed = 1f,
            now = SystemClock.elapsedRealtime()
        )
    }

    private fun cancelPending() {
        pendingResume?.let(handler::removeCallbacks)
        pendingResume = null
    }

    companion object {
        const val RESUME_DELAY_MS = 800L
        val instance by lazy { MediaBridge() }
    }
}

private data class ProgressSample(
    val positionMs: Long,
    val lastUpdateElapsedMs: Long,
    val speed: Float,
    val playing: Boolean
)
