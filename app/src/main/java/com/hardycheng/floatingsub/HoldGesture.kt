package com.hardycheng.floatingsub

import kotlin.math.hypot

class HoldGesture(
    private val touchSlopPx: Int,
    private val tapTimeoutMs: Long,
    private val commands: Commands
) {
    interface Commands {
        fun press()
        fun tap()
        fun holdRelease()
        fun cancel()
    }

    var isDragging: Boolean = false
        private set

    private var active = false
    private var downX = 0f
    private var downY = 0f
    private var downTime = 0L

    fun onDown(x: Float, y: Float, nowMs: Long) {
        downX = x
        downY = y
        downTime = nowMs
        isDragging = false
        active = true
        commands.press()
    }

    fun onMove(x: Float, y: Float) {
        if (!active || isDragging) {
            return
        }
        if (distance(x, y) > touchSlopPx) {
            isDragging = true
            commands.cancel()
        }
    }

    fun onUp(x: Float, y: Float, nowMs: Long) {
        if (!active) {
            return
        }
        active = false
        if (isDragging) {
            return
        }
        if (nowMs - downTime < tapTimeoutMs) {
            commands.tap()
        } else {
            commands.holdRelease()
        }
    }

    fun cancel() {
        if (!active) {
            return
        }
        active = false
        if (!isDragging) {
            commands.cancel()
        }
    }

    private fun distance(x: Float, y: Float): Float {
        return hypot((x - downX).toDouble(), (y - downY).toDouble()).toFloat()
    }
}
