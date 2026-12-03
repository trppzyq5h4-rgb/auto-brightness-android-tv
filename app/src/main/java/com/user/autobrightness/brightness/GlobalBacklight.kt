package com.user.autobrightness.brightness

import android.content.Context
import android.provider.Settings

class GlobalBacklight(private val context: Context) {
    fun set(level: Int) {
        val v = level.coerceIn(0, 100)
        Settings.Global.putInt(context.contentResolver, KEY, v)
    }
    fun get(): Int = Settings.Global.getInt(context.contentResolver, KEY, 50)

    companion object { const val KEY = "picture_backlight" }
}
