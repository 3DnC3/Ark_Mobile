package com.example.arkmobile

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.CheckBox
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.core.graphics.drawable.toDrawable
import androidx.core.widget.NestedScrollView
import com.example.arkmobile.diagnose.SurvivalDiagnosticsStore
import com.example.arkmobile.storage.StorageBrowserActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.google.android.material.card.MaterialCardView
import com.google.android.material.slider.Slider
import kotlin.math.roundToInt

class SettingsActivity : AppCompatActivity() {

    private lateinit var settingsManager: SettingsManager
    private var isRedFilterActive = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        settingsManager = SettingsManager(this)
        isRedFilterActive = intent.getBooleanExtra(EXTRA_RED_FILTER_ACTIVE, settingsManager.isRedFilterActive)

        setupUI()
        applyThemeColors()
    }

    private fun setupUI() {
        val btnBack = findViewById<ImageButton>(R.id.btn_back)
        btnBack.setOnClickListener { finish() }

        // 1. AI & Model Settings
        findViewById<MaterialCardView>(R.id.card_ai_settings).setOnClickListener {
            showAiSettingsDialog()
        }

        // 2. Storage & Downloads
        findViewById<MaterialCardView>(R.id.card_storage_settings).setOnClickListener {
            startActivity(StorageBrowserActivity.createIntent(this, isRedFilterActive))
        }

        // 3. Library
        findViewById<MaterialCardView>(R.id.card_library_settings).setOnClickListener {
            startActivity(LibraryFilesActivity.createIntent(this, isRedFilterActive))
        }

        // 5. Import
        findViewById<MaterialCardView>(R.id.card_import_settings).setOnClickListener {
            startActivity(ImportSettingsActivity.createIntent(this, isRedFilterActive))
        }

        // 5. Privacy & Data
        findViewById<MaterialCardView>(R.id.card_privacy_settings).setOnClickListener {
            startActivity(PrivacyRadiosActivity.createIntent(this))
        }

        // 6. Display & Accessibility
        findViewById<MaterialCardView>(R.id.card_display_settings).setOnClickListener {
            showDisplaySettingsDialog()
        }

        // 7. About Ark Mobile
        findViewById<MaterialCardView>(R.id.card_about_app).setOnClickListener {
            showAboutDialog()
        }

        val diagnostics = findViewById<MaterialCardView>(R.id.card_survival_diagnostics)
        if (BuildConfig.SURVIVAL_DIAGNOSTICS) {
            diagnostics.visibility = View.VISIBLE
            diagnostics.setOnClickListener { showDiagnostics() }
        }
    }

    private fun showDiagnostics() {
        val check = CheckBox(this)
        check.text = getString(R.string.setting_diagnostics_switch)
        check.setTextColor(ContextCompat.getColor(this, R.color.text_primary))
        check.isChecked = SurvivalDiagnosticsStore.isEnabled(this)
        val pad = (16 * resources.displayMetrics.density).roundToInt()
        check.setPadding(pad, pad, pad, 0)
        AlertDialog.Builder(this, R.style.ThemeOverlay_Ark_DisplayDialog)
            .setTitle(R.string.setting_diagnostics_title)
            .setMessage(R.string.setting_diagnostics_body)
            .setView(check)
            .setPositiveButton(R.string.setting_diagnostics_export) { _, _ ->
                SurvivalDiagnosticsStore.setEnabled(this, check.isChecked)
                showMessageDialog(
                    R.string.setting_diagnostics_title,
                    SurvivalDiagnosticsStore.export(this),
                )
            }
            .setNegativeButton(R.string.setting_diagnostics_recall) { _, _ ->
                SurvivalDiagnosticsStore.setEnabled(this, check.isChecked)
                lifecycleScope.launch {
                    val message = withContext(Dispatchers.IO) {
                        SurvivalDiagnosticsStore.recordRecall(this@SettingsActivity)
                    }
                    if (!isDestroyed) showMessageDialog(R.string.setting_diagnostics_title, message)
                }
            }
            .setNeutralButton(android.R.string.cancel) { _, _ ->
                SurvivalDiagnosticsStore.setEnabled(this, check.isChecked)
            }
            .show()
    }

    private fun showAiSettingsDialog() {
        val manager = LocalAiManager(this)
        val message = when (val status = manager.getModelStatus()) {
            is AiModelStatus.NotInstalled -> getString(
                R.string.setting_ai_missing,
                AppConstants.AI_MODEL_FILENAME,
                LibraryStorageManager(this).modelsDir.absolutePath,
            )
            is AiModelStatus.Ready -> getString(
                R.string.setting_ai_ready,
                status.modelFile.name,
                status.modelFile.absolutePath,
            )
            is AiModelStatus.Loading -> getString(R.string.setting_ai_loading)
            is AiModelStatus.Error -> getString(R.string.setting_ai_error, status.message)
        }
        showMessageDialog(R.string.setting_ai_title, message)
    }

    private fun showDisplaySettingsDialog() {
        val content = layoutInflater.inflate(R.layout.dialog_display_settings, null)
        val checkRed = content.findViewById<CheckBox>(R.id.check_red_filter)
        val redSlider = content.findViewById<Slider>(R.id.slider_red_brightness)
        val screenSlider = content.findViewById<Slider>(R.id.slider_screen_brightness)
        val redLabel = content.findViewById<TextView>(R.id.tv_red_brightness)
        val screenLabel = content.findViewById<TextView>(R.id.tv_screen_brightness)

        fun percent(value: Float) = (value * 100f).roundToInt().coerceIn(2, 100)

        checkRed.isChecked = isRedFilterActive
        redSlider.value = percent(settingsManager.redFilterBrightness).toFloat()
        screenSlider.value = percent(settingsManager.screenBrightness).toFloat()
        redSlider.isEnabled = checkRed.isChecked

        fun refreshLabels() {
            redLabel.text = getString(R.string.label_red_filter_brightness, redSlider.value.toInt())
            screenLabel.text = getString(R.string.label_screen_brightness, screenSlider.value.toInt())
        }
        refreshLabels()

        val dialog = AlertDialog.Builder(this, R.style.ThemeOverlay_Ark_DisplayDialog)
            .setTitle(R.string.setting_display_title)
            .setView(content)
            .setPositiveButton(android.R.string.ok, null)
            .create()

        var publishing = false
        fun publish() {
            if (publishing) return
            publishing = true
            settingsManager.redFilterBrightness = redSlider.value / 100f
            settingsManager.screenBrightness = screenSlider.value / 100f
            isRedFilterActive = checkRed.isChecked
            settingsManager.isRedFilterActive = checkRed.isChecked
            redSlider.isEnabled = checkRed.isChecked
            refreshLabels()
            applyThemeColors()
            setResult(RESULT_OK, Intent().putExtra(EXTRA_RED_FILTER_ACTIVE, isRedFilterActive))
            styleDisplayDialog(dialog)
            dialog.window?.let { window ->
                ScreenDisplay.apply(
                    window,
                    settingsManager,
                    isRedFilterActive,
                    ContextCompat.getColor(this, R.color.bg_dark),
                )
            }
            publishing = false
        }

        checkRed.setOnCheckedChangeListener { _, _ -> publish() }
        val onSlide = Slider.OnChangeListener { _, _, _ -> publish() }
        val onTouch = object : Slider.OnSliderTouchListener {
            override fun onStartTrackingTouch(slider: Slider) = Unit
            override fun onStopTrackingTouch(slider: Slider) = publish()
        }
        listOf(redSlider, screenSlider).forEach { slider ->
            slider.addOnChangeListener(onSlide)
            slider.addOnSliderTouchListener(onTouch)
        }

        dialog.setOnShowListener {
            styleDisplayDialog(dialog)
            dialog.window?.let { window ->
                ScreenDisplay.apply(
                    window,
                    settingsManager,
                    isRedFilterActive,
                    ContextCompat.getColor(this, R.color.bg_dark),
                )
            }
        }
        dialog.show()
    }

    /** Keeps the display dialog on the dark field so light text does not clip. */
    private fun styleDisplayDialog(dialog: AlertDialog) {
        val bg = ContextCompat.getColor(this, R.color.bg_dark)
        val ink = ContextCompat.getColor(this, R.color.text_primary)
        dialog.window?.setBackgroundDrawable(bg.toDrawable())
        dialog.window?.decorView?.setBackgroundColor(bg)
        listOf(
            androidx.appcompat.R.id.parentPanel,
            androidx.appcompat.R.id.topPanel,
            androidx.appcompat.R.id.contentPanel,
            androidx.appcompat.R.id.buttonPanel,
            androidx.appcompat.R.id.customPanel,
        ).forEach { id ->
            dialog.findViewById<View>(id)?.setBackgroundColor(bg)
        }
        dialog.findViewById<TextView>(androidx.appcompat.R.id.alertTitle)?.setTextColor(ink)
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(ink)
    }

    private fun showAboutDialog() {
        val info = if (Build.VERSION.SDK_INT >= 33) {
            packageManager.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(packageName, 0)
        }
        val version = info.versionName ?: "1.0"
        showMessageDialog(R.string.setting_about_title, getString(R.string.setting_about_message, version))
    }

    private fun showMessageDialog(title: Int, message: String) {
        val dialog = AlertDialog.Builder(this, R.style.ThemeOverlay_Ark_DisplayDialog)
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton(android.R.string.ok, null)
            .create()
        dialog.setOnShowListener {
            styleDisplayDialog(dialog)
            dialog.findViewById<TextView>(android.R.id.message)?.setTextColor(
                ContextCompat.getColor(this, R.color.text_primary),
            )
        }
        dialog.show()
    }

    private fun applyThemeColors() {
        val accentColor = ContextCompat.getColor(this, R.color.amber_accent)
        val bgColor = ContextCompat.getColor(this, R.color.bg_dark)
        val cardBgColor = ContextCompat.getColor(this, R.color.card_bg)
        val cardStrokeColor = ContextCompat.getColor(this, R.color.card_stroke)

        findViewById<NestedScrollView>(R.id.root_settings_scroll).setBackgroundColor(bgColor)

        findViewById<ImageButton>(R.id.btn_back).imageTintList = ColorStateList.valueOf(accentColor)
        findViewById<TextView>(R.id.tv_settings_header).setTextColor(accentColor)

        // Cards
        val cards = listOf(
            findViewById<MaterialCardView>(R.id.card_ai_settings),
            findViewById<MaterialCardView>(R.id.card_storage_settings),
            findViewById<MaterialCardView>(R.id.card_library_settings),
            findViewById<MaterialCardView>(R.id.card_import_settings),
            findViewById<MaterialCardView>(R.id.card_privacy_settings),
            findViewById<MaterialCardView>(R.id.card_display_settings),
            findViewById<MaterialCardView>(R.id.card_about_app),
        )
        for (card in cards) {
            card.setCardBackgroundColor(cardBgColor)
            card.strokeColor = cardStrokeColor
        }

        // Icons
        val icons = listOf(
            findViewById<ImageView>(R.id.iv_ai_icon),
            findViewById<ImageView>(R.id.iv_storage_icon),
            findViewById<ImageView>(R.id.iv_library_icon),
            findViewById<ImageView>(R.id.iv_import_icon),
            findViewById<ImageView>(R.id.iv_privacy_icon),
            findViewById<ImageView>(R.id.iv_display_icon),
            findViewById<ImageView>(R.id.iv_about_icon),
        )
        for (icon in icons) {
            icon.imageTintList = ColorStateList.valueOf(accentColor)
        }

        // Titles
        val titles = listOf(
            findViewById<TextView>(R.id.tv_ai_title),
            findViewById<TextView>(R.id.tv_storage_title),
            findViewById<TextView>(R.id.tv_library_title),
            findViewById<TextView>(R.id.tv_import_title),
            findViewById<TextView>(R.id.tv_privacy_title),
            findViewById<TextView>(R.id.tv_display_title),
            findViewById<TextView>(R.id.tv_about_title),
        )
        for (title in titles) {
            title.setTextColor(accentColor)
        }

        ScreenDisplay.apply(window, settingsManager, isRedFilterActive, bgColor)
    }

    companion object {
        const val EXTRA_RED_FILTER_ACTIVE = "extra_red_filter_active"

        fun createIntent(context: Context, isRedFilterActive: Boolean): Intent {
            return Intent(context, SettingsActivity::class.java).apply {
                putExtra(EXTRA_RED_FILTER_ACTIVE, isRedFilterActive)
            }
        }
    }
}
