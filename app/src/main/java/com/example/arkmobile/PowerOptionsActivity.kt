package com.example.arkmobile

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.view.View
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.isNotEmpty
import androidx.core.widget.NestedScrollView
import com.example.arkmobile.ai.resource.PowerDecision
import com.example.arkmobile.ai.resource.PowerProfile
import com.example.arkmobile.ai.resource.PowerReason
import com.example.arkmobile.ai.resource.PowerResourceManager
import com.example.arkmobile.ai.resource.PowerSettings
import com.example.arkmobile.ai.resource.WorkIntensity
import com.google.android.material.card.MaterialCardView
import com.google.android.material.slider.Slider
import com.google.android.material.switchmaterial.SwitchMaterial
import kotlin.math.roundToInt

/**
 * Power Options: one profile + battery choices, backed by the shared
 * [PowerResourceManager] policy used by indexing, imports, and AI knowledge
 * work. Shows only live values the platform can actually provide.
 */
class PowerOptionsActivity : AppCompatActivity() {

    private lateinit var settings: SettingsManager
    private var isRedFilterActive = false
    private var power = PowerSettings()
    private var bindingProfiles = false
    private var bindingBattery = false

    private val profileSwitches = LinkedHashMap<PowerProfile, SwitchMaterial>()
    private val stateListener: () -> Unit = { if (!isFinishing && !isDestroyed) refreshStatus() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_power_options)
        settings = SettingsManager(this)
        isRedFilterActive = intent.getBooleanExtra(EXTRA_RED_FILTER_ACTIVE, settings.isRedFilterActive)
        power = settings.powerSettings()

