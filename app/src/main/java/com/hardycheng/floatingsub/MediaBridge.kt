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

    fun toggle() {
        if (clock.isPaused()) {
            requestPlay(fromLongPress = false)
        } else {
            requestPause()
        }
    }

    fun requestPause() {
        val now = SystemClock.elapsedRealtime()
        cancelPending()
        clock.userPause(now)
        val state = controller?.playbackState
        val canPause = state != null && state.actions and PlaybackState.ACTION_PAUSE != 0L
        if (!canPause) {
            onUncontrollable?.invoke()
            if (clock.mode == PlaybackClock.Mode.AUTO) {
                clock.abandonCommandAndFollow(now)
            }
            return
        }
        controller?.transportControls?.pause()
    }

    fun requestPlay(fromLongPress: Boolean) {
        val now = SystemClock.elapsedRealtime()
        cancelPending()
        clock.userPlay(now)
        val state = controller?.playbackState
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
                controller?.transportControls?.play()
            }
            pendingResume = task
            handler.postDelayed(task, RESUME_DELAY_MS)
        } else {
            controller?.transportControls?.play()
        }
    }

    fun onPlaybackState(state: PlaybackState) {
        if (pendingResume != null && state.state == PlaybackState.STATE_PAUSED) {
            cancelPending()
            controller?.transportControls?.play()
        }
        val known = state.position != PlaybackState.PLAYBACK_POSITION_UNKNOWN
        clock.onMedia(
            positionKnown = known,
            positionMs = state.position,
            playing = state.state == PlaybackState.STATE_PLAYING,
            mediaSpeed = state.playbackSpeed,
            now = SystemClock.elapsedRealtime()
        )
    }

    fun onMediaMissing() {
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
