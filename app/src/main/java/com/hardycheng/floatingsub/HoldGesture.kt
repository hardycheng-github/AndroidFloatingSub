package com.hardycheng.floatingsub

import kotlin.math.hypot

class HoldGesture(
    private val touchSlopPx: Int,
    private val longPressTimeoutMs: Long,
    private val commands: Commands
) {
    interface Commands {
        fun pause()
        fun resume()
        fun toggle()
        fun drag()
    }

    var isDragging: Boolean = false
        private set

    var isLongPressed: Boolean = false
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
        isLongPressed = false
        active = true
    }

    fun onMove(x: Float, y: Float, nowMs: Long) {
        if (!active || isLongPressed) {
            return
        }
        if (distance(x, y) > touchSlopPx) {
            isDragging = true
            commands.drag()
            return
        }
        maybeLongPress(nowMs)
    }

    fun onTick(nowMs: Long) {
        if (!active || isDragging || isLongPressed) {
            return
        }
        maybeLongPress(nowMs)
    }

    fun onUp(x: Float, y: Float, nowMs: Long) {
        if (!active) {
            return
        }
        if (!isLongPressed && distance(x, y) > touchSlopPx) {
            isDragging = true
        }
        if (!isDragging && !isLongPressed) {
            maybeLongPress(nowMs)
        }
        when {
            isLongPressed -> commands.resume()
            isDragging -> Unit
            else -> commands.toggle()
        }
        active = false
    }

    fun cancel() {
        if (!active) {
            return
        }
        if (isLongPressed) {
            commands.resume()
        }
        active = false
    }

    private fun maybeLongPress(nowMs: Long) {
        if (!active || isDragging || isLongPressed) {
            return
        }
        if (nowMs - downTime >= longPressTimeoutMs) {
            isLongPressed = true
            commands.pause()
        }
    }

    private fun distance(x: Float, y: Float): Float {
        return hypot((x - downX).toDouble(), (y - downY).toDouble()).toFloat()
    }
}
