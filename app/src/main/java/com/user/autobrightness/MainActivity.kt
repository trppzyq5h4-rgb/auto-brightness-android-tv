package com.user.autobrightness

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.user.autobrightness.service.AmbientService
import com.user.autobrightness.settings.SettingsRepository

class MainActivity : AppCompatActivity() {

    private lateinit var settings: SettingsRepository
    private val requestCamera = 100
    private val uiHandler = Handler(Looper.getMainLooper())
    private var statusView: TextView? = null
    private var hintDialog: AlertDialog? = null

    /** Через сколько после остановки на настройке показывать подсказку. */
    private val HINT_DELAY_MS = 3_000L

    private val statusTick = object : Runnable {
        override fun run() {
            updateStatus()
            uiHandler.postDelayed(this, 500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = SettingsRepository(this)

        if (!Settings.System.canWrite(this)) {
            runCatching {
                startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS))
            }
        }
        if (Build.VERSION.SDK_INT >= 23 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.CAMERA), requestCamera)
        }

        setContentView(buildUi())
    }

    private fun buildUi(): ScrollView {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF000000.toInt())
            setPadding(48, 32, 48, 32)
        }

        val title = TextView(this).apply {
            text = "Авто-яркость"
            textSize = 26f
            gravity = Gravity.CENTER
        }
        root.addView(title)

        statusView = TextView(this).apply {
            textSize = 20f
            gravity = Gravity.CENTER
            setPadding(0, 8, 0, 16)
        }
        root.addView(statusView)

        // Кнопки — сверху, ползунки ниже.
        val start = Button(this).apply {
            text = "Запустить"
            setOnClickListener {
                ContextCompat.startForegroundService(
                    this@MainActivity,
                    Intent(this@MainActivity, AmbientService::class.java)
                )
            }
        }
        root.addView(start)

        val stop = Button(this).apply {
            text = "Остановить"
            setOnClickListener {
                stopService(Intent(this@MainActivity, AmbientService::class.java))
            }
        }
        root.addView(stop)

        val autostartButton = Button(this).apply {
            text = if (settings.autostartEnabled) "Автозапуск: включён" else "Автозапуск: выключен"
            setOnClickListener {
                settings.autostartEnabled = !settings.autostartEnabled
                text = if (settings.autostartEnabled) "Автозапуск: включён" else "Автозапуск: выключен"
            }
        }
        root.addView(autostartButton)

        val reset = Button(this).apply {
            text = "Сбросить настройки"
            setOnClickListener {
                settings.resetToDefaults()
                recreate()
            }
        }
        root.addView(reset)

        addSlider(
            root, "Минимальная яркость, %", 0, 40, settings.minBrightness,
            "Нижний предел подсветки. Больше — экран не опустится ниже этого уровня даже в полной темноте. " +
                "Меньше — сможет уходить почти в ноль, но ночью может стать слишком тускло."
        ) { settings.minBrightness = it }

        addSlider(
            root, "Максимальная яркость, %", 40, 100, settings.maxBrightness,
            "Верхний предел подсветки. Больше — на ярком свету экран будет ярче. " +
                "Меньше — не будет слепить и меньше греется."
        ) { settings.maxBrightness = it }

        addSlider(
            root, "Тёмный кадр (порог), %", 0, 60, settings.darkAtPercent,
            "Яркость картинки с камеры, при которой подсветка уходит в минимум. " +
                "Больше — раньше считает комнату тёмной. Меньше — дольше держит яркость в полумраке."
        ) { settings.darkAtPercent = it }

        addSlider(
            root, "Светлый кадр (порог), %", 10, 100, settings.brightAtPercent,
            "Яркость картинки, при которой подсветка выходит в максимум. " +
                "Меньше — раньше выкручивает яркость. Больше — нужно больше света, чтобы дойти до предела."
        ) { settings.brightAtPercent = it }

        addSlider(
            root, "Скорость реакции, %", 5, 90, settings.speedPercent,
            "Как быстро подсветка догоняет изменения света. Больше — резко и быстро, может подрагивать. " +
                "Меньше — плавно и спокойно, но с запаздыванием."
        ) { settings.speedPercent = it }

        addSlider(
            root, "Сглаживание (мёртвая зона), %", 1, 10, settings.hysteresisPercent,
            "Насколько сильно должен измениться свет, чтобы подсветка сдвинулась. " +
                "Больше — реже дёргается и меньше пишет в систему. Меньше — точнее, но суетливо."
        ) { settings.hysteresisPercent = it }

        // Включение камеры: 0 — непрерывно, дальше по возрастанию.
        val intervalSeconds = intArrayOf(0, 5, 10, 15, 20, 30, 45, 60, 120, 180, 300, 600, 900, 1800)
        fun fmtInterval(sec: Int): String = when {
            sec == 0 -> "непрерывно"
            sec < 60 -> "$sec с"
            sec % 60 == 0 -> "${sec / 60} мин"
            else -> "${sec / 60} мин ${sec % 60} с"
        }
        val currentIdx = intervalSeconds.indexOfFirst { it * 1000 == settings.sampleIntervalMs }
            .takeIf { it >= 0 } ?: 2
        val intervalCaption = TextView(this).apply {
            text = "Включение камеры: ${fmtInterval(intervalSeconds[currentIdx])}"
            textSize = 18f
            setPadding(0, 16, 0, 4)
        }
        val intervalBar = SeekBar(this).apply {
            max = intervalSeconds.size - 1
            progress = currentIdx
        }
        val restartIntervalHint = bindHint(
            intervalBar, "Включение камеры",
            "Как часто камера просыпается, чтобы замерить свет. Слева — непрерывно: реакция мгновенная, " +
                "но расход выше и светодиод камеры горит постоянно. Правее — реже включения: экономия, " +
                "зато яркость подстроится с задержкой."
        )
        intervalBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val sec = intervalSeconds[progress]
                intervalCaption.text = "Включение камеры: ${fmtInterval(sec)}"
                if (fromUser) settings.sampleIntervalMs = sec * 1000
                restartIntervalHint()
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {}

            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })
        root.addView(intervalCaption)
        root.addView(intervalBar)

        return ScrollView(this).apply { addView(root) }
    }

    private fun updateStatus() {
        val current = try {
            Settings.Global.getInt(contentResolver, "picture_backlight", -1)
        } catch (t: Throwable) {
            -1
        }
        val luma = AmbientService.lastLuma
        val frame = if (AmbientService.isRunning) "${(luma * 100).toInt()}%" else "—"
        statusView?.text = "Сейчас: экран ${if (current >= 0) "$current%" else "—"}, кадр $frame"
    }

    override fun onResume() {
        super.onResume()
        uiHandler.post(statusTick)
    }

    override fun onPause() {
        super.onPause()
        uiHandler.removeCallbacks(statusTick)
    }

    private fun addSlider(
        parent: LinearLayout,
        label: String,
        from: Int,
        to: Int,
        initial: Int,
        hint: String,
        onChange: (Int) -> Unit
    ) {
        val caption = TextView(this).apply {
            text = "$label: $initial"
            textSize = 18f
            setPadding(0, 16, 0, 4)
        }
        val bar = SeekBar(this).apply {
            max = to - from
            progress = (initial - from).coerceIn(0, to - from)
        }
        val restartHint = bindHint(bar, label, hint)
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val value = from + progress
                caption.text = "$label: $value"
                if (fromUser) onChange(value)
                restartHint()
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {}

            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })
        parent.addView(caption)
        parent.addView(bar)
    }

    /**
     * Подсказка по настройке: если элемент в фокусе и его не трогают HINT_DELAY_MS,
     * всплывает окно с объяснением простым языком. Возвращает функцию сброса таймера.
     */
    private fun bindHint(view: View, title: String, hint: String): () -> Unit {
        val pending = Runnable {
            if (view.isFocused && !isFinishing) {
                hintDialog?.dismiss()
                hintDialog = AlertDialog.Builder(this)
                    .setTitle(title)
                    .setMessage(hint)
                    .setPositiveButton("Понятно") { d, _ -> d.dismiss() }
                    .create()
                hintDialog?.show()
            }
        }
        fun restart() {
            uiHandler.removeCallbacks(pending)
            if (view.isFocused) uiHandler.postDelayed(pending, HINT_DELAY_MS)
        }
        view.setOnFocusChangeListener { _, hasFocus ->
            uiHandler.removeCallbacks(pending)
            if (hasFocus) {
                hintDialog?.dismiss()
                uiHandler.postDelayed(pending, HINT_DELAY_MS)
            }
        }
        return { restart() }
    }
}

