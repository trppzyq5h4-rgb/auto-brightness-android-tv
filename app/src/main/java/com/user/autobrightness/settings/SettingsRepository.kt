package com.user.autobrightness.settings

import android.content.Context
import android.content.SharedPreferences

class SettingsRepository(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    var minBrightness: Int
        get() = prefs.getInt(KEY_MIN, 5)
        set(value) = prefs.edit().putInt(KEY_MIN, value).apply()

    var maxBrightness: Int
        get() = prefs.getInt(KEY_MAX, 100)
        set(value) = prefs.edit().putInt(KEY_MAX, value).apply()

    var darkAtPercent: Int
        get() = prefs.getInt(KEY_DARK, 8)
        set(value) = prefs.edit().putInt(KEY_DARK, value).apply()

    var brightAtPercent: Int
        get() = prefs.getInt(KEY_BRIGHT, 45)
        set(value) = prefs.edit().putInt(KEY_BRIGHT, value).apply()

    var speedPercent: Int
        get() = prefs.getInt(KEY_SPEED, 35)
        set(value) = prefs.edit().putInt(KEY_SPEED, value).apply()

    var hysteresisPercent: Int
        get() = prefs.getInt(KEY_HYST, 2)
        set(value) = prefs.edit().putInt(KEY_HYST, value).apply()

    var autostartEnabled: Boolean
        get() = prefs.getBoolean(KEY_AUTOSTART, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTOSTART, value).apply()

    /** Период опроса камеры в мс. 0 — непрерывный поток. */
    var sampleIntervalMs: Int
        get() = prefs.getInt(KEY_INTERVAL, DEFAULT_INTERVAL_MS)
        set(value) = prefs.edit().putInt(KEY_INTERVAL, value).apply()

    fun resetToDefaults() {
        prefs.edit()
            .putInt(KEY_MIN, 10)
            .putInt(KEY_MAX, 80)
            .putInt(KEY_DARK, 8)
            .putInt(KEY_BRIGHT, 60)
            .putInt(KEY_SPEED, 30)
            .putInt(KEY_HYST, 3)
            .putInt(KEY_INTERVAL, DEFAULT_INTERVAL_MS)
            .apply()
    }

    fun registerChangeListener(listener: () -> Unit) {
        prefs.registerOnSharedPreferenceChangeListener { _, _ -> listener() }
    }

    companion object {
        private const val PREFS = "autobrightness"
        private const val KEY_MIN = "min"
        private const val KEY_MAX = "max"
        private const val KEY_DARK = "dark_at"
        private const val KEY_BRIGHT = "bright_at"
        private const val KEY_SPEED = "speed"
        private const val KEY_HYST = "hysteresis"
        private const val KEY_AUTOSTART = "autostart"
        private const val KEY_INTERVAL = "sample_interval_ms"
        const val DEFAULT_INTERVAL_MS = 10_000
    }
}
