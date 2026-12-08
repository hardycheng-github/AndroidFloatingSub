package com.hardycheng.floatingsub

object CueRemain {
    const val STEPS = 24

    fun fraction(positionMs: Long, startMs: Long, endMs: Long): Float {
        val span = endMs - startMs
        if (span <= 0L) {
            return 0f
        }
        val left = (endMs - positionMs).coerceIn(0L, span)
        return left.toFloat() / span.toFloat()
    }

    fun bucket(fraction: Float): Int {
        return (fraction.coerceIn(0f, 1f) * STEPS).toInt().coerceIn(0, STEPS)
    }
}
