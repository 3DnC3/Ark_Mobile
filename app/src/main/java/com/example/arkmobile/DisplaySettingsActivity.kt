package com.example.arkmobile

import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.ImageButton
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.widget.NestedScrollView
import com.google.android.material.slider.Slider
import com.google.android.material.switchmaterial.SwitchMaterial
import kotlin.math.roundToInt

/**
 * Display & Visibility. Screen brightness and the red filter are saved separately.
 */
class DisplaySettingsActivity : ArkActivity() {

    private lateinit var settings: SettingsManager
    private var binding = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_display_settings)
        settings = SettingsManager(this)
        findViewById<ImageButton>(R.id.btn_back).setOnClickListener { finish() }
        findViewById<NestedScrollView>(R.id.root_display_scroll)
            .setBackgroundColor(ContextCompat.getColor(this, R.color.bg_dark))

        listOf(
            R.id.switch_auto_brightness,
            R.id.switch_red_filter,
            R.id.switch_outdoor,
            R.id.switch_high_contrast,
            R.id.switch_reduce_effects,
            R.id.switch_large_headings,
            R.id.switch_bold,
            R.id.switch_text_contrast,
        ).forEach { id -> tint(findViewById(id)) }

        findViewById<SwitchMaterial>(R.id.switch_red_filter).setOnCheckedChangeListener { _, checked ->
            if (binding) return@setOnCheckedChangeListener
            settings.isRedFilterActive = checked
            findViewById<Slider>(R.id.slider_red_brightness).isEnabled = checked
            refreshAppearance()
        }
        findViewById<SwitchMaterial>(R.id.switch_auto_brightness).setOnCheckedChangeListener { _, checked ->
            if (binding) return@setOnCheckedChangeListener
            settings.automaticBrightness = checked
            refreshAppearance()
        }
        findViewById<SwitchMaterial>(R.id.switch_outdoor).setOnCheckedChangeListener { _, checked ->
            if (binding) return@setOnCheckedChangeListener
            settings.outdoorVisibility = checked
            refreshAppearance()
        }
        findViewById<SwitchMaterial>(R.id.switch_high_contrast).setOnCheckedChangeListener { _, checked ->
            if (binding) return@setOnCheckedChangeListener
            settings.highContrast = checked
            refreshAppearance()
        }
        findViewById<SwitchMaterial>(R.id.switch_reduce_effects).setOnCheckedChangeListener { _, checked ->
            if (binding) return@setOnCheckedChangeListener
            settings.reduceVisualEffects = checked
            recreate()
        }
        findViewById<SwitchMaterial>(R.id.switch_large_headings).setOnCheckedChangeListener { _, checked ->
            if (binding) return@setOnCheckedChangeListener
            settings.largerHeadings = checked
            recreate()
        }
        findViewById<SwitchMaterial>(R.id.switch_bold).setOnCheckedChangeListener { _, checked ->
            if (binding) return@setOnCheckedChangeListener
            settings.boldText = checked
            recreate()
        }
        findViewById<SwitchMaterial>(R.id.switch_text_contrast).setOnCheckedChangeListener { _, checked ->
            if (binding) return@setOnCheckedChangeListener
            settings.increasedTextContrast = checked
            recreate()
        }

        wireLevel(R.id.slider_screen_brightness) { value ->
            settings.screenBrightness = value
            settings.brightnessManualHold = true
            refreshAppearance()
        }
        wireLevel(R.id.slider_red_brightness) { value ->
            settings.redFilterBrightness = value
            refreshAppearance()
        }
        wireLevel(R.id.slider_day_brightness) { value ->
            settings.dayBrightness = value
            refreshAppearance()
        }
        wireLevel(R.id.slider_night_brightness) { value ->
            settings.nightBrightness = value
            refreshAppearance()
        }
        findViewById<Slider>(R.id.slider_text_size).addOnChangeListener { _, value, fromUser ->
            if (!fromUser || binding) return@addOnChangeListener
            findViewById<TextView>(R.id.tv_text_size).text =
                getString(R.string.display_text_size, value.roundToInt())
        }
        findViewById<Slider>(R.id.slider_text_size).addOnSliderTouchListener(object : Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(slider: Slider) = Unit
            override fun onStopTrackingTouch(slider: Slider) {
                if (binding) return
                settings.textScale = slider.value / 100f
                recreate()
            }
        })

        findViewById<RadioGroup>(R.id.group_theme).setOnCheckedChangeListener { _, checkedId ->
            if (binding) return@setOnCheckedChangeListener
            val mode = modeFor(checkedId)
            settings.displayThemeMode = mode
            if (mode == DisplaySchedule.ThemeMode.SUNRISE || mode == DisplaySchedule.ThemeMode.SCHEDULE) {
                settings.brightnessManualHold = false
            }
            showModeDetails()
            DisplayController.apply(this, userEdited = true)
        }
        findViewById<View>(R.id.btn_day_start).setOnClickListener {
            pickTime(settings.dayStartMinutes) { minutes ->
                settings.dayStartMinutes = minutes
                settings.brightnessManualHold = false
                showModeDetails()
                DisplayController.apply(this, userEdited = true)
            }
        }
        findViewById<View>(R.id.btn_night_start).setOnClickListener {
            pickTime(settings.nightStartMinutes) { minutes ->
                settings.nightStartMinutes = minutes
                settings.brightnessManualHold = false
                showModeDetails()
                DisplayController.apply(this, userEdited = true)
            }
        }
        findViewById<View>(R.id.btn_preset_low).setOnClickListener {
            applyPreset(DisplaySchedule.PRESET_LOW)
        }
        findViewById<View>(R.id.btn_preset_medium).setOnClickListener {
            applyPreset(DisplaySchedule.PRESET_MEDIUM)
        }
        findViewById<View>(R.id.btn_preset_high).setOnClickListener {
            applyPreset(DisplaySchedule.PRESET_HIGH)
        }
        findViewById<View>(R.id.btn_restore_display).setOnClickListener {
            settings.restoreDisplayDefaults()
            TopToast.makeText(this, R.string.display_restored, Toast.LENGTH_SHORT).show()
            recreate()
        }
        bind()
    }

    override fun onResume() {
        super.onResume()
        if (this::settings.isInitialized) bind()
    }

    private fun bind() {
        binding = true
        findViewById<SwitchMaterial>(R.id.switch_red_filter).isChecked = settings.isRedFilterActive
        findViewById<SwitchMaterial>(R.id.switch_auto_brightness).isChecked = settings.automaticBrightness
        findViewById<SwitchMaterial>(R.id.switch_outdoor).isChecked = settings.outdoorVisibility
        findViewById<SwitchMaterial>(R.id.switch_high_contrast).isChecked = settings.highContrast
        findViewById<SwitchMaterial>(R.id.switch_reduce_effects).isChecked = settings.reduceVisualEffects
        findViewById<SwitchMaterial>(R.id.switch_large_headings).isChecked = settings.largerHeadings
        findViewById<SwitchMaterial>(R.id.switch_bold).isChecked = settings.boldText
        findViewById<SwitchMaterial>(R.id.switch_text_contrast).isChecked = settings.increasedTextContrast
        val red = findViewById<Slider>(R.id.slider_red_brightness)
        red.value = percent(settings.redFilterBrightness)
        red.isEnabled = settings.isRedFilterActive
        findViewById<Slider>(R.id.slider_day_brightness).value = percent(settings.dayBrightness)
        findViewById<Slider>(R.id.slider_night_brightness).value = percent(settings.nightBrightness)
        findViewById<Slider>(R.id.slider_text_size).value = percent(settings.textScale)
        findViewById<RadioButton>(radioFor(settings.displayThemeMode)).isChecked = true
        binding = false
        showModeDetails()
        refreshLabels()
    }

    private fun refreshAppearance() {
        refreshLabels()
        ScreenDisplay.apply(
            window,
            settings,
            settings.isRedFilterActive,
            ContextCompat.getColor(this, R.color.bg_dark),
        )
    }

    private fun refreshLabels() {
        val screen = findViewById<Slider>(R.id.slider_screen_brightness)
        if (!screen.isPressed) {
            binding = true
            screen.value = percent(shownScreenLevel())
            binding = false
        }
        findViewById<TextView>(R.id.tv_screen_brightness).text =
            getString(R.string.label_screen_brightness, screen.value.roundToInt())
        findViewById<TextView>(R.id.tv_red_brightness).text =
            getString(R.string.label_red_filter_brightness, findViewById<Slider>(R.id.slider_red_brightness).value.roundToInt())
        findViewById<TextView>(R.id.tv_day_brightness).text =
            getString(R.string.display_day_brightness, findViewById<Slider>(R.id.slider_day_brightness).value.roundToInt())
        findViewById<TextView>(R.id.tv_night_brightness).text =
            getString(R.string.display_night_brightness, findViewById<Slider>(R.id.slider_night_brightness).value.roundToInt())
        findViewById<TextView>(R.id.tv_text_size).text =
            getString(R.string.display_text_size, findViewById<Slider>(R.id.slider_text_size).value.roundToInt())
        val note = if (settings.brightnessManualHold) {
            R.string.display_screen_hold
        } else {
            R.string.display_screen_note
        }
        findViewById<TextView>(R.id.tv_screen_brightness_note).setText(note)
    }

    private fun shownScreenLevel(): Float {
        val fix = runCatching { DisplayLocation.lastFix(this) }.getOrNull()
        return DisplaySchedule.decide(
            mode = settings.displayThemeMode,
            screen = settings.screenBrightness,
            dayLevel = settings.dayBrightness,
            nightLevel = settings.nightBrightness,
            manualHold = settings.brightnessManualHold,
            dayStart = settings.dayStartMinutes,
            nightStart = settings.nightStartMinutes,
            storedPeriod = settings.appliedDisplayPeriod,
            periodChangedAt = settings.displayPeriodChangedAt,
            latitude = fix?.latitude,
            longitude = fix?.longitude,
            epochMillis = System.currentTimeMillis(),
            zone = java.time.ZoneId.systemDefault(),
            honorDelay = true,
        ).effectiveScreen
    }

    private fun showModeDetails() {
        val mode = settings.displayThemeMode
        val schedule = findViewById<View>(R.id.group_schedule)
        schedule.visibility = if (mode == DisplaySchedule.ThemeMode.SCHEDULE) View.VISIBLE else View.GONE
        val sunrise = findViewById<TextView>(R.id.tv_sunrise_note)
        sunrise.visibility = if (mode == DisplaySchedule.ThemeMode.SUNRISE) View.VISIBLE else View.GONE
        if (mode == DisplaySchedule.ThemeMode.SUNRISE) {
            val known = DisplayLocation.lastFix(this) != null
            sunrise.setText(if (known) R.string.display_sunrise_known else R.string.display_sunrise_missing)
        }
        findViewById<TextView>(R.id.btn_day_start).text =
            getString(R.string.display_day_starts, clock(settings.dayStartMinutes))
        findViewById<TextView>(R.id.btn_night_start).text =
            getString(R.string.display_night_starts, clock(settings.nightStartMinutes))
    }

    private fun applyPreset(level: Float) {
        settings.screenBrightness = level
        settings.automaticBrightness = false
        settings.brightnessManualHold = true
        binding = true
        findViewById<SwitchMaterial>(R.id.switch_auto_brightness).isChecked = false
        findViewById<Slider>(R.id.slider_screen_brightness).value = percent(level)
        binding = false
        refreshAppearance()
    }

    private fun wireLevel(sliderId: Int, onChange: (Float) -> Unit) {
        findViewById<Slider>(sliderId).addOnChangeListener { _, value, fromUser ->
            if (!fromUser || binding) return@addOnChangeListener
            onChange(value / 100f)
        }
    }

    private fun pickTime(current: Int, onPick: (Int) -> Unit) {
        val minutes = ((current % 1440) + 1440) % 1440
        TimePickerDialog(this, { _, hour, minute -> onPick(hour * 60 + minute) }, minutes / 60, minutes % 60, true)
            .show()
    }

    private fun tint(switch: SwitchMaterial) {
        switch.isUseMaterialThemeColors = false
        switch.thumbTintList = ContextCompat.getColorStateList(this, R.color.ark_switch_thumb)
        switch.trackTintList = ContextCompat.getColorStateList(this, R.color.ark_switch_track)
    }

    private fun percent(value: Float): Float = (value * 100f).roundToInt().coerceIn(2, 130).toFloat()

    private fun clock(minutes: Int): String {
        val wrapped = ((minutes % 1440) + 1440) % 1440
        return "%02d:%02d".format(wrapped / 60, wrapped % 60)
    }

    private fun modeFor(checkedId: Int): DisplaySchedule.ThemeMode {
        return when (checkedId) {
            R.id.radio_theme_light -> DisplaySchedule.ThemeMode.ALWAYS_LIGHT
            R.id.radio_theme_system -> DisplaySchedule.ThemeMode.FOLLOW_SYSTEM
            R.id.radio_theme_sunrise -> DisplaySchedule.ThemeMode.SUNRISE
            R.id.radio_theme_schedule -> DisplaySchedule.ThemeMode.SCHEDULE
            else -> DisplaySchedule.ThemeMode.ALWAYS_DARK
        }
    }

    private fun radioFor(mode: DisplaySchedule.ThemeMode): Int {
        return when (mode) {
            DisplaySchedule.ThemeMode.ALWAYS_LIGHT -> R.id.radio_theme_light
            DisplaySchedule.ThemeMode.ALWAYS_DARK -> R.id.radio_theme_dark
            DisplaySchedule.ThemeMode.FOLLOW_SYSTEM -> R.id.radio_theme_system
            DisplaySchedule.ThemeMode.SUNRISE -> R.id.radio_theme_sunrise
            DisplaySchedule.ThemeMode.SCHEDULE -> R.id.radio_theme_schedule
        }
    }

    companion object {
        fun createIntent(context: Context): Intent {
            return Intent(context, DisplaySettingsActivity::class.java)
        }
    }
}
