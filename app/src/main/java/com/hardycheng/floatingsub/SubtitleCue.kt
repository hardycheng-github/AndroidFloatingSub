package com.hardycheng.floatingsub

data class SubtitleCue(
    val startMs: Long,
    val endMs: Long,
    val lines: List<String>
) {
    val english: String
        get() = lines.firstOrNull().orEmpty()

    val chinese: String
        get() = lines.drop(1).joinToString("\n")

    fun hasChinese(): Boolean = lines.drop(1).any { it.isNotBlank() }
}
