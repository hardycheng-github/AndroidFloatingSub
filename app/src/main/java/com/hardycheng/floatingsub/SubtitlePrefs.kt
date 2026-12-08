package com.hardycheng.floatingsub

import android.content.Context

class SubtitlePrefs(context: Context) {
    private val prefs = context.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    var uri: String?
        get() = prefs.getString(KEY_URI, null)
        set(value) {
            prefs.edit().putString(KEY_URI, value).apply()
        }

    var offsetMs: Long
        get() = prefs.getLong(KEY_OFFSET, 0L)
        set(value) {
            prefs.edit().putLong(KEY_OFFSET, value).apply()
        }

    var clickThrough: Boolean
        get() = prefs.getBoolean(KEY_CLICK, false)
        set(value) {
            prefs.edit().putBoolean(KEY_CLICK, value).apply()
        }

    var englishOnly: Boolean
        get() = prefs.getBoolean(KEY_ENGLISH, false)
        set(value) {
            prefs.edit().putBoolean(KEY_ENGLISH, value).apply()
        }

    fun verticalPx(density: Float): Int {
        val fallback = (180f * density).toInt()
        if (!prefs.contains(KEY_Y)) {
            return fallback
        }
        return prefs.getInt(KEY_Y, fallback)
    }

    fun setVerticalPx(value: Int) {
        prefs.edit().putInt(KEY_Y, value).apply()
    }

    companion object {
        private const val NAME = "floatingsub"
        private const val KEY_URI = "subtitle_uri"
        private const val KEY_OFFSET = "offset_ms"
        private const val KEY_CLICK = "click_through"
        private const val KEY_ENGLISH = "english_only"
        private const val KEY_Y = "vertical_px"
    }
}