        findViewById<ImageButton>(R.id.btn_back).setOnClickListener { finish() }
        setupProfileRows()
        setupBatteryControls()
        applyThemeColors()
        refreshStatus()
    }

    override fun onResume() {
        super.onResume()
        PowerResourceManager.addListener(stateListener)
        refreshStatus()
    }

    override fun onPause() {
        PowerResourceManager.removeListener(stateListener)
        super.onPause()
    }

    private fun setupProfileRows() {
        val holder = findViewById<LinearLayout>(R.id.profile_holder)
        val profiles = listOf(
            Triple(
                PowerProfile.BALANCED,
                R.string.power_profile_balanced_title,
                R.string.power_profile_balanced_subtitle,
            ),
            Triple(
                PowerProfile.BATTERY_SAVER,
                R.string.power_profile_battery_saver_title,
                R.string.power_profile_battery_saver_subtitle,
            ),
            Triple(
                PowerProfile.HIGH_PERFORMANCE,
                R.string.power_profile_high_performance_title,
                R.string.power_profile_high_performance_subtitle,
            ),
            Triple(
                PowerProfile.ADAPTIVE,
                R.string.power_profile_adaptive_title,
                R.string.power_profile_adaptive_subtitle,
            ),
        )
        for ((profile, titleRes, subtitleRes) in profiles) {
            if (holder.isNotEmpty()) holder.addView(divider())
            val row = layoutInflater.inflate(R.layout.item_privacy_radio, holder, false)
            val title = getString(titleRes)
            row.findViewById<TextView>(R.id.tv_radio_title).text = title
            row.findViewById<TextView>(R.id.tv_radio_subtitle).text = getString(subtitleRes)
            val toggle = row.findViewById<SwitchMaterial>(R.id.switch_radio)
            toggle.id = View.generateViewId()
            toggle.isUseMaterialThemeColors = false
            toggle.thumbTintList = ContextCompat.getColorStateList(this, R.color.ark_switch_thumb)
            toggle.trackTintList = ContextCompat.getColorStateList(this, R.color.ark_switch_track)
            toggle.contentDescription = title
            toggle.setOnCheckedChangeListener { _, checked ->
                if (bindingProfiles) return@setOnCheckedChangeListener
                if (checked) {
                    selectProfile(profile)
                } else {
                    // A profile row is a single-choice control; re-check it
                    // instead of leaving no profile selected.
                    refreshProfiles()
                }
            }
            row.setOnClickListener { selectProfile(profile) }
            profileSwitches[profile] = toggle
            holder.addView(row)
        }
        refreshProfiles()
    }

    private fun selectProfile(profile: PowerProfile) {
        if (power.profile != profile) {
            power = power.copy(profile = profile)
            savePower()
        }
        refreshProfiles()
    }

    private fun refreshProfiles() {
        bindingProfiles = true
        for ((profile, toggle) in profileSwitches) {
            toggle.isChecked = profile == power.profile
        }
        bindingProfiles = false
    }

    private fun setupBatteryControls() {
        val preferCharging = findViewById<SwitchMaterial>(R.id.switch_power_prefer_charging)
        val reduceThreshold = findViewById<SwitchMaterial>(R.id.switch_power_reduce_threshold)
        val restrict = findViewById<SwitchMaterial>(R.id.switch_power_restrict_not_charging)
        val slider = findViewById<Slider>(R.id.slider_power_threshold)

        bindSwitch(
            preferCharging,
            findViewById(R.id.row_power_charging),
            power.preferIntensiveWhileCharging,
        ) { checked ->
            power = power.copy(preferIntensiveWhileCharging = checked)
            savePower()
        }
        bindSwitch(
            reduceThreshold,
            findViewById(R.id.row_power_threshold_switch),
            power.reduceBelowThreshold,
        ) { checked ->
            power = power.copy(reduceBelowThreshold = checked)
            savePower()
            refreshThresholdUi()
        }
        bindSwitch(
            restrict,
            findViewById(R.id.row_power_restrict),
            power.restrictBackgroundWhenNotCharging,
        ) { checked ->
            power = power.copy(restrictBackgroundWhenNotCharging = checked)
            savePower()
        }

        // Keep the slider on a valid step for any stored value.
        val snapped = (((power.batteryThresholdPercent - PowerSettings.MIN_THRESHOLD)
            .coerceIn(0, PowerSettings.MAX_THRESHOLD - PowerSettings.MIN_THRESHOLD)) / 5) * 5 +
            PowerSettings.MIN_THRESHOLD
        slider.value = snapped.toFloat()
        slider.addOnChangeListener { _, value, _ ->
            val percent = value.roundToInt()
            if (power.batteryThresholdPercent != percent) {
                power = power.copy(batteryThresholdPercent = percent)
                savePower()
                refreshThresholdUi()
            }
        }
        refreshThresholdUi()
    }

    private fun bindSwitch(
        toggle: SwitchMaterial,
        row: View,
        checked: Boolean,
        onChange: (Boolean) -> Unit,
    ) {
        bindingBattery = true
        toggle.isUseMaterialThemeColors = false
        toggle.thumbTintList = ContextCompat.getColorStateList(this, R.color.ark_switch_thumb)
        toggle.trackTintList = ContextCompat.getColorStateList(this, R.color.ark_switch_track)
        toggle.isChecked = checked
        bindingBattery = false
        toggle.setOnCheckedChangeListener { _, isChecked ->
            if (bindingBattery) return@setOnCheckedChangeListener
            onChange(isChecked)
            refreshStatus()
        }
        row.setOnClickListener { toggle.toggle() }
    }

    private fun refreshThresholdUi() {
        val slider = findViewById<Slider>(R.id.slider_power_threshold)
        val label = findViewById<TextView>(R.id.tv_power_threshold_label)
        slider.isEnabled = power.reduceBelowThreshold
        slider.alpha = if (power.reduceBelowThreshold) 1f else 0.5f
        label.alpha = if (power.reduceBelowThreshold) 1f else 0.5f
        label.text = getString(R.string.power_threshold_label, power.batteryThresholdPercent)
    }

    private fun savePower() {
        power = power.normalized()
        settings.savePowerSettings(power)
        PowerResourceManager.onPowerSettingsChanged()
        refreshStatus()
    }

    private fun refreshStatus() {
        val decision = PowerResourceManager.decision(this)
        val snapshot = PowerResourceManager.snapshot(this)

        findViewById<TextView>(R.id.tv_power_status_profile).text =
            getString(R.string.power_status_selected, profileLabel(decision.requestedProfile))

        val autoView = findViewById<TextView>(R.id.tv_power_status_auto)
        val reasons = reasonText(decision)
        val effectiveDiffers = decision.effectiveProfile != decision.requestedProfile
        if (decision.autoLimited) {
            val explanation = getString(
                R.string.power_status_auto_limited,
                reasons.ifBlank { profileLabel(decision.effectiveProfile) },
            )
            autoView.text = if (effectiveDiffers) {
                getString(
                    R.string.power_status_effective,
                    profileLabel(decision.effectiveProfile),
                ) + "\n" + explanation
            } else {
                explanation
            }
            autoView.visibility = View.VISIBLE
        } else if (effectiveDiffers) {
            autoView.text = buildString {
                append(
                    getString(
                        R.string.power_status_effective,
                        profileLabel(decision.effectiveProfile),
                    ),
                )
                if (reasons.isNotBlank()) append("\n").append(reasons)
            }
            autoView.visibility = View.VISIBLE
        } else if (decision.requestedProfile == PowerProfile.BATTERY_SAVER && reasons.isNotBlank()) {
            autoView.text = reasons
            autoView.visibility = View.VISIBLE
        } else {
            autoView.text = ""
            autoView.visibility = View.GONE
        }

        val batteryView = findViewById<TextView>(R.id.tv_power_status_battery)
        batteryView.text = if (decision.batteryPercent in 0..100) {
            getString(
                R.string.power_status_battery,
                decision.batteryPercent,
                getString(
                    if (decision.charging) R.string.power_status_charging
                    else R.string.power_status_not_charging,
                ),
            )
        } else if (decision.charging) {
            getString(R.string.power_status_battery_unknown) + " · " +
                getString(R.string.power_status_charging)
        } else {
            getString(R.string.power_status_battery_unknown)
        }

        val thermalView = findViewById<TextView>(R.id.tv_power_status_thermal)
        if (PowerResourceManager.isThermalStatusSupported(this)) {
            thermalView.visibility = View.VISIBLE
            thermalView.text = getString(
                R.string.power_status_thermal,
                thermalLabel(decision.thermalStatus),
            )
        } else {
            thermalView.visibility = View.GONE
        }

        val memoryView = findViewById<TextView>(R.id.tv_power_status_memory)
        if (snapshot.availableRamBytes > 0L && snapshot.totalRamBytes > 0L) {
            // Format through the platform so the unit matches what Android
            // reports rather than inventing a decimal-GB estimate.
            val free = android.text.format.Formatter.formatShortFileSize(
                this,
                snapshot.availableRamBytes,
            )
            memoryView.text = getString(R.string.power_status_memory, free)
            memoryView.visibility = View.VISIBLE
        } else {
            memoryView.text = ""
            memoryView.visibility = View.GONE
        }

        val activityLines = ArrayList<String>()
        if (decision.foregroundAiActive) {
            activityLines += getString(R.string.power_status_foreground_ai)
        }
        if (decision.thermalCritical) {
            activityLines += getString(R.string.power_status_thermal_critical)
        }
        activityLines += getString(
            when (decision.intensity) {
                WorkIntensity.PAUSED -> R.string.power_status_background_paused
                WorkIntensity.REDUCED -> R.string.power_status_background_reduced
                WorkIntensity.NORMAL -> R.string.power_status_background_normal
                WorkIntensity.HIGH -> R.string.power_status_background_high
                WorkIntensity.INTENSIVE -> R.string.power_status_background_intensive
            },
        )
        findViewById<TextView>(R.id.tv_power_status_activity).text =
            activityLines.joinToString("\n")
        findViewById<TextView>(R.id.tv_power_status_effect).text =
            getString(profileEffect(decision.requestedProfile))
    }

    private fun reasonText(decision: PowerDecision): String {
        val parts = ArrayList<String>()
        val reasons = decision.reasons
        fun addIf(reason: PowerReason, textRes: Int) {
            if (reason in reasons) parts += getString(textRes)
        }
        addIf(PowerReason.LOW_RAM_DEVICE, R.string.power_reason_low_ram)
        addIf(PowerReason.LOW_MEMORY, R.string.power_reason_low_memory)
        if (PowerReason.THERMAL_CRITICAL in reasons ||
            PowerReason.THERMAL_ELEVATED in reasons ||
            PowerReason.THERMAL_LIGHT in reasons
        ) {
            parts += getString(R.string.power_reason_thermal)
        }
        addIf(PowerReason.POWER_SAVE_MODE, R.string.power_reason_power_save)
        addIf(PowerReason.LOW_BATTERY, R.string.power_reason_low_battery)
        addIf(PowerReason.BELOW_BATTERY_THRESHOLD, R.string.power_reason_threshold)
        addIf(PowerReason.RESTRICT_WHEN_NOT_CHARGING, R.string.power_reason_restrict)
        addIf(PowerReason.BATTERY_SAVER_PROFILE, R.string.power_reason_battery_saver)
        addIf(PowerReason.FOREGROUND_AI, R.string.power_reason_foreground_ai)
        return parts.joinToString("; ")
    }

    private fun profileLabel(profile: PowerProfile): String = getString(
        when (profile) {
            PowerProfile.BATTERY_SAVER -> R.string.power_profile_battery_saver_title
            PowerProfile.BALANCED -> R.string.power_profile_balanced_title
            PowerProfile.HIGH_PERFORMANCE -> R.string.power_profile_high_performance_title
            PowerProfile.ADAPTIVE -> R.string.power_profile_adaptive_title
        },
    )

    private fun profileEffect(profile: PowerProfile): Int = when (profile) {
        PowerProfile.BATTERY_SAVER -> R.string.power_effect_battery_saver
        PowerProfile.BALANCED -> R.string.power_effect_balanced
        PowerProfile.HIGH_PERFORMANCE -> R.string.power_effect_high_performance
        PowerProfile.ADAPTIVE -> R.string.power_effect_adaptive
    }

    private fun thermalLabel(status: Int): String = getString(
        when (status) {
            0 -> R.string.power_thermal_none
            1 -> R.string.power_thermal_light
            2 -> R.string.power_thermal_moderate
            3 -> R.string.power_thermal_severe
            4 -> R.string.power_thermal_critical
            5 -> R.string.power_thermal_emergency
            else -> R.string.power_thermal_shutdown
        },
    )

    private fun divider(): View = View(this).apply {
        setBackgroundColor(ContextCompat.getColor(this@PowerOptionsActivity, R.color.card_stroke))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(1),
        ).apply {
            marginStart = dp(16)
            marginEnd = dp(16)
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

    private fun applyThemeColors() {
        val accent = ContextCompat.getColor(this, R.color.amber_accent)
        val bg = ContextCompat.getColor(this, R.color.bg_dark)
        val cardBg = ContextCompat.getColor(this, R.color.card_bg)
        val stroke = ContextCompat.getColor(this, R.color.card_stroke)

        findViewById<NestedScrollView>(R.id.root_power_options).setBackgroundColor(bg)
        findViewById<ImageButton>(R.id.btn_back).imageTintList = ColorStateList.valueOf(accent)
        findViewById<TextView>(R.id.tv_power_options_header).setTextColor(accent)
        listOf(
            findViewById<TextView>(R.id.tv_power_section_status),
            findViewById<TextView>(R.id.tv_power_profiles_heading),
            findViewById<TextView>(R.id.tv_power_battery_heading),
        ).forEach { it.setTextColor(accent) }
        listOf(
            findViewById<MaterialCardView>(R.id.card_power_status),
            findViewById<MaterialCardView>(R.id.card_power_profiles),
            findViewById<MaterialCardView>(R.id.card_power_battery),
        ).forEach { card ->
            card.setCardBackgroundColor(cardBg)
            card.strokeColor = stroke
        }
        ScreenDisplay.apply(window, settings, isRedFilterActive, bg)
    }

    companion object {
        private const val EXTRA_RED_FILTER_ACTIVE = "extra_red_filter_active"

        fun createIntent(context: Context, isRedFilterActive: Boolean): Intent {
            return Intent(context, PowerOptionsActivity::class.java).apply {
                putExtra(EXTRA_RED_FILTER_ACTIVE, isRedFilterActive)
            }
        }
    }
}
