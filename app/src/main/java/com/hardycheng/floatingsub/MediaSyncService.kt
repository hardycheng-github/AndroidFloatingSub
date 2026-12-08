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
            readSessions()
            handler.postDelayed(this, POLL_MS)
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
        MediaBridge.instance.controller = null
    }

    private fun readSessions() {
        try {
            val manager = getSystemService(MediaSessionManager::class.java) ?: return
            val component = ComponentName(this, MediaSyncService::class.java)
            val sessions = manager.getActiveSessions(component)
            val playing = sessions.firstOrNull { controller ->
                val state = controller.playbackState ?: return@firstOrNull false
                state.state == PlaybackState.STATE_PLAYING &&
                    state.position != PlaybackState.PLAYBACK_POSITION_UNKNOWN
            }
            val chosen = playing ?: sessions.firstOrNull { controller ->
                val state = controller.playbackState ?: return@firstOrNull false
                state.position != PlaybackState.PLAYBACK_POSITION_UNKNOWN
            }
            val bridge = MediaBridge.instance
            bridge.controller = chosen
            val state = chosen?.playbackState
            if (state != null) {
                bridge.onPlaybackState(state)
            } else {
                bridge.onMediaMissing()
            }
        } catch (_: SecurityException) {
            // The 100 ms poll must not write a log.
        } catch (_: RuntimeException) {
            // The 100 ms poll must not write a log.
        }
    }

    companion object {
        private val TAG = MediaSyncService::class.java.simpleName
        private const val POLL_MS = 100L
    }
}
