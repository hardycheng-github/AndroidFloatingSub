package com.hardycheng.floatingsub

internal fun barWidthPx(screenW: Int, density: Float): Int {
    val inset = (24f * density).toInt()
    val cap = (560f * density).toInt()
    return (screenW - inset * 2).coerceAtMost(cap).coerceAtLeast(1)
}

internal fun panelWidthPx(screenW: Int, density: Float): Int {
    val inset = (24f * density).toInt()
    val cap = (360f * density).toInt()
    return cap.coerceAtMost(screenW - inset * 2).coerceAtLeast(1)
}

internal fun clampedOffsetFromBottom(
    preferredY: Int,
    screenH: Int,
    chromeH: Int,
    marginPx: Int
): Int {
    val maxY = (screenH - chromeH - marginPx).coerceAtLeast(0)
    return preferredY.coerceIn(0, maxY)
}
