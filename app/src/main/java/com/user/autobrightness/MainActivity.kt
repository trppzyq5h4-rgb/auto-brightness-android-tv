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
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.os.LocaleListCompat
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
            text = getString(R.string.title)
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
            text = getString(R.string.btn_start)
            setOnClickListener {
                ContextCompat.startForegroundService(
                    this@MainActivity,
                    Intent(this@MainActivity, AmbientService::class.java)
                )
            }
        }
        root.addView(start)

        val stop = Button(this).apply {
            text = getString(R.string.btn_stop)
            setOnClickListener {
                stopService(Intent(this@MainActivity, AmbientService::class.java))
            }
        }
        root.addView(stop)

        val autostartButton = Button(this).apply {
            text = getString(
                if (settings.autostartEnabled) R.string.btn_autostart_on else R.string.btn_autostart_off
            )
            setOnClickListener {
                settings.autostartEnabled = !settings.autostartEnabled
                text = getString(
                    if (settings.autostartEnabled) R.string.btn_autostart_on else R.string.btn_autostart_off
                )
            }
        }
        root.addView(autostartButton)

        val reset = Button(this).apply {
            text = getString(R.string.btn_reset)
            setOnClickListener {
                settings.resetToDefaults()
                recreate()
            }
        }
        root.addView(reset)

        addSlider(
            root, getString(R.string.lbl_min), 0, 40, settings.minBrightness,
            getString(R.string.hint_min)
        ) { settings.minBrightness = it }

        addSlider(
            root, getString(R.string.lbl_max), 40, 100, settings.maxBrightness,
            getString(R.string.hint_max)
        ) { settings.maxBrightness = it }

        addSlider(
            root, getString(R.string.lbl_dark), 0, 60, settings.darkAtPercent,
            getString(R.string.hint_dark)
        ) { settings.darkAtPercent = it }

        addSlider(
            root, getString(R.string.lbl_bright), 10, 100, settings.brightAtPercent,
            getString(R.string.hint_bright)
        ) { settings.brightAtPercent = it }

        addSlider(
            root, getString(R.string.lbl_speed), 5, 90, settings.speedPercent,
            getString(R.string.hint_speed)
        ) { settings.speedPercent = it }

        addSlider(
            root, getString(R.string.lbl_hyst), 1, 10, settings.hysteresisPercent,
            getString(R.string.hint_hyst)
        ) { settings.hysteresisPercent = it }

        // Включение камеры: 0 — непрерывно, дальше по возрастанию.
        val intervalSeconds = intArrayOf(0, 5, 10, 15, 20, 30, 45, 60, 120, 180, 300, 600, 900, 1800)
        val currentIdx = intervalSeconds.indexOfFirst { it * 1000 == settings.sampleIntervalMs }
            .takeIf { it >= 0 } ?: 2
        val intervalLabel = getString(R.string.lbl_interval)
        val intervalCaption = TextView(this).apply {
            text = getString(R.string.caption_template, intervalLabel, intervalSeconds[currentIdx])
            textSize = 18f
            setPadding(0, 16, 0, 4)
        }
        intervalCaption.text = "$intervalLabel: ${formatInterval(intervalSeconds[currentIdx])}"
        val intervalBar = SeekBar(this).apply {
            max = intervalSeconds.size - 1
            progress = currentIdx
        }
        val restartIntervalHint = bindHint(intervalBar, intervalLabel, getString(R.string.hint_interval))
        intervalBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val sec = intervalSeconds[progress]
                intervalCaption.text = "$intervalLabel: ${formatInterval(sec)}"
                if (fromUser) settings.sampleIntervalMs = sec * 1000
                restartIntervalHint()
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {}

            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })
        root.addView(intervalCaption)
        root.addView(intervalBar)

        val languageButton = Button(this).apply {
            text = getString(R.string.btn_language, currentLanguageName())
            setOnClickListener { showLanguageDialog() }
        }
        root.addView(languageButton)

        // Ручной вызов системного окна доступа к камере: если случайно нажали «нет»,
        // или система забыла разрешение после включения телевизора.
        val usbPermissionButton = Button(this).apply {
            text = getString(R.string.btn_usb_permission)
            setOnClickListener {
                UsbPermissionState.allowManualRetry()
                startActivity(Intent(this@MainActivity, UsbPermissionActivity::class.java))
            }
        }
        root.addView(usbPermissionButton)

        return ScrollView(this).apply { addView(root) }
    }

    /** «непрерывно», «10 с», «5 мин», «1 мин 30 с» — по текущей локали. */
    private fun formatInterval(sec: Int): String = when {
        sec == 0 -> getString(R.string.interval_continuous)
        sec < 60 -> getString(R.string.interval_sec, sec)
        sec % 60 == 0 -> getString(R.string.interval_min, sec / 60)
        else -> getString(R.string.interval_min_sec, sec / 60, sec % 60)
    }

    private fun currentLanguageName(): String {
        val locales = AppCompatDelegate.getApplicationLocales()
        val tag = if (locales.isEmpty) "" else
            locales.toLanguageTags().substringBefore(',').substringBefore('-')
        return when (tag) {
            "ru" -> getString(R.string.lang_ru)
            "en" -> getString(R.string.lang_en)
            "uk" -> getString(R.string.lang_uk)
            "tr" -> getString(R.string.lang_tr)
            else -> getString(R.string.lang_system)
        }
    }

    private fun showLanguageDialog() {
        val tags = arrayOf("", "ru", "en", "uk", "tr")
        val names = arrayOf(
            getString(R.string.lang_system),
            getString(R.string.lang_ru),
            getString(R.string.lang_en),
            getString(R.string.lang_uk),
            getString(R.string.lang_tr)
        )
        AlertDialog.Builder(this)
            .setTitle(R.string.dialog_language)
            .setItems(names) { _, which ->
                val tag = tags[which]
                val locales = if (tag.isEmpty()) {
                    LocaleListCompat.getEmptyLocaleList()
                } else {
                    LocaleListCompat.forLanguageTags(tag)
                }
                AppCompatDelegate.setApplicationLocales(locales)
            }
            .show()
    }

    private fun updateStatus() {
        val current = try {
            Settings.Global.getInt(contentResolver, "picture_backlight", -1)
        } catch (t: Throwable) {
            -1
        }
        val luma = AmbientService.lastLuma
        val dash = getString(R.string.value_dash)
        val screen = if (current >= 0) "$current%" else dash
        val frame = if (AmbientService.isRunning) "${(luma * 100).toInt()}%" else dash
        statusView?.text = getString(R.string.status_template, screen, frame)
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
            text = getString(R.string.caption_template, label, initial)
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
                caption.text = getString(R.string.caption_template, label, value)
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
                    .setPositiveButton(R.string.ok) { d, _ -> d.dismiss() }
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
