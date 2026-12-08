package com.hardycheng.floatingsub

import android.content.ComponentName
import android.content.Intent
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.util.Log

class MediaSyncService : NotificationListenerService() {
    private val handler = Handler(Looper.getMainLooper())
    private var polling = false

    private val poll = object : Runnable {
        override fun run() {
            if (!polling) {
                return
            }
            val playing = readSessions()
            handler.postDelayed(this, if (playing) PLAYING_MS else IDLE_MS)
        }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        Log.i(TAG, "listener connected")
        startPolling()
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        Log.i(TAG, "listener disconnected")
        stopPolling()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        stopPolling()
        return super.onUnbind(intent)
    }

    private fun startPolling() {
        if (polling) {
            return
        }
        polling = true
        handler.post(poll)
    }

    private fun stopPolling() {
        polling = false
        handler.removeCallbacks(poll)
        val bridge = MediaBridge.instance
        bridge.controller = null
        bridge.clearProgress()
    }

    private fun readSessions(): Boolean {
        try {
            val manager = getSystemService(MediaSessionManager::class.java) ?: return false
            val component = ComponentName(this, MediaSyncService::class.java)
            val sessions = manager.getActiveSessions(component)
            val index = chooseSessionIndex(sessions.map { controller ->
                val state = controller.playbackState
                SessionCandidate(
                    packageName = controller.packageName,
                    playing = state?.state == PlaybackState.STATE_PLAYING ||
                        state?.state == PlaybackState.STATE_BUFFERING,
                    positionKnown = state != null &&
                        state.position != PlaybackState.PLAYBACK_POSITION_UNKNOWN
                )
            })
            val chosen = if (index >= 0) sessions[index] else null
            val bridge = MediaBridge.instance
            bridge.controller = chosen
            val state = chosen?.playbackState
            val playing = state?.state == PlaybackState.STATE_PLAYING ||
                state?.state == PlaybackState.STATE_BUFFERING
            if (state != null && state.position != PlaybackState.PLAYBACK_POSITION_UNKNOWN) {
                bridge.onProgress(state)
            } else {
                bridge.onMediaMissing()
            }
            return playing
        } catch (_: SecurityException) {
            return false
        } catch (_: RuntimeException) {
            return false
        }
    }

    companion object {
        private val TAG = MediaSyncService::class.java.simpleName
        private const val PLAYING_MS = 100L
        private const val IDLE_MS = 500L
    }
}

internal const val YOUTUBE_PACKAGE = "com.google.android.youtube"

internal data class SessionCandidate(
    val packageName: String,
    val playing: Boolean,
    val positionKnown: Boolean
)

internal fun chooseSessionIndex(sessions: List<SessionCandidate>): Int {
    val youtube = sessions.indices.filter { sessions[it].packageName == YOUTUBE_PACKAGE }
    val youtubePick = firstUsable(sessions, youtube)
    if (youtubePick >= 0) {
        return youtubePick
    }
    return firstUsable(sessions, sessions.indices.toList())
}

internal fun alignUpdateElapsed(lastUpdate: Long, nowElapsedMs: Long, nowWallMs: Long): Long {
    if (lastUpdate <= 0L) {
        return 0L
    }
    if (lastUpdate <= nowElapsedMs + ELAPSED_SKEW_MS) {
        return lastUpdate
    }
    val wallAge = nowWallMs - lastUpdate
    if (wallAge in -ELAPSED_SKEW_MS..WALL_CLOCK_MAX_AGE_MS) {
        return nowElapsedMs - wallAge
    }
    return lastUpdate
}

internal fun estimateMediaPosition(
    positionMs: Long,
    lastUpdateElapsedMs: Long,
    playbackSpeed: Float,
    playing: Boolean,
    nowElapsedMs: Long
): Long {
    if (!playing || lastUpdateElapsedMs <= 0L) {
        return positionMs
    }
    val elapsed = nowElapsedMs - lastUpdateElapsedMs
    if (elapsed <= 0L) {
        return positionMs
    }
    val rate = if (playbackSpeed > 0f) playbackSpeed else 1f
    return positionMs + (elapsed * rate).toLong()
}

private const val ELAPSED_SKEW_MS = 5_000L
private const val WALL_CLOCK_MAX_AGE_MS = 60_000L

private fun firstUsable(sessions: List<SessionCandidate>, indexes: List<Int>): Int {
    val playing = indexes.firstOrNull { index ->
        sessions[index].playing && sessions[index].positionKnown
    }
    if (playing != null) {
        return playing
    }
    return indexes.firstOrNull { index -> sessions[index].positionKnown } ?: -1
}
