package com.stlyz.jaenal

import android.content.Context
import android.content.SharedPreferences

/** Tiny settings store: no extra dependency, survives process death. */
class Prefs(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    var fontSp: Float
        get() = prefs.getFloat(KEY_FONT_SP, DEFAULT_FONT_SP).coerceIn(MIN_FONT_SP, MAX_FONT_SP)
        set(value) = prefs.edit().putFloat(KEY_FONT_SP, value.coerceIn(MIN_FONT_SP, MAX_FONT_SP)).apply()

    companion object {
        private const val NAME = "jaenal.prefs"
        private const val KEY_FONT_SP = "font_sp"

        const val DEFAULT_FONT_SP = 13f
        const val MIN_FONT_SP = 8f
        const val MAX_FONT_SP = 22f
    }
}
