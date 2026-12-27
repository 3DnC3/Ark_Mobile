package com.example.arkmobile.storage

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.widget.NestedScrollView
import androidx.core.graphics.drawable.toDrawable
import androidx.lifecycle.lifecycleScope
import com.example.arkmobile.AiStorage
import com.example.arkmobile.LibraryStorageManager
import com.example.arkmobile.LibraryVolume
import com.example.arkmobile.R
import com.example.arkmobile.ScreenDisplay
import com.example.arkmobile.SettingsManager
import com.example.arkmobile.TopToast
import com.example.arkmobile.library.DownloadCenterActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.slider.Slider
import com.google.android.material.switchmaterial.SwitchMaterial
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class StorageSettingsActivity : AppCompatActivity() {

    private lateinit var settings: SettingsManager
    private var isRedFilterActive = false
    private var bindingSwitches = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_storage_settings)

        settings = SettingsManager(this)
        isRedFilterActive = intent.getBooleanExtra(EXTRA_RED_FILTER_ACTIVE, settings.isRedFilterActive)

        setupUI()
        applyThemeColors()
    }

    override fun onResume() {
        super.onResume()
        loadOverview()
        refreshSwitchesAndSpinners()
    }

    private fun setupUI() {
        findViewById<ImageButton>(R.id.btn_back).setOnClickListener { finish() }

        // Download Center Button
        findViewById<MaterialButton>(R.id.btn_view_download_center).setOnClickListener {
            startActivity(DownloadCenterActivity.createIntent(this, isRedFilterActive))
        }

        // Switches
        val switchWifi = findViewById<SwitchMaterial>(R.id.switch_wifi_only)
        val switchCharging = findViewById<SwitchMaterial>(R.id.switch_charging_only)
        val switchAutoResume = findViewById<SwitchMaterial>(R.id.switch_auto_resume)
        val switchNotifications = findViewById<SwitchMaterial>(R.id.switch_notifications)

        listOf(switchWifi, switchCharging, switchAutoResume, switchNotifications).forEach { sw ->
            sw.isUseMaterialThemeColors = false
            sw.thumbTintList = ContextCompat.getColorStateList(this, R.color.ark_switch_thumb)
            sw.trackTintList = ContextCompat.getColorStateList(this, R.color.ark_switch_track)
        }

        switchWifi.setOnCheckedChangeListener { _, isChecked ->
            if (!bindingSwitches) settings.downloadWifiOnly = isChecked
        }
        switchCharging.setOnCheckedChangeListener { _, isChecked ->
            if (!bindingSwitches) settings.downloadOnlyWhileCharging = isChecked
        }
        switchAutoResume.setOnCheckedChangeListener { _, isChecked ->
            if (!bindingSwitches) settings.downloadAutoResume = isChecked
        }
        switchNotifications.setOnCheckedChangeListener { _, isChecked ->
            if (!bindingSwitches) {
                settings.downloadNotifyFinished = isChecked
                settings.downloadNotifyFailed = isChecked
            }
        }

        // Simultaneous Downloads Spinner
        val spinnerSimultaneous = findViewById<Spinner>(R.id.spinner_simultaneous_downloads)
        val simOptions = listOf("1 Download at a time", "2 Downloads (Recommended)", "3 Downloads")
        val simAdapter = ArrayAdapter(this, R.layout.item_category_spinner, R.id.tv_category_name, simOptions)
        simAdapter.setDropDownViewResource(R.layout.item_category_dropdown)
        spinnerSimultaneous.adapter = simAdapter
        spinnerSimultaneous.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (!bindingSwitches) {
                    settings.maxSimultaneousDownloads = position + 1
                }
            }
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

        // Storage Location & Move
        findViewById<MaterialButton>(R.id.btn_move_storage_location).setOnClickListener {
            showStorageMoveDialog()
        }
        findViewById<MaterialButton>(R.id.btn_open_file_browser).setOnClickListener {
            startActivity(StorageBrowserActivity.createIntent(this, isRedFilterActive))
        }

        // Minimum Free Storage Slider
        val sliderMinFree = findViewById<Slider>(R.id.slider_min_free_storage)
        sliderMinFree.value = settings.minFreeStorageMb.toFloat().coerceIn(500f, 10000f)
        updateMinFreeStorageLabel(sliderMinFree.value.toLong())

        sliderMinFree.addOnChangeListener { _, value, _ ->
            updateMinFreeStorageLabel(value.toLong())
            settings.minFreeStorageMb = value.toLong()
        }

        // Clean Temp & Cache Button
        findViewById<MaterialButton>(R.id.btn_clean_temp_cache).setOnClickListener {
            confirmCleanTempAndCache()
        }
    }

    private fun updateMinFreeStorageLabel(mb: Long) {
        val label = findViewById<TextView>(R.id.tv_min_free_storage_label)
        val gb = mb / 1024.0
        label.text = String.format(java.util.Locale.US, "Minimum Free Storage Reserve: %.1f GB (%d MB)", gb, mb)
    }

    private fun refreshSwitchesAndSpinners() {
        bindingSwitches = true

        findViewById<SwitchMaterial>(R.id.switch_wifi_only).isChecked = settings.downloadWifiOnly
        findViewById<SwitchMaterial>(R.id.switch_charging_only).isChecked = settings.downloadOnlyWhileCharging
        findViewById<SwitchMaterial>(R.id.switch_auto_resume).isChecked = settings.downloadAutoResume
        findViewById<SwitchMaterial>(R.id.switch_notifications).isChecked = settings.downloadNotifyFinished

        val simIndex = (settings.maxSimultaneousDownloads - 1).coerceIn(0, 2)
        findViewById<Spinner>(R.id.spinner_simultaneous_downloads).setSelection(simIndex)

        val selectedVol = settings.libraryVolumeId
        val locationText = if (selectedVol == LibraryVolume.PRIMARY_ID) {
            "Current Location: Internal Storage"
        } else {
            "Current Location: External Storage ($selectedVol)"
        }
        findViewById<TextView>(R.id.tv_current_storage_location).text = locationText

        bindingSwitches = false
    }

    private fun loadOverview() {
        lifecycleScope.launch {
            val overview = ArkStorageCalculator.getOverview(this@StorageSettingsActivity)

            val tvTotalUsage = findViewById<TextView>(R.id.tv_total_storage_usage)
            val tvDeviceStorage = findViewById<TextView>(R.id.tv_device_storage_info)

            tvTotalUsage.text = "ARK Storage Usage: ${ArkStorageCalculator.formatBytes(overview.totalArkBytes)}"
            tvDeviceStorage.text = "Device Storage: ${ArkStorageCalculator.formatBytes(overview.deviceAvailableBytes)} available of ${ArkStorageCalculator.formatBytes(overview.deviceTotalBytes)}"

            val container = findViewById<LinearLayout>(R.id.container_storage_categories)
            container.removeAllViews()

            val inflater = LayoutInflater.from(this@StorageSettingsActivity)
            for (summary in overview.summaries) {
                val row = inflater.inflate(R.layout.item_storage_category_overview_row, container, false)

                val tvName = row.findViewById<TextView>(R.id.tv_category_name)
                val tvCount = row.findViewById<TextView>(R.id.tv_category_item_count)
                val tvSize = row.findViewById<TextView>(R.id.tv_category_size)
                val ivIcon = row.findViewById<ImageView>(R.id.iv_category_icon)

                tvName.text = summary.category.displayName
                tvCount.text = "${summary.itemCount} items"
                tvSize.text = ArkStorageCalculator.formatBytes(summary.totalBytes)

                ivIcon.imageTintList = ColorStateList.valueOf(ContextCompat.getColor(this@StorageSettingsActivity, R.color.amber_accent))

                row.setOnClickListener {
                    startActivity(StorageCategoryDetailActivity.createIntent(this@StorageSettingsActivity, isRedFilterActive, summary.category))
                }

                container.addView(row)
            }
        }
    }

    private fun showStorageMoveDialog() {
        val removableVolumes = LibraryStorageManager.removableVolumes(this)
        val currentVol = settings.libraryVolumeId

        val targetOptions = mutableListOf<Pair<String, String>>() // id to label
        targetOptions.add(LibraryVolume.PRIMARY_ID to "Internal Phone Storage")
        removableVolumes.forEach { vol ->
            targetOptions.add(vol.id to vol.label)
        }

        if (targetOptions.size <= 1 && currentVol == LibraryVolume.PRIMARY_ID) {
            AlertDialog.Builder(this, R.style.ThemeOverlay_Ark_DisplayDialog)
                .setTitle("No External Storage Found")
                .setMessage("No external SD card or removable storage volume is currently connected to this device.")
                .setPositiveButton(android.R.string.ok, null)
                .show()
            return
        }

        val labels = targetOptions.map { it.second }.toTypedArray()
        AlertDialog.Builder(this, R.style.ThemeOverlay_Ark_DisplayDialog)
            .setTitle("Select Destination Storage Volume")
            .setItems(labels) { _, which ->
                val targetId = targetOptions[which].first
                if (targetId == currentVol) {
                    TopToast.makeText(this, "Content is already stored on this volume.", Toast.LENGTH_SHORT).show()
                } else {
                    initiateMovePreflight(targetId)
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun initiateMovePreflight(targetVolumeId: String) {
        lifecycleScope.launch {
            val preflight = StorageLocationMigrator.preflightMove(this@StorageSettingsActivity, targetVolumeId)

            if (!preflight.canProceed) {
                AlertDialog.Builder(this@StorageSettingsActivity, R.style.ThemeOverlay_Ark_DisplayDialog)
                    .setTitle("Cannot Move Content")
                    .setMessage(preflight.errorMessage ?: "Insufficient destination space.")
                    .setPositiveButton(android.R.string.ok, null)
                    .show()
                return@launch
            }

            val sizeStr = ArkStorageCalculator.formatBytes(preflight.totalBytesToTransfer)
            val message = "Move ARK content from ${preflight.sourceVolumeLabel} to ${preflight.destinationVolumeLabel}?\n\n" +
                "Transfer Size: $sizeStr (${preflight.fileCount} files)\n\n" +
                "The original files will be preserved until the move is completely verified."

            AlertDialog.Builder(this@StorageSettingsActivity, R.style.ThemeOverlay_Ark_DisplayDialog)
                .setTitle("Confirm Storage Move")
                .setMessage(message)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton("Start Move") { _, _ ->
                    executeMove(targetVolumeId)
                }
                .show()
        }
    }

    private fun executeMove(targetVolumeId: String) {
        val progressDialog = AlertDialog.Builder(this, R.style.ThemeOverlay_Ark_DisplayDialog)
            .setTitle("Moving Storage Content")
            .setMessage("Preparing transfer...")
            .setCancelable(false)
            .create()

        progressDialog.show()

        lifecycleScope.launch {
            val result = StorageLocationMigrator.executeMove(this@StorageSettingsActivity, targetVolumeId) { percent, msg ->
                lifecycleScope.launch(Dispatchers.Main) {
                    progressDialog.setMessage("$msg ($percent%)")
                }
            }

            progressDialog.dismiss()

            if (result.isSuccess) {
                TopToast.makeText(this@StorageSettingsActivity, "Storage move completed successfully!", Toast.LENGTH_LONG).show()
                refreshSwitchesAndSpinners()
                loadOverview()
            } else {
                val err = result.exceptionOrNull()?.message ?: "Move failed."
                AlertDialog.Builder(this@StorageSettingsActivity, R.style.ThemeOverlay_Ark_DisplayDialog)
                    .setTitle("Storage Move Failed")
                    .setMessage("The move could not be completed:\n\n$err\n\nYour original files remain completely intact.")
                    .setPositiveButton(android.R.string.ok, null)
                    .show()
            }
        }
    }

    private fun confirmCleanTempAndCache() {
        lifecycleScope.launch {
            val breakdown = withContext(Dispatchers.IO) {
                AiStorage.breakdown(this@StorageSettingsActivity)
            }

            val cacheSize = breakdown.cacheBytes + breakdown.partialBytes
            val formattedSize = ArkStorageCalculator.formatBytes(cacheSize)

            AlertDialog.Builder(this@StorageSettingsActivity, R.style.ThemeOverlay_Ark_DisplayDialog)
                .setTitle("Clean Temporary Files & Cache")
                .setMessage("This will remove $formattedSize of temporary downloads, partial files, and app cache.\n\nActive maps, AI models, documents, and archives will NOT be affected.")
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton("Clean Now") { _, _ ->
                    performTempClean()
                }
                .show()
        }
    }

    private fun performTempClean() {
        lifecycleScope.launch {
            var freed = 0L
            withContext(Dispatchers.IO) {
                freed += AiStorage.clearCaches(applicationContext)
            }

            val formattedFreed = ArkStorageCalculator.formatBytes(freed)
            TopToast.makeText(this@StorageSettingsActivity, "Cleaned temporary files ($formattedFreed freed).", Toast.LENGTH_SHORT).show()
            loadOverview()
        }
    }

    private fun applyThemeColors() {
        val accentColor = ContextCompat.getColor(this, R.color.amber_accent)
        val bgColor = ContextCompat.getColor(this, R.color.bg_dark)
        val cardBgColor = ContextCompat.getColor(this, R.color.card_bg)
        val cardStrokeColor = ContextCompat.getColor(this, R.color.card_stroke)

        findViewById<NestedScrollView>(R.id.root_storage_settings_scroll).setBackgroundColor(bgColor)
        findViewById<ImageButton>(R.id.btn_back).imageTintList = ColorStateList.valueOf(accentColor)
        findViewById<TextView>(R.id.tv_storage_header).setTextColor(accentColor)

        val cards = listOf(
            findViewById<MaterialCardView>(R.id.card_storage_overview),
            findViewById<MaterialCardView>(R.id.card_download_manager),
            findViewById<MaterialCardView>(R.id.card_download_preferences),
            findViewById<MaterialCardView>(R.id.card_storage_location),
            findViewById<MaterialCardView>(R.id.card_storage_protection),
        )
        for (card in cards) {
            card.setCardBackgroundColor(cardBgColor)
            card.strokeColor = cardStrokeColor
        }

        ScreenDisplay.apply(window, settings, isRedFilterActive, bgColor)
    }

    companion object {
        private const val EXTRA_RED_FILTER_ACTIVE = "extra_red_filter_active"

        fun createIntent(context: Context, isRedFilterActive: Boolean): Intent {
            return Intent(context, StorageSettingsActivity::class.java).apply {
                putExtra(EXTRA_RED_FILTER_ACTIVE, isRedFilterActive)
            }
        }
    }
}
