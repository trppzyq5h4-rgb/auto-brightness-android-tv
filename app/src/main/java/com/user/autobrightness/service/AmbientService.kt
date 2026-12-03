package com.user.autobrightness.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbManager
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.lifecycle.LifecycleService
import com.user.autobrightness.R
import com.user.autobrightness.analysis.LuxEstimator
import com.user.autobrightness.brightness.GlobalBacklight
import com.user.autobrightness.UsbPermissionActivity
import com.user.autobrightness.camera.UvcCameraSource
import com.user.autobrightness.mapping.BrightnessMapper
import com.user.autobrightness.settings.SettingsRepository

class AmbientService : LifecycleService() {
    private lateinit var backlight: GlobalBacklight
    private lateinit var estimator: LuxEstimator
    private lateinit var mapper: BrightnessMapper
    private lateinit var settings: SettingsRepository
    private var camera: UvcCameraSource? = null
    private var lastUsbPermissionRequest = 0L

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                UsbManager.ACTION_USB_DEVICE_ATTACHED -> {
                    Log.d(TAG, "usb attached - restarting camera")
                    restartCamera()
                }
                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    // Отключение обрабатывает сам UvcCameraSource через USBMonitor;
                    // здесь перезапуск не нужен, иначе плодятся запросы доступа.
                    Log.d(TAG, "usb detached - wait for attach")
                }
            }
        }
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    Log.d(TAG, "screen off - camera stopped")
                    camera?.stop()
                    camera = null
                }
                Intent.ACTION_SCREEN_ON -> {
                    Log.d(TAG, "screen on - restarting camera")
                    restartCamera()
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        backlight = GlobalBacklight(this)
        estimator = LuxEstimator(alpha = 0.35f, hysteresisPct = 1.5f)
        mapper = BrightnessMapper()
        settings = SettingsRepository(this)
        applySettings()
        settings.registerChangeListener { applySettings() }
        registerReceiver(screenReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        })
        registerReceiver(usbReceiver, IntentFilter().apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        })
    }

    private fun applySettings() {
        mapper.min = settings.minBrightness
        mapper.max = settings.maxBrightness.coerceAtLeast(settings.minBrightness + 1)
        mapper.darkAt = settings.darkAtPercent / 100f
        mapper.brightAt = settings.brightAtPercent / 100f
        estimator.alpha = (settings.speedPercent / 100f).coerceIn(0.05f, 0.9f)
        estimator.hysteresisPct = settings.hysteresisPercent.toFloat()
        Log.d(TAG, "settings: min=${mapper.min} max=${mapper.max} dark=${mapper.darkAt} bright=${mapper.brightAt} speed=${estimator.alpha} hyst=${estimator.hysteresisPct}")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        isRunning = true
        startForeground(NOTIF_ID, buildNotification())
        startCameraPipeline()
        return START_STICKY
    }

    private fun requestUsbPermission() {
        val now = System.currentTimeMillis()
        if (now - lastUsbPermissionRequest < 5000) return
        lastUsbPermissionRequest = now
        runCatching {
            startActivity(Intent(this, UsbPermissionActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
            })
        }.onFailure { Log.w(TAG, "usb permission activity failed: ${it.message}") }
    }

    private fun restartCamera() {
        if (!isRunning) return
        camera?.stop()
        camera = null
        startCameraPipeline()
    }

    private fun startCameraPipeline() {
        if (camera != null) return
        camera = UvcCameraSource(this, { luma ->
            try {
                lastLuma = luma
                val newLux = estimator.feed(luma) ?: return@UvcCameraSource
                val target = mapper.map(newLux)
                backlight.set(target)
                Log.d(TAG, "luma=$luma -> smoothed=$newLux -> backlight=$target")
            } catch (t: Throwable) {
                Log.w(TAG, "Frame processing failed", t)
            }
        }, { requestUsbPermission() }).also { it.start() }
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(screenReceiver) }
        runCatching { unregisterReceiver(usbReceiver) }
        isRunning = false
        camera?.stop()
        camera = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent): IBinder? {
        super.onBind(intent)
        return null
    }

    private fun buildNotification(): Notification {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, getString(R.string.notif_channel), NotificationManager.IMPORTANCE_LOW)
            )
        }
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL_ID) else Notification.Builder(this)
        return builder.setContentTitle(getString(R.string.notif_title))
            .setSmallIcon(android.R.drawable.ic_menu_camera).setOngoing(true).build()
    }

    companion object {
        @Volatile
        var lastLuma: Float = 0f
            private set

        @Volatile
        var isRunning: Boolean = false
            private set
        private const val TAG = "AmbientService"
        private const val NOTIF_ID = 1
        private const val CHANNEL_ID = "ambient"
    }
}
