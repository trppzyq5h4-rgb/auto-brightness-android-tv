package com.user.autobrightness.camera

import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.util.Range

/**
 * Источник кадров через Camera2 для внешней (USB) камеры.
 *
 * Умеет:
 *  - фиксировать экспозицию, чтобы яркость кадра честно отражала освещённость;
 *  - повторять попытки открытия, если камера не готова (после сна, переподключения,
 *    блокировки политикой телевизора);
 *  - перезапускаться, если поток кадров «залип».
 */
class CameraSource(
    private val context: Context,
    private val onLuma: (Float) -> Unit
) {
    private val thread = HandlerThread("camera2").apply { start() }
    private val handler = Handler(thread.looper)

    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var reader: ImageReader? = null

    private var fixedExposureNs: Long = DEFAULT_EXPOSURE_NS
    private var fixedIso: Int = DEFAULT_ISO
    @Volatile private var lastExposureNs: Long = 0
    @Volatile private var lastIso: Int = 0
    private var lastMetaLogAt: Long = 0
    private var lastFrameAt: Long = 0
    private var lastProcessedAt: Long = 0

    @Volatile private var stopped = false
    @Volatile private var opened = false
    private var attempts = 0

    private val retryRunnable = Runnable {
        if (!stopped) openCamera()
    }

    private val watchdog = object : Runnable {
        override fun run() {
            if (stopped) return
            val now = System.currentTimeMillis()
            if (opened && lastFrameAt > 0 && now - lastFrameAt > STALL_TIMEOUT_MS) {
                Log.w(TAG, "no frames for ${now - lastFrameAt} ms - reopening camera")
                openCamera()
            }
            handler.postDelayed(this, WATCHDOG_INTERVAL_MS)
        }
    }

    fun start() {
        stopped = false
        attempts = 0
        handler.post {
            openCamera()
            handler.postDelayed(watchdog, WATCHDOG_INTERVAL_MS)
        }
    }

    private fun openCamera() {
        if (stopped) return
        attempts++

        releaseAll()

        val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val ids = try {
            manager.cameraIdList
        } catch (t: Throwable) {
            scheduleRetry("camera list failed: ${t.message}")
            return
        }

        if (ids.isEmpty()) {
            scheduleRetry("no cameras reported")
            return
        }

        val external = ids.firstOrNull { id ->
            runCatching {
                manager.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_EXTERNAL
            }.getOrDefault(false)
        }
        val id = external ?: ids.last()

        val ch = runCatching { manager.getCameraCharacteristics(id) }.getOrNull()
        val expRange = ch?.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
        val isoRange = ch?.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
        expRange?.let { fixedExposureNs = it.lower.coerceAtLeast(1_000_000L) }
        isoRange?.let { fixedIso = it.lower.coerceAtLeast(50) }

        Log.i(TAG, "attempt #$attempts id=$id external=${external != null} ids=${ids.joinToString()} exposure=${fixedExposureNs}ns iso=$fixedIso")

        reader = ImageReader.newInstance(WIDTH, HEIGHT, ImageFormat.YUV_420_888, 2).apply {
            setOnImageAvailableListener({ r ->
                val image = r.acquireLatestImage() ?: return@setOnImageAvailableListener
                try {
                    val now = System.currentTimeMillis()
                    lastFrameAt = now
                    if (now - lastProcessedAt >= ANALYSIS_INTERVAL_MS) {
                        lastProcessedAt = now
                        onLuma(YPlaneReader.medianY(image, percentile = 0.75f))
                    }
                } catch (t: Throwable) {
                    Log.w(TAG, "frame processing failed", t)
                } finally {
                    image.close()
                }
            }, handler)
        }

        try {
            manager.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    Log.d(TAG, "camera opened (attempt #$attempts)")
                    opened = true
                    device = camera
                    createSession(camera)
                }

                override fun onDisconnected(camera: CameraDevice) {
                    Log.w(TAG, "camera disconnected")
                    opened = false
                    runCatching { camera.close() }
                    device = null
                    scheduleRetry("disconnected")
                }

                override fun onError(camera: CameraDevice, error: Int) {
                    Log.e(TAG, "camera error $error")
                    opened = false
                    runCatching { camera.close() }
                    device = null
                    scheduleRetry("onError $error")
                }
            }, handler)
        } catch (e: CameraAccessException) {
            scheduleRetry("access: ${e.reason} ${e.message}")
        } catch (t: Throwable) {
            scheduleRetry("open failed: ${t.message}")
        }
    }

    private fun scheduleRetry(reason: String) {
        if (stopped) return
        Log.w(TAG, "will retry in ${RETRY_DELAY_MS} ms: $reason")
        handler.removeCallbacks(retryRunnable)
        handler.postDelayed(retryRunnable, RETRY_DELAY_MS)
    }

    private fun createSession(camera: CameraDevice) {
        val surface = reader?.surface ?: run {
            scheduleRetry("no reader surface")
            return
        }
        try {
            @Suppress("DEPRECATION")
            camera.createCaptureSession(listOf(surface), object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(s: CameraCaptureSession) {
                    session = s
                    val request = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                        addTarget(surface)
                        set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
                        set(CaptureRequest.SENSOR_EXPOSURE_TIME, fixedExposureNs)
                        set(CaptureRequest.SENSOR_SENSITIVITY, fixedIso)
                        set(CaptureRequest.CONTROL_AWB_MODE, CaptureRequest.CONTROL_AWB_MODE_AUTO)
                        runCatching { set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, Range(5, 10)) }
                    }
                    try {
                        s.setRepeatingRequest(request.build(), object : CameraCaptureSession.CaptureCallback() {
                            override fun onCaptureCompleted(
                                session: CameraCaptureSession,
                                request: CaptureRequest,
                                result: TotalCaptureResult
                            ) {
                                val exp = result.get(CaptureResult.SENSOR_EXPOSURE_TIME)
                                val iso = result.get(CaptureResult.SENSOR_SENSITIVITY)
                                if (exp != null) lastExposureNs = exp
                                if (iso != null) lastIso = iso
                                val now = System.currentTimeMillis()
                                if (now - lastMetaLogAt > 5000) {
                                    lastMetaLogAt = now
                                    Log.i(TAG, "meta exposure=${lastExposureNs}ns iso=$lastIso")
                                }
                            }
                        }, handler)
                        Log.i(TAG, "repeating request started")
                    } catch (t: Throwable) {
                        Log.e(TAG, "setRepeatingRequest failed", t)
                        scheduleRetry("repeating request failed")
                    }
                }

                override fun onConfigureFailed(s: CameraCaptureSession) {
                    Log.e(TAG, "session configure failed")
                    scheduleRetry("session configure failed")
                }
            }, handler)
        } catch (t: Throwable) {
            Log.e(TAG, "createCaptureSession failed", t)
            scheduleRetry("createCaptureSession failed")
        }
    }

    private fun releaseAll() {
        opened = false
        runCatching { session?.close() }
        runCatching { device?.close() }
        runCatching { reader?.close() }
        session = null
        device = null
        reader = null
    }

    fun stop() {
        stopped = true
        handler.removeCallbacksAndMessages(null)
        releaseAll()
        thread.quitSafely()
    }

    companion object {
        private const val TAG = "CameraSource"
        private const val WIDTH = 320
        private const val HEIGHT = 240
        private const val ANALYSIS_INTERVAL_MS = 500L
        private const val RETRY_DELAY_MS = 3000L
        private const val WATCHDOG_INTERVAL_MS = 5000L
        private const val STALL_TIMEOUT_MS = 15000L
        private const val DEFAULT_EXPOSURE_NS = 10_000_000L
        private const val DEFAULT_ISO = 100
    }
}
