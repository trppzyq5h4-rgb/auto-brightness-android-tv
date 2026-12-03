package com.user.autobrightness

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbManager
import android.os.Bundle
import android.util.Log

/**
 * Крошечное прозрачное окно: показывает системный запрос доступа к USB-камере.
 * Нужно, потому что после переподключения (сон, переподключение кабеля)
 * разрешение приходится выдавать заново.
 */
class UsbPermissionActivity : Activity() {

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == ACTION_USB_PERMISSION) {
                val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                Log.i(TAG, "permission result: granted=$granted")
                UsbPermissionState.onResult(granted)
                finish()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        registerReceiver(receiver, IntentFilter(ACTION_USB_PERMISSION), Context.RECEIVER_NOT_EXPORTED)

        val manager = getSystemService(Context.USB_SERVICE) as UsbManager
        val device = manager.deviceList.values.firstOrNull { d ->
            d.deviceClass == 0x0E || (0 until d.interfaceCount).any {
                d.getInterface(it).interfaceClass == 0x0E
            }
        }
        if (device == null) {
            Log.w(TAG, "no uvc device to request permission for")
            UsbPermissionState.onResult(false)
            finish()
            return
        }
        if (manager.hasPermission(device)) {
            Log.i(TAG, "permission already granted")
            UsbPermissionState.onResult(true)
            finish()
            return
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            (if (android.os.Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
        val pi = PendingIntent.getBroadcast(
            this, 0, Intent(ACTION_USB_PERMISSION).setPackage(packageName), flags
        )
        manager.requestPermission(device, pi)
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(receiver) }
        super.onDestroy()
    }

    companion object {
        private const val TAG = "UsbPermission"
        private const val ACTION_USB_PERMISSION = "com.user.autobrightness.USB_PERMISSION"
    }
}
