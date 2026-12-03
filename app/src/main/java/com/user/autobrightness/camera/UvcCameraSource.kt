package com.user.autobrightness.camera

import android.content.Context
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import com.jiangdg.usb.USBMonitor
import com.jiangdg.uvc.IFrameCallback
import com.jiangdg.uvc.UVCCamera
import com.user.autobrightness.UsbPermissionState
import com.user.autobrightness.settings.SettingsRepository
import java.nio.ByteBuffer

/**
 * Камера напрямую через USB (UVC), минуя системную службу камер.
 * Не зависит от политики телевизора и переживает сон: USB-устройство
 * остаётся на месте, когда HAL камеры теряет его.
 */
class UvcCameraSource(
    private val context: Context,
    private val onLuma: (Float) -> Unit,
    private val onPermissionNeeded: () -> Unit = {}
) {
    private val settings = SettingsRepository(context)
    private val thread = HandlerThread("uvc").apply { start() }
    private val handler = Handler(thread.looper)

    private var monitor: USBMonitor? = null
    private var camera: UVCCamera? = null
    private var previewTexture: android.graphics.SurfaceTexture? = null
    private var previewSurface: android.view.Surface? = null
    private var opened = false

    @Volatile private var stopped = false
    private var lastFrameAt = 0L
    private var lastProcessedAt = 0L
    private var frames = 0L
    private var lastPermissionRequestAt = 0L

    private val watchdog = object : Runnable {
        override fun run() {
            if (stopped) return
            val now = System.currentTimeMillis()
            if (opened && lastFrameAt > 0 && now - lastFrameAt > STALL_TIMEOUT_MS) {
                Log.w(TAG, "no frames for ${now - lastFrameAt} ms - reopening uvc camera")
                closeCamera()
                openFirstDevice()
            }
            handler.postDelayed(this, WATCHDOG_INTERVAL_MS)
        }
    }

    fun start() {
        stopped = false
        handler.post {
            val m = USBMonitor.getInstance(context)
            m.setOnDeviceConnectListener(listener)
            runCatching { m.register() }
                .onFailure { Log.w(TAG, "register: ${it.message}") }
            monitor = m
            openFirstDevice()
            handler.removeCallbacks(watchdog)
            handler.postDelayed(watchdog, WATCHDOG_INTERVAL_MS)
        }
    }

    private fun openFirstDevice() {
        if (stopped || opened) return
        val m = monitor ?: return
        val devices = runCatching { m.deviceList }.getOrNull().orEmpty()
        val video = devices.firstOrNull { isVideoDevice(it) }
        if (video == null) {
            Log.w(TAG, "no video device among ${devices.size} usb devices")
            handler.postDelayed({ openFirstDevice() }, RETRY_DELAY_MS)
            return
        }
        Log.i(TAG, "usb device: ${video.deviceName} class=${video.deviceClass}")

        val hasPermission = runCatching { m.hasPermission(video) }.getOrDefault(false)
        if (!hasPermission) {
            val now = System.currentTimeMillis()
            // После отказа не спрашиваем до следующего подключения (или паузы).
            if (UsbPermissionState.isBackingOff(now, PERMISSION_BACKOFF_MS)) {
                handler.postDelayed({ openFirstDevice() }, PERMISSION_BACKOFF_MS)
                return
            }
            // Запрос уже висит на экране — второй не отправляем.
            if (UsbPermissionState.inFlight) {
                handler.postDelayed({ openFirstDevice() }, PERMISSION_RETRY_DELAY_MS)
                return
            }
            // Единственный путь запроса: прозрачное окно, оно и вызывает requestPermission.
            UsbPermissionState.onRequestSent()
            lastPermissionRequestAt = now
            Log.i(TAG, "requesting usb permission (single request)")
            onPermissionNeeded()
            handler.postDelayed({ openFirstDevice() }, PERMISSION_RETRY_DELAY_MS)
            return
        }
        val ctrl = runCatching { m.openDevice(video) }
            .onFailure { Log.w(TAG, "openDevice error: ${it.message}") }
            .getOrNull()
        if (ctrl != null) {
            openCamera(ctrl)
        } else {
            Log.w(TAG, "openDevice returned null, waiting for onConnect")
            handler.postDelayed({ openFirstDevice() }, RETRY_DELAY_MS)
        }
    }

    private val listener = object : USBMonitor.OnDeviceConnectListener {
        override fun onAttach(device: UsbDevice?) {
            Log.i(TAG, "usb attach: ${device?.deviceName}")
            UsbPermissionState.onAttached()
            handler.post { openFirstDevice() }
        }

        override fun onDetach(device: UsbDevice?) {
            Log.i(TAG, "usb detach: ${device?.deviceName}")
            handler.post { closeCamera() }
        }

        override fun onConnect(device: UsbDevice?, ctrlBlock: USBMonitor.UsbControlBlock?, createNew: Boolean) {
            if (device == null || ctrlBlock == null) return
            UsbPermissionState.onResult(true)
            Log.i(TAG, "usb connect: ${device.deviceName}")
            handler.post { openCamera(ctrlBlock) }
        }

        override fun onDisconnect(device: UsbDevice?, ctrlBlock: USBMonitor.UsbControlBlock?) {
            Log.i(TAG, "usb disconnect: ${device?.deviceName}")
            handler.post { closeCamera() }
        }

        override fun onCancel(device: UsbDevice?) {
            Log.w(TAG, "usb permission cancelled")
            UsbPermissionState.onResult(false)
        }
    }

    private fun openCamera(ctrlBlock: USBMonitor.UsbControlBlock) {
        if (stopped || opened) return
        try {
            val cam = UVCCamera()
            cam.open(ctrlBlock)
            val mode = loadMode()
            Log.i(TAG, "supported sizes: ${runCatching { cam.supportedSize }.getOrNull()}")
            Log.i(TAG, "mode: ${mode.w}x${mode.h} fmt=${if (mode.format == UVCCamera.FRAME_FORMAT_MJPEG) "MJPEG" else "YUYV"} fps=${mode.fps}")
            runCatching { cam.setPreviewSize(mode.w, mode.h, mode.format, mode.fps) }
                .onFailure {
                    Log.w(TAG, "setPreviewSize ${mode.w}x${mode.h} failed: ${it.message}, fallback")
                    runCatching { cam.setPreviewSize(PREVIEW_WIDTH, PREVIEW_HEIGHT) }
                }
            applyManualExposure(ctrlBlock)


            if (ENABLE_PREVIEW) runCatching {
                val st = android.graphics.SurfaceTexture(0)
                st.setDefaultBufferSize(mode.w, mode.h)
                val surface = android.view.Surface(st)
                previewTexture = st
                previewSurface = surface
                cam.setPreviewDisplay(surface)
                Log.i(TAG, "preview display set")
            }.onFailure { Log.w(TAG, "setPreviewDisplay failed: ${it.message}") }

            cam.startPreview()
                        cam.setFrameCallback(object : IFrameCallback {
                override fun onFrame(frame: ByteBuffer?) {
                    if (frame == null) return
                    frames++
                    if (frames == 1L || frames % 100L == 0L) {
                        Log.i(TAG, "frame #$frames size=${frame.remaining()}")
                    }
                    val now = System.currentTimeMillis()
                    lastFrameAt = now
                    // Период берём из настроек: 0 — непрерывный поток.
                    val period = settings.sampleIntervalMs
                    val gateMs = if (period > 0) 0L else CONTINUOUS_GATE_MS
                    if (now - lastProcessedAt < gateMs) return
                    lastProcessedAt = now
                    try {
                        val data = ByteArray(frame.remaining())
                        frame.get(data)
                        // Сырой кадр (MJPEG): разжимаем только те, что реально анализируем,
                        // а не все 20 в секунду, как было при PIXEL_FORMAT_NV21.
                        val luma = yuyvMedianY(data, mode.w, mode.h)
                        onLuma(luma)
                        // Режим опроса: между замерами камеру закрываем, иначе поток
                        // 20 кадров/сек жжёт CPU впустую.
                        if (period > 0) {
                            handler.post {
                                closeCamera()
                                if (!stopped) {
                                    handler.postDelayed({ openFirstDevice() }, period.toLong())
                                }
                            }
                        }
                    } catch (t: Throwable) {
                        Log.w(TAG, "frame failed: ${t.message}")
                    }
                }
            }, UVCCamera.PIXEL_FORMAT_RAW)
            camera = cam
            opened = true
            Log.i(TAG, "uvc preview started ${mode.w}x${mode.h}")
        } catch (t: Throwable) {
            Log.e(TAG, "open uvc failed: ${t.message}", t)
            runCatching { camera?.close() }
            camera = null
            opened = false
            handler.postDelayed({ openFirstDevice() }, RETRY_DELAY_MS)
        }
    }

    private fun closeCamera() {
        opened = false
        runCatching { previewSurface?.release() }
        runCatching { previewTexture?.release() }
        previewSurface = null
        previewTexture = null
        runCatching { camera?.stopPreview() }
        runCatching { camera?.close() }
        camera = null
    }

    /** Пытаемся выключить автоэкспозицию через UVC-контролы (если камера поддерживает). */
    private fun applyManualExposure(ctrlBlock: USBMonitor.UsbControlBlock) {
        try {
            val conn = ctrlBlock.connection ?: return
            val descriptors = ctrlBlock.rawDescriptors ?: return
            val uvc = parseUvcControl(descriptors) ?: run {
                Log.w(TAG, "uvc control interface not found")
                return
            }
            Log.i(TAG, "uvc control: iface=${uvc.interfaceId} cameraTerminal=${uvc.cameraTerminalId}")
            Log.i(TAG, "descriptors: " + descriptors.joinToString("") { "%02x".format(it) })

            // AE mode: 1 = manual
            val aeOk = setCur(conn, uvc.interfaceId, uvc.cameraTerminalId, CS_AE_MODE, byteArrayOf(1))
            Log.i(TAG, "set AE manual -> $aeOk")

            // Exposure time absolute, единица 100 нс
            val exposure = EXPOSURE_100NS
            val data = byteArrayOf(
                (exposure and 0xFF).toByte(),
                ((exposure shr 8) and 0xFF).toByte(),
                ((exposure shr 16) and 0xFF).toByte(),
                ((exposure shr 24) and 0xFF).toByte()
            )
            val expOk = setCur(conn, uvc.interfaceId, uvc.cameraTerminalId, CS_EXPOSURE_TIME_ABSOLUTE, data)
            Log.i(TAG, "set exposure=$exposure (100ns) -> $expOk")
        } catch (t: Throwable) {
            Log.w(TAG, "applyManualExposure failed: ${t.message}")
        }
    }

    private fun setCur(
        conn: UsbDeviceConnection,
        interfaceId: Int,
        unitId: Int,
        selector: Int,
        data: ByteArray
    ): Boolean {
        val requestType = 0x21 // class, interface, host to device
        val request = 0x01 // SET_CUR
        val value = selector shl 8
        val index = (unitId shl 8) or interfaceId
        val sent = conn.controlTransfer(requestType, request, value, index, data, data.size, 1000)
        return sent == data.size
    }

    private data class UvcControl(val interfaceId: Int, val cameraTerminalId: Int)

    /** Минимальный разбор дескрипторов: ищем VideoControl интерфейс и Camera Terminal. */
    private fun parseUvcControl(desc: ByteArray): UvcControl? {
        var i = 0
        var currentInterface = -1
        while (i + 2 < desc.size) {
            val len = desc[i].toInt() and 0xFF
            val type = desc[i + 1].toInt() and 0xFF
            if (len < 2 || i + len > desc.size) break

            if (type == 0x04 && len >= 9) { // INTERFACE
                val number = desc[i + 2].toInt() and 0xFF
                val alt = desc[i + 3].toInt() and 0xFF
                val ifClass = desc[i + 5].toInt() and 0xFF
                val ifSub = desc[i + 6].toInt() and 0xFF
                currentInterface = if (alt == 0 && ifClass == 0x0E && ifSub == 0x01) number else -1
            } else if (type == 0x24 && len >= 3 && currentInterface >= 0) { // class-specific VC
                val subtype = desc[i + 2].toInt() and 0xFF
                if (subtype == 0x02 && len >= 4) { // CAMERA TERMINAL
                    val terminalId = desc[i + 3].toInt() and 0xFF
                    return UvcControl(currentInterface, terminalId)
                }
            }
            i += len
        }
        return null
    }

    /**
     * Медиана яркости из сырого YUYV-кадра (Y0 U Y1 V: яркость на чётных байтах).
     * Картинка при этом не декодируется и не собирается — читаем только Y-байты.
     */
    private fun yuyvMedianY(data: ByteArray, width: Int, height: Int): Float {
        val cx = width / 2
        val cy = height / 2
        val rw = (width / 4).coerceAtLeast(1)
        val rh = (height / 4).coerceAtLeast(1)
        val x0 = (cx - rw).coerceAtLeast(0)
        val x1 = (cx + rw).coerceAtMost(width)
        val y0 = (cy - rh).coerceAtLeast(0)
        val y1 = (cy + rh).coerceAtMost(height)

        val samples = ArrayList<Int>(256)
        var y = y0
        while (y < y1) {
            var x = x0
            while (x < x1) {
                val idx = (y * width + x) * 2
                if (idx < data.size) samples.add(data[idx].toInt() and 0xFF)
                x += 4
            }
            y += 4
        }
        if (samples.isEmpty()) return 0f
        samples.sort()
        val idx = ((samples.size - 1) * 0.75f).toInt()
        return samples[idx] / 255f
    }

    private data class Mode(val w: Int, val h: Int, val format: Int, val fps: Float)

    /**
     * Режим камеры можно задать файлом files/uvc_mode.txt, например "320x240 MJPEG 20".
     * Записывается через `adb shell run-as com.user.autobrightness` — чтобы гонять замеры
     * режимов без пересборки.
     */
    private fun loadMode(): Mode {
        val def = Mode(PREVIEW_WIDTH, PREVIEW_HEIGHT, UVCCamera.FRAME_FORMAT_YUYV, FRAME_RATE)
        return runCatching {
            val f = java.io.File(context.filesDir, "uvc_mode.txt")
            if (!f.exists()) return def
            val parts = f.readText().trim().split(Regex("\\s+"))
            if (parts.isEmpty() || parts[0].isEmpty()) return def
            val wh = parts[0].lowercase().split("x")
            if (wh.size != 2) return def
            val fmt = if (parts.size > 1 && parts[1].equals("YUYV", true)) {
                UVCCamera.FRAME_FORMAT_YUYV
            } else {
                UVCCamera.FRAME_FORMAT_MJPEG
            }
            val fps = if (parts.size > 2) parts[2].toFloatOrNull() ?: FRAME_RATE else FRAME_RATE
            Mode(wh[0].toInt(), wh[1].toInt(), fmt, fps)
        }.getOrDefault(def)
    }

    fun stop() {
        stopped = true
        handler.removeCallbacksAndMessages(null)
        closeCamera()
        runCatching { monitor?.unregister() }
        monitor = null
        thread.quitSafely()
    }

    private fun isVideoDevice(device: UsbDevice): Boolean {
        if (device.deviceClass == 0x0E) return true
        for (i in 0 until device.interfaceCount) {
            if (device.getInterface(i).interfaceClass == 0x0E) return true
        }
        return false
    }

    companion object {
        private const val TAG = "UvcCameraSource"
        private const val PREVIEW_WIDTH = 320
        private const val PREVIEW_HEIGHT = 240
        /**
         * Частота кадров, запрашиваемая у камеры. У DEXP M100 R1 при 320×240 доступны
         * только 30/25/20 fps (см. дескрипторы), меньшие значения сводятся к 20.
         * Реальная частота расчёта яркости задаётся ANALYSIS_INTERVAL_MS.
         */
        private const val FRAME_RATE = 20f
        /** Вывод картинки на SurfaceTexture. Не нужен: экран занят интерфейсом ТВ. */
        private const val ENABLE_PREVIEW = true
        /** В непрерывном режиме яркость считаем не чаще раза в секунду. */
        private const val CONTINUOUS_GATE_MS = 1000L
        private const val RETRY_DELAY_MS = 3000L
        /** Пауза после отказа: не спрашиваем снова 60 секунд. */
        private const val PERMISSION_BACKOFF_MS = 60_000L
        private const val PERMISSION_RETRY_DELAY_MS = 5_000L
        private const val WATCHDOG_INTERVAL_MS = 5000L
        private const val STALL_TIMEOUT_MS = 15000L

        private const val CS_AE_MODE = 0x01
        private const val CS_EXPOSURE_TIME_ABSOLUTE = 0x04
        private const val EXPOSURE_100NS = 100_000 // 10 ms
    }
}
