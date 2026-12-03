package com.user.autobrightness

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat
import com.user.autobrightness.service.AmbientService
import com.user.autobrightness.settings.SettingsRepository

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED &&
            intent.action != Intent.ACTION_LOCKED_BOOT_COMPLETED
        ) return

        val settings = SettingsRepository(context)
        if (!settings.autostartEnabled) {
            Log.d(TAG, "boot: autostart disabled")
            return
        }
        Log.d(TAG, "boot: starting AmbientService")
        runCatching {
            ContextCompat.startForegroundService(
                context,
                Intent(context, AmbientService::class.java)
            )
        }.onFailure { Log.e(TAG, "boot start failed", it) }
    }

    companion object {
        private const val TAG = "BootReceiver"
    }
}
