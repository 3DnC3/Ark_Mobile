package com.example.arkmobile

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.text.format.Formatter
import android.view.WindowManager
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.widget.NestedScrollView
import com.google.android.material.card.MaterialCardView

class SettingsActivity : AppCompatActivity() {

    private lateinit var settingsManager: SettingsManager
    private lateinit var storageManager: LibraryStorageManager
    private var isRedFilterActive = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        settingsManager = SettingsManager(this)
        storageManager = LibraryStorageManager(this)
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
            showStorageSettingsDialog()
        }

        // 3. Performance & Power
        findViewById<MaterialCardView>(R.id.card_performance_settings).setOnClickListener {
            showPerformanceSettingsDialog()
        }

        // 4. Library & Import
        findViewById<MaterialCardView>(R.id.card_library_settings).setOnClickListener {
            showLibrarySettingsDialog()
        }

        // 5. Privacy & Data
        findViewById<MaterialCardView>(R.id.card_privacy_settings).setOnClickListener {
            showPrivacySettingsDialog()
        }

        // 6. Display & Accessibility
        findViewById<MaterialCardView>(R.id.card_display_settings).setOnClickListener {
            showDisplaySettingsDialog()
        }

        // 7. About Ark Mobile
        findViewById<MaterialCardView>(R.id.card_about_app).setOnClickListener {
            showAboutDialog()
        }
    }

    private fun showAiSettingsDialog() {
        AlertDialog.Builder(this)
            .setTitle(R.string.setting_ai_title)
            .setMessage("Model: On-Device Local LLM (Offline)\nResponse Style: Concise Tactical\nContext Window: 4096 Tokens\n\nAI settings are optimized for local offline performance.")
            .setPositiveButton("OK", null)
            .show()
    }

    private fun showStorageSettingsDialog() {
        val bytesUsed = storageManager.getTotalStorageUsedBytes()
        val formattedSize = Formatter.formatShortFileSize(this, bytesUsed)
        val repoPath = storageManager.repositoriesDir.absolutePath

        AlertDialog.Builder(this)
            .setTitle(R.string.setting_storage_title)
            .setMessage("Total Storage Used: $formattedSize\n\nRepository Directory:\n$repoPath\n\nGitHub Online Database Link:\n${settingsManager.githubUrl}")
            .setPositiveButton("OK", null)
            .setNeutralButton("Clear Repositories") { _, _ ->
                storageManager.repositoriesDir.deleteRecursively()
                storageManager.repositoriesDir.mkdirs()
                Toast.makeText(this, "Downloaded repositories cleared", Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    private fun showPerformanceSettingsDialog() {
        val items = arrayOf("Low Power Mode (Battery Saver)", "Hardware Acceleration (NPU / GPU)")
        val checkedItems = booleanArrayOf(
            settingsManager.isLowPowerModeEnabled,
            settingsManager.isHardwareAccelEnabled,
        )

        AlertDialog.Builder(this)
            .setTitle(R.string.setting_performance_title)
            .setMultiChoiceItems(items, checkedItems) { _, which, isChecked ->
                if (which == 0) settingsManager.isLowPowerModeEnabled = isChecked
                if (which == 1) settingsManager.isHardwareAccelEnabled = isChecked
            }
            .setPositiveButton("Done", null)
            .show()
    }

    private fun showLibrarySettingsDialog() {
        val items = arrayOf("Auto-Index Downloaded Repositories")
        val checkedItems = booleanArrayOf(settingsManager.isAutoIndexEnabled)

        AlertDialog.Builder(this)
            .setTitle(R.string.setting_library_title)
            .setMultiChoiceItems(items, checkedItems) { _, _, isChecked ->
                settingsManager.isAutoIndexEnabled = isChecked
            }
            .setPositiveButton("Done", null)
            .show()
    }

    private fun showPrivacySettingsDialog() {
        val items = arrayOf("Strict Offline Mode (Block External Connections)")
        val checkedItems = booleanArrayOf(settingsManager.isStrictOfflineModeEnabled)

        AlertDialog.Builder(this)
            .setTitle(R.string.setting_privacy_title)
            .setMultiChoiceItems(items, checkedItems) { _, _, isChecked ->
                settingsManager.isStrictOfflineModeEnabled = isChecked
            }
            .setPositiveButton("Done", null)
            .show()
    }

    private fun showDisplaySettingsDialog() {
        val items = arrayOf("Red Filter Mode (Night Vision)", "High Contrast Text")
        val checkedItems = booleanArrayOf(isRedFilterActive, settingsManager.isHighContrastTextEnabled)

        AlertDialog.Builder(this)
            .setTitle(R.string.setting_display_title)
            .setMultiChoiceItems(items, checkedItems) { _, which, isChecked ->
                if (which == 0) {
                    isRedFilterActive = isChecked
                    settingsManager.isRedFilterActive = isChecked
                    applyThemeColors()
                    setResult(RESULT_OK, Intent().putExtra(EXTRA_RED_FILTER_ACTIVE, isChecked))
                }
                if (which == 1) {
                    settingsManager.isHighContrastTextEnabled = isChecked
                }
            }
            .setPositiveButton("Done", null)
            .show()
    }

    private fun showAboutDialog() {
        AlertDialog.Builder(this)
            .setTitle(R.string.setting_about_title)
            .setMessage("Ark Mobile v1.0 (Build 1)\n\nOffline Knowledge, AI & Tactical Communications Suite.\n\nDisclaimer: Emergency-use tool for offline reference and field operations. Built with open-source components.")
            .setPositiveButton("OK", null)
            .show()
    }

    private fun applyThemeColors() {
        val accentColor = ContextCompat.getColor(
            this,
            if (isRedFilterActive) R.color.red_accent else R.color.amber_accent,
        )
        val bgColor = ContextCompat.getColor(
            this,
            if (isRedFilterActive) R.color.red_bg_dark else R.color.bg_dark,
        )
        val cardBgColor = ContextCompat.getColor(
            this,
            if (isRedFilterActive) R.color.red_card_bg else R.color.card_bg,
        )
        val cardStrokeColor = ContextCompat.getColor(
            this,
            if (isRedFilterActive) R.color.red_card_stroke else R.color.card_stroke,
        )

        findViewById<NestedScrollView>(R.id.root_settings_scroll).setBackgroundColor(bgColor)
        @Suppress("DEPRECATION")
        window.statusBarColor = bgColor

        val layoutParams = window.attributes
        layoutParams.screenBrightness = if (isRedFilterActive) 0.2f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        window.attributes = layoutParams

        findViewById<ImageButton>(R.id.btn_back).imageTintList = ColorStateList.valueOf(accentColor)
        findViewById<TextView>(R.id.tv_settings_header).setTextColor(accentColor)

        // Cards
        val cards = listOf(
            findViewById<MaterialCardView>(R.id.card_ai_settings),
            findViewById<MaterialCardView>(R.id.card_storage_settings),
            findViewById<MaterialCardView>(R.id.card_performance_settings),
            findViewById<MaterialCardView>(R.id.card_library_settings),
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
            findViewById<ImageView>(R.id.iv_performance_icon),
            findViewById<ImageView>(R.id.iv_library_icon),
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
            findViewById<TextView>(R.id.tv_performance_title),
            findViewById<TextView>(R.id.tv_library_title),
            findViewById<TextView>(R.id.tv_privacy_title),
            findViewById<TextView>(R.id.tv_display_title),
            findViewById<TextView>(R.id.tv_about_title),
        )
        for (title in titles) {
            title.setTextColor(accentColor)
        }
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
