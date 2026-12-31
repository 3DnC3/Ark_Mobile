package com.example.arkmobile

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.os.Bundle
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toDrawable
import androidx.core.widget.NestedScrollView
import androidx.lifecycle.lifecycleScope
import com.example.arkmobile.ai.LiteRtChatCatalog
import com.example.arkmobile.ai.LiteRtModelRegistry
import com.example.arkmobile.ai.resource.DeviceCapabilityDetector
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.switchmaterial.SwitchMaterial
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

/**
 * Control panel for AI & Model Settings: installed models, vision companion,
 * memory behavior, library search, answer presets, storage cleanup and chat
 * history.
 */
class AiSettingsActivity : ArkActivity() {

    private lateinit var settings: SettingsManager
    private lateinit var localAiManager: LocalAiManager
    private lateinit var storageManager: LibraryStorageManager
    private var isRedFilterActive = false
    private var bindingControls = false

    private lateinit var container: LinearLayout
    private lateinit var modelsHolder: LinearLayout
    private lateinit var visionHolder: LinearLayout
    private lateinit var storageHolder: LinearLayout
    private lateinit var librarySearchSwitch: SwitchMaterial
    private lateinit var libraryModeSubtitle: TextView
    private lateinit var answerLengthSubtitle: TextView
    private lateinit var answerStyleSubtitle: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_ai_settings)
        settings = SettingsManager(this)
        localAiManager = LocalAiManager.shared(this)
        storageManager = LibraryStorageManager(this)
        isRedFilterActive = intent.getBooleanExtra(EXTRA_RED_FILTER_ACTIVE, settings.isRedFilterActive)

        setupHeader()
        buildSections()
        applyThemeColors()
        observeState()
        refreshDynamic()
    }

    override fun onResume() {
        super.onResume()
        refreshDynamic()
    }

    private fun setupHeader() {
        findViewById<View>(R.id.btn_back).setOnClickListener { finish() }
        container = findViewById(R.id.container_ai_settings)
    }

    private fun observeState() {
        lifecycleScope.launch {
            localAiManager.statuses.collect {
                if (!isDestroyed) refreshDynamic()
            }
        }
        lifecycleScope.launch {
            localAiManager.visionLoaded.collect {
                if (!isDestroyed) refreshDynamic()
            }
        }
        lifecycleScope.launch {
            localAiManager.switchMessage.collect { message ->
                if (!message.isNullOrBlank() && !isDestroyed) {
                    TopToast.makeText(this@AiSettingsActivity, message, Toast.LENGTH_LONG).show()
                    localAiManager.consumeSwitchMessage()
                }
            }
        }
        var wasRunning = ChatModelDownload.ui.value.running
        lifecycleScope.launch {
            ChatModelDownload.ui.collect { ui ->
                if (isDestroyed) return@collect
                val justFinished = wasRunning && ui.finished && !ui.running
                val justFailed = wasRunning && ui.failed && !ui.running
                wasRunning = ui.running
                if (justFinished) {
                    val name = LiteRtChatCatalog.byFileName(ui.fileName)?.displayName ?: ui.fileName
                    TopToast.makeText(
                        this@AiSettingsActivity,
                        getString(R.string.ai_model_download_complete, name),
                        Toast.LENGTH_LONG,
                    ).show()
                } else if (justFailed) {
                    TopToast.makeText(
                        this@AiSettingsActivity,
                        getString(R.string.ai_download_failed, ui.message),
                        Toast.LENGTH_LONG,
                    ).show()
                }
                refreshDynamic()
            }
        }
    }

    private fun buildSections() {
        // 1. Active model selection.
        val modelsColumn = addSection(R.string.ai_section_models, R.string.ai_section_models_desc)
        modelsHolder = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        modelsColumn.addView(modelsHolder)

        // 2. Image understanding / vision companion.
        val visionColumn = addSection(R.string.ai_section_vision, R.string.ai_section_vision_desc)
        visionHolder = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        visionColumn.addView(visionHolder)

        // 3. Model memory behavior.
        val memoryColumn = addSection(R.string.ai_section_memory, R.string.ai_section_memory_desc)
        addSwitchRow(
            memoryColumn,
            R.string.ai_memory_keep_title,
            R.string.ai_memory_keep_subtitle,
            settings.keepAiModelLoaded,
        ) { checked ->
            settings.keepAiModelLoaded = checked
            if (!checked) localAiManager.releaseIfIdle()
        }

        // 4. Library search behavior.
        val libraryColumn = addSection(R.string.ai_section_library, R.string.ai_section_library_desc)
        librarySearchSwitch = addSwitchRow(
            libraryColumn,
            R.string.ai_library_search_switch_title,
            R.string.ai_library_search_switch_subtitle,
            settings.aiLibrarySearchMode != AiLibrarySearchMode.MODEL_ONLY,
        ) { checked ->
            if (bindingControls) return@addSwitchRow
            settings.aiLibrarySearchMode = if (checked) {
                AiLibrarySearchMode.MODEL_AND_LIBRARY
            } else {
                AiLibrarySearchMode.MODEL_ONLY
            }
            updateLibraryModeText()
        }
        libraryModeSubtitle = addActionRow(
            libraryColumn,
            getString(R.string.ai_library_mode_title),
            "",
            getString(R.string.ai_settings_change),
        ) { showLibraryModeDialog() }
        updateLibraryModeText()
        addSwitchRow(
            libraryColumn,
            R.string.ai_library_citations_title,
            R.string.ai_library_citations_subtitle,
            settings.aiShowSourceCitations,
        ) { checked ->
            settings.aiShowSourceCitations = checked
        }

        // 5. Answer length and speed.
        val lengthColumn = addSection(R.string.ai_section_length, R.string.ai_section_length_desc)
        answerLengthSubtitle = addActionRow(
            lengthColumn,
            getString(R.string.ai_length_row_title),
            "",
            getString(R.string.ai_settings_change),
        ) { showAnswerLengthDialog() }
        updateAnswerLengthText()

        // 6. Answer style and safety.
        val styleColumn = addSection(R.string.ai_section_style, R.string.ai_section_style_desc)
        answerStyleSubtitle = addActionRow(
            styleColumn,
            getString(R.string.ai_style_row_title),
            "",
            getString(R.string.ai_settings_change),
        ) { showAnswerStyleDialog() }
        updateAnswerStyleText()
        addSwitchRow(
            styleColumn,
            R.string.ai_safety_title,
            R.string.ai_safety_subtitle,
            settings.aiSafetyCaution,
        ) { checked ->
            settings.aiSafetyCaution = checked
        }

        // 7. Storage and cleanup.
        val storageColumn = addSection(R.string.ai_section_storage, R.string.ai_section_storage_desc)
        storageHolder = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        storageColumn.addView(storageHolder)

        // 8. Chat history.
        val historyColumn = addSection(R.string.ai_section_history, R.string.ai_section_history_desc)
        addSwitchRow(
            historyColumn,
            R.string.ai_history_save_title,
            R.string.ai_history_save_subtitle,
            settings.saveChatHistory,
        ) { checked ->
            settings.saveChatHistory = checked
            if (!checked) {
                lifecycleScope.launch {
                    withContext(Dispatchers.IO) { AiStorage.clearChatHistory(applicationContext) }
                    if (!isDestroyed) {
                        TopToast.makeText(
                            this@AiSettingsActivity,
                            R.string.ai_history_disabled_cleared,
                            Toast.LENGTH_LONG,
                        ).show()
                    }
                }
            }
        }
        addActionRow(
            historyColumn,
            getString(R.string.ai_history_clear_title),
            getString(R.string.ai_history_clear_subtitle),
            getString(R.string.ai_history_clear_action),
        ) { confirmClearHistory() }

        // 9. Automated Local AI Survival Benchmark & Diagnostics.
        val benchmarkColumn = addSection(R.string.ai_section_benchmark, R.string.ai_section_benchmark_desc)
        addActionRow(
            benchmarkColumn,
            getString(R.string.ai_benchmark_row_title),
            getString(R.string.ai_benchmark_row_desc),
            getString(R.string.ai_benchmark_run_action),
        ) {
            startActivity(com.example.arkmobile.benchmark.AiBenchmarkActivity.createIntent(this))
        }
    }

    private fun refreshDynamic() {
        if (!::modelsHolder.isInitialized) return
        renderModels()
        renderVision()
        renderStorage()
    }

    // ---------------------------------------------------------------- Models

    private fun currentLoadedName(): String? {
        val status = localAiManager.getModelStatus()
        return (status as? AiModelStatus.Ready)?.takeIf { it.isLoaded }?.modelFile?.name
    }

    private fun currentActiveModelName(): String? =
        currentLoadedName() ?: localAiManager.selectedModelFileName.takeIf { it.isNotBlank() }

    private fun renderModels() {
        modelsHolder.removeAllViews()
        val snapshot = DeviceCapabilityDetector.snapshot(this)
        val recommended = LiteRtChatCatalog.bestFit(snapshot.totalRamBytes)
        val status = localAiManager.getModelStatus()
        val loadedName = (status as? AiModelStatus.Ready)?.takeIf { it.isLoaded }?.modelFile?.name
        val loadingName = if (status is AiModelStatus.Loading) {
            localAiManager.selectedModelFileName.takeIf { it.isNotBlank() }
        } else {
            null
        }
        val download = ChatModelDownload.ui.value
        val models = LiteRtChatCatalog.primaryModels()
        for (model in models) {
            if (modelsHolder.childCount > 0) modelsHolder.addView(divider())
            modelsHolder.addView(
                buildModelRow(model, recommended, loadedName, loadingName, download),
            )
        }
    }

    private fun buildModelRow(
        model: LiteRtChatCatalog.Model,
        recommended: LiteRtChatCatalog.Model,
        loadedName: String?,
        loadingName: String?,
        download: ChatModelDownload.Ui,
    ): View {
        val green = color(R.color.field_green)
        val amber = color(R.color.amber_accent)
        val red = color(R.color.red_accent)
        val verified = LiteRtModelRegistry.isVerified(storageManager.modelsDir, model)
        val partialFile = File(storageManager.modelsDir, "${model.fileName}.partial")
        val hasPartial = partialFile.isFile && partialFile.length() > 0L
        val thisDownload = download.fileName == model.fileName
        val downloading = thisDownload && download.running
        val failed = thisDownload && download.failed && !verified
        val loaded = loadedName == model.fileName
        val loading = loadingName == model.fileName

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(10), 0, dp(10))
        }
        val title = buildString {
            append(model.displayName)
            if (model.id == recommended.id) {
                append("  ")
                append(getString(R.string.model_badge_recommended))
            }
        }
        row.addView(TextView(this).apply {
            text = title
            setTextColor(color(R.color.text_primary))
            textSize = 15f
            setTypeface(typeface, Typeface.BOLD)
        })

        val stateText = when {
            loaded -> getString(R.string.model_badge_loaded)
            loading -> getString(R.string.ai_status_loading)
            downloading -> downloadProgressLabel(download)
            failed -> getString(R.string.ai_model_download_failed)
            verified -> getString(R.string.ai_model_installed)
            hasPartial -> getString(
                R.string.ai_model_partial,
                AiStorage.formatBytes(partialFile.length()),
            )
            else -> getString(R.string.ai_model_not_installed)
        }
        val meta = buildString {
            append(LiteRtChatCatalog.sizeLabel(model.exactBytes))
            append(" | ")
            append(getString(if (model.acceptsImages) R.string.model_meta_images else R.string.model_meta_text))
            append(" | ")
            append(stateText)
            if (model.experimental) {
                append(" | ")
                append(getString(R.string.model_meta_experimental))
            }
        }
        row.addView(TextView(this).apply {
            text = meta
            setTextColor(color(R.color.text_secondary))
            textSize = 12f
            setPadding(0, dp(2), 0, 0)
        })

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, 0)
        }
        val primaryLabel: String
        val primaryColor: Int
        var primaryClick: (() -> Unit)? = null
        when {
            loaded -> {
                primaryLabel = getString(R.string.model_badge_loaded)
                primaryColor = green
            }
            loading -> {
                primaryLabel = getString(R.string.ai_status_loading)
                primaryColor = amber
            }
            downloading -> {
                primaryLabel = downloadProgressLabel(download)
                primaryColor = amber
            }
            failed -> {
                primaryLabel = getString(R.string.model_action_retry)
                primaryColor = red
                primaryClick = { confirmDownload(model) }
            }
            verified -> {
                primaryLabel = getString(R.string.model_action_load)
                primaryColor = amber
                primaryClick = { confirmLoad(model) }
            }
            hasPartial -> {
                primaryLabel = getString(R.string.model_action_resume)
                primaryColor = amber
                primaryClick = { confirmDownload(model) }
            }
            else -> {
                primaryLabel = getString(R.string.model_action_download)
                primaryColor = amber
                primaryClick = { confirmDownload(model) }
            }
        }
        if (downloading) {
            actions.addView(ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100
                progress = download.percent
                progressTintList = ColorStateList.valueOf(amber)
                layoutParams = LinearLayout.LayoutParams(dp(64), dp(6))
            })
        }
        actions.addView(actionText(primaryLabel, primaryColor, primaryClick))
        if (!downloading && (verified || hasPartial)) {
            actions.addView(actionText(getString(R.string.ai_model_delete), red) {
                confirmDeleteChatModel(model)
            })
        }
        row.addView(actions)
        return row
    }

    private fun downloadProgressLabel(download: ChatModelDownload.Ui): String = when {
        download.message == ChatModelDownload.CHECKING_MESSAGE -> download.message
        download.totalBytes > 0L -> "${download.percent}%"
        else -> getString(R.string.ai_download_connecting)
    }

    private fun confirmLoad(model: LiteRtChatCatalog.Model) {
        val status = localAiManager.getModelStatus()
        if (status is AiModelStatus.Ready && status.isLoaded &&
            status.modelFile.name == model.fileName
        ) return
        if (status is AiModelStatus.Loading &&
            localAiManager.selectedModelFileName == model.fileName
        ) return
        val snapshot = DeviceCapabilityDetector.snapshot(this)
        val block = LiteRtChatCatalog.blockReason(model, snapshot.availableRamBytes, snapshot.lowMemory)
        if (block != null) {
            showMessageDialog(block)
            return
        }
        val current = (status as? AiModelStatus.Ready)
            ?.takeIf { it.isLoaded }
            ?.modelFile
            ?.name
            ?.let { name -> LiteRtChatCatalog.byFileName(name)?.displayName ?: name }
        val base = if (current != null) {
            getString(R.string.model_load_confirm, model.displayName, current)
        } else {
            getString(R.string.model_load_confirm_none, model.displayName)
        }
        val warning = LiteRtChatCatalog.memoryWarning(
            model,
            snapshot.availableRamBytes,
            snapshot.lowMemory,
        )
        val message = if (warning.isNullOrBlank()) base else "$base\n\n$warning"
        confirmDialog(message, R.string.model_action_load) {
            localAiManager.switchModel(model.fileName)
            TopToast.makeText(
                this,
                getString(R.string.ai_model_loading_toast, model.displayName),
                Toast.LENGTH_LONG,
            ).show()
            refreshDynamic()
        }
    }

    private fun confirmDownload(model: LiteRtChatCatalog.Model) {
        if (ChatModelDownload.isRunning() && ChatModelDownload.ui.value.fileName != model.fileName) {
            TopToast.makeText(this, R.string.model_download_busy, Toast.LENGTH_LONG).show()
            return
        }
        confirmDialog(
            getString(
                R.string.model_download_confirm,
                model.displayName,
                LiteRtChatCatalog.sizeLabel(model.exactBytes),
            ),
            R.string.model_action_download,
        ) {
            startDownload(model)
        }
    }

    private fun startDownload(model: LiteRtChatCatalog.Model) {
        val started = ChatModelDownload.start(applicationContext, model)
        if (!started) {
            val ui = ChatModelDownload.ui.value
            val message = if (ui.failed && ui.message.isNotBlank()) {
                getString(R.string.ai_download_failed, ui.message)
            } else {
                getString(R.string.model_download_busy)
            }
            TopToast.makeText(this, message, Toast.LENGTH_LONG).show()
        }
        refreshDynamic()
    }

    private fun confirmDeleteChatModel(model: LiteRtChatCatalog.Model) {
        val download = ChatModelDownload.ui.value
        if (download.running && download.fileName == model.fileName) {
            TopToast.makeText(this, R.string.ai_model_download_wait, Toast.LENGTH_LONG).show()
            return
        }
        confirmDialog(
            getString(R.string.ai_model_delete_confirm, model.displayName),
            R.string.ai_model_delete,
        ) {
            localAiManager.deleteChatModel(model.fileName) { deleted ->
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    refreshDynamic()
                    val message = if (deleted) {
                        getString(R.string.ai_model_deleted, model.displayName)
                    } else {
                        getString(R.string.ai_model_delete_failed)
                    }
                    TopToast.makeText(this, message, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    // ---------------------------------------------------------------- Vision

    private fun renderVision() {
        visionHolder.removeAllViews()
        val model = LiteRtChatCatalog.visionModel()
        val verified = LiteRtModelRegistry.isVerified(storageManager.modelsDir, model)
        val partialFile = File(storageManager.modelsDir, "${model.fileName}.partial")
        val partialBytes = if (partialFile.isFile) partialFile.length() else 0L
        val hasPartial = partialBytes > 0L
        val download = ChatModelDownload.ui.value
        val thisDownload = download.fileName == model.fileName
        val downloading = thisDownload && download.running
        val failed = thisDownload && download.failed && !verified
        val loaded = localAiManager.visionLoaded.value

        addSwitchRow(
            visionHolder,
            R.string.ai_vision_enable_title,
            R.string.ai_vision_enable_subtitle,
            settings.visionEnabled,
        ) { checked ->
            onVisionToggled(checked)
        }

        visionHolder.addView(divider())
        val statusRow = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(10), 0, dp(6))
        }
        statusRow.addView(TextView(this).apply {
            text = getString(R.string.ai_vision_model_title)
            setTextColor(color(R.color.text_primary))
            textSize = 15f
            setTypeface(typeface, Typeface.BOLD)
        })
        val stateText = when {
            loaded -> getString(R.string.vision_state_loaded)
            downloading -> downloadProgressLabel(download)
            failed -> getString(R.string.vision_state_error)
            verified && settings.visionEnabled -> getString(R.string.vision_state_ready)
            verified -> getString(R.string.vision_state_downloaded)
            hasPartial -> getString(R.string.ai_model_partial, AiStorage.formatBytes(partialBytes))
            else -> getString(R.string.vision_state_not_downloaded)
        }
        statusRow.addView(TextView(this).apply {
            text = getString(
                R.string.ai_vision_model_cost,
                LiteRtChatCatalog.sizeLabel(model.exactBytes),
                stateText,
            )
            setTextColor(color(R.color.text_secondary))
            textSize = 12f
            setPadding(0, dp(2), 0, 0)
        })
        visionHolder.addView(statusRow)

        if (!verified && !downloading) {
            val label = when {
                failed -> getString(R.string.model_action_retry)
                hasPartial -> getString(R.string.model_action_resume)
                else -> getString(R.string.ai_vision_download_button)
            }
            visionHolder.addView(makeButton(label) { confirmDownload(model) })
        }
        if ((verified || hasPartial) && !downloading) {
            visionHolder.addView(makeButton(getString(R.string.ai_model_delete)) {
                confirmDeleteVision()
            })
        }
        visionHolder.addView(makeButton(getString(R.string.ai_vision_details_button)) {
            showVisionDetails(model)
        })
    }

    private fun onVisionToggled(checked: Boolean) {
        if (!checked) {
            settings.visionEnabled = false
            TopToast.makeText(this, R.string.vision_disabled_toast, Toast.LENGTH_LONG).show()
            renderVision()
            return
        }
        val model = LiteRtChatCatalog.visionModel()
        val verified = LiteRtModelRegistry.isVerified(storageManager.modelsDir, model)
        val download = ChatModelDownload.ui.value
        if (download.running && download.fileName != model.fileName) {
            TopToast.makeText(this, R.string.model_download_busy, Toast.LENGTH_LONG).show()
            renderVision()
            return
        }
        if (!verified) {
            confirmDialog(getString(R.string.vision_offer_message), R.string.vision_offer_download) {
                settings.visionEnabled = true
                settings.visionOfferAnswered = true
                settings.visionOfferPending = false
                startDownload(model)
                renderVision()
            }
            renderVision()
            return
        }
        val snapshot = DeviceCapabilityDetector.snapshot(this)
        val experimental = LiteRtChatCatalog.visionCompatibility(snapshot.totalRamBytes) ==
            LiteRtChatCatalog.VisionCompatibility.EXPERIMENTAL
        if (experimental) {
            confirmDialog(
                getString(R.string.vision_experimental_warning),
                R.string.vision_action_enable,
            ) {
                settings.visionEnabled = true
                TopToast.makeText(this, R.string.vision_enabled_toast, Toast.LENGTH_LONG).show()
                renderVision()
            }
            renderVision()
            return
        }
        settings.visionEnabled = true
        TopToast.makeText(this, R.string.vision_enabled_toast, Toast.LENGTH_LONG).show()
        renderVision()
    }

    private fun confirmDeleteVision() {
        val model = LiteRtChatCatalog.visionModel()
        if (localAiManager.visionLoaded.value) {
            TopToast.makeText(this, R.string.vision_busy_delete, Toast.LENGTH_LONG).show()
            return
        }
        confirmDialog(getString(R.string.vision_delete_confirm), R.string.vision_action_delete) {
            settings.visionEnabled = false
            localAiManager.deleteVisionModel { deleted ->
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    refreshDynamic()
                    TopToast.makeText(
                        this,
                        if (deleted) R.string.vision_deleted else R.string.ai_model_delete_failed,
                        Toast.LENGTH_LONG,
                    ).show()
                }
            }
        }
    }

    private fun showVisionDetails(model: LiteRtChatCatalog.Model) {
        val file = File(storageManager.modelsDir, model.fileName)
        val message = getString(
            R.string.ai_vision_details_message,
            model.displayName,
            LiteRtChatCatalog.sizeLabel(model.exactBytes),
            file.absolutePath,
        )
        infoDialog(R.string.ai_vision_details_title, message)
    }

    // --------------------------------------------------------------- Storage

    private fun renderStorage() {
        storageHolder.removeAllViews()
        val b = AiStorage.breakdown(this, currentActiveModelName())
        val rows = listOf(
            getString(R.string.ai_storage_total, AiStorage.formatBytes(b.totalBytes)) to true,
            getString(R.string.ai_storage_chat_models, AiStorage.formatBytes(b.chatModelBytes)) to false,
            getString(R.string.ai_storage_vision, AiStorage.formatBytes(b.visionModelBytes)) to false,
            getString(R.string.ai_storage_partial, AiStorage.formatBytes(b.partialBytes)) to false,
            getString(R.string.ai_storage_cache, AiStorage.formatBytes(b.cacheBytes)) to false,
            getString(R.string.ai_storage_unused, AiStorage.formatBytes(b.unusedModelBytes)) to false,
        )
        for ((text, primary) in rows) {
            storageHolder.addView(TextView(this).apply {
                this.text = text
                setTextColor(color(if (primary) R.color.text_primary else R.color.text_secondary))
                textSize = if (primary) 15f else 13f
                setPadding(0, dp(4), 0, dp(4))
            })
        }
        storageHolder.addView(makeButton(getString(R.string.ai_storage_delete_unused)) {
            confirmDeleteUnused()
        })
        storageHolder.addView(makeButton(getString(R.string.ai_storage_clear_cache)) {
            confirmClearCache()
        })
    }

    private fun confirmDeleteUnused() {
        val activeName = currentActiveModelName()
        val b = AiStorage.breakdown(this, activeName)
        if (b.unusedModelBytes <= 0L) {
            TopToast.makeText(this, R.string.ai_storage_nothing_to_delete, Toast.LENGTH_LONG).show()
            return
        }
        confirmDialog(
            getString(
                R.string.ai_storage_delete_unused_confirm,
                AiStorage.formatBytes(b.unusedModelBytes),
            ),
            R.string.ai_storage_delete_unused,
        ) {
            val downloading = ChatModelDownload.ui.value.takeIf { it.running }?.fileName
            lifecycleScope.launch {
                val freed = withContext(Dispatchers.IO) {
                    AiStorage.cleanupUnusedModels(applicationContext, activeName, downloading)
                }
                if (isDestroyed) return@launch
                val message = if (freed > 0L) {
                    getString(R.string.ai_storage_freed, AiStorage.formatBytes(freed))
                } else {
                    getString(R.string.ai_storage_nothing_to_delete)
                }
                TopToast.makeText(this@AiSettingsActivity, message, Toast.LENGTH_LONG).show()
                refreshDynamic()
            }
        }
    }

    private fun confirmClearCache() {
        confirmDialog(
            getString(R.string.ai_storage_clear_cache_confirm),
            R.string.ai_storage_clear_cache,
        ) {
            lifecycleScope.launch {
                val freed = withContext(Dispatchers.IO) {
                    AiStorage.clearCaches(applicationContext)
                }
                if (isDestroyed) return@launch
                TopToast.makeText(
                    this@AiSettingsActivity,
                    getString(R.string.ai_storage_cache_cleared, AiStorage.formatBytes(freed)),
                    Toast.LENGTH_LONG,
                ).show()
                refreshDynamic()
            }
        }
    }

    // --------------------------------------------------------------- History

    private fun confirmClearHistory() {
        confirmDialog(
            getString(R.string.ai_history_clear_confirm),
            R.string.ai_history_clear_action,
        ) {
            lifecycleScope.launch {
                val cleared = withContext(Dispatchers.IO) {
                    AiStorage.clearChatHistory(applicationContext)
                }
                if (isDestroyed) return@launch
                TopToast.makeText(
                    this@AiSettingsActivity,
                    if (cleared) R.string.ai_history_cleared else R.string.ai_history_nothing,
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }

    // --------------------------------------------------------------- Choices

    private fun updateLibraryModeText() {
        if (!::libraryModeSubtitle.isInitialized) return
        val mode = settings.aiLibrarySearchMode
        libraryModeSubtitle.text = getString(libraryModeTitle(mode)) +
            " - " + getString(libraryModeDescription(mode))
        if (::librarySearchSwitch.isInitialized) {
            bindingControls = true
            librarySearchSwitch.isChecked = mode != AiLibrarySearchMode.MODEL_ONLY
            bindingControls = false
        }
    }

    private fun libraryModeTitle(mode: AiLibrarySearchMode): Int = when (mode) {
        AiLibrarySearchMode.MODEL_AND_LIBRARY -> R.string.ai_library_mode_and_library
        AiLibrarySearchMode.MODEL_ONLY -> R.string.ai_library_mode_model_only
        AiLibrarySearchMode.LIBRARY_FIRST -> R.string.ai_library_mode_library_first
    }

    private fun libraryModeDescription(mode: AiLibrarySearchMode): Int = when (mode) {
        AiLibrarySearchMode.MODEL_AND_LIBRARY -> R.string.ai_library_mode_and_library_desc
        AiLibrarySearchMode.MODEL_ONLY -> R.string.ai_library_mode_model_only_desc
        AiLibrarySearchMode.LIBRARY_FIRST -> R.string.ai_library_mode_library_first_desc
    }

    private fun showLibraryModeDialog() {
        val modes = AiLibrarySearchMode.entries.toList()
        val items = modes.map { mode ->
            "${getString(libraryModeTitle(mode))}: ${getString(libraryModeDescription(mode))}"
        }.toTypedArray()
        val checked = modes.indexOf(settings.aiLibrarySearchMode).coerceAtLeast(0)
        choiceDialog(getString(R.string.ai_library_mode_title), items, checked) { which ->
            settings.aiLibrarySearchMode = modes[which]
            updateLibraryModeText()
        }
    }

    private fun updateAnswerLengthText() {
        if (!::answerLengthSubtitle.isInitialized) return
        val length = settings.aiAnswerLength
        answerLengthSubtitle.text = getString(answerLengthTitle(length)) +
            " - " + getString(answerLengthDescription(length))
    }

    private fun answerLengthTitle(length: AiAnswerLength): Int = when (length) {
        AiAnswerLength.CONCISE -> R.string.ai_length_concise
        AiAnswerLength.BALANCED -> R.string.ai_length_balanced
        AiAnswerLength.DETAILED -> R.string.ai_length_detailed
    }

    private fun answerLengthDescription(length: AiAnswerLength): Int = when (length) {
        AiAnswerLength.CONCISE -> R.string.ai_length_concise_desc
        AiAnswerLength.BALANCED -> R.string.ai_length_balanced_desc
        AiAnswerLength.DETAILED -> R.string.ai_length_detailed_desc
    }

    private fun showAnswerLengthDialog() {
        val lengths = AiAnswerLength.entries.toList()
        val items = lengths.map { length ->
            "${getString(answerLengthTitle(length))}: ${getString(answerLengthDescription(length))}"
        }.toTypedArray()
        val checked = lengths.indexOf(settings.aiAnswerLength).coerceAtLeast(0)
        choiceDialog(getString(R.string.ai_length_row_title), items, checked) { which ->
            settings.aiAnswerLength = lengths[which]
            updateAnswerLengthText()
        }
    }

    private fun updateAnswerStyleText() {
        if (!::answerStyleSubtitle.isInitialized) return
        val style = settings.aiAnswerStyle
        answerStyleSubtitle.text = getString(answerStyleTitle(style)) +
            " - " + getString(answerStyleDescription(style))
    }

    private fun answerStyleTitle(style: AiAnswerStyle): Int = when (style) {
        AiAnswerStyle.STRICT -> R.string.ai_style_strict
        AiAnswerStyle.CREATIVE -> R.string.ai_style_creative
    }

    private fun answerStyleDescription(style: AiAnswerStyle): Int = when (style) {
        AiAnswerStyle.STRICT -> R.string.ai_style_strict_desc
        AiAnswerStyle.CREATIVE -> R.string.ai_style_creative_desc
    }

    private fun showAnswerStyleDialog() {
        val styles = AiAnswerStyle.entries.toList()
        val items = styles.map { style ->
            "${getString(answerStyleTitle(style))}: ${getString(answerStyleDescription(style))}"
        }.toTypedArray()
        val checked = styles.indexOf(settings.aiAnswerStyle).coerceAtLeast(0)
        choiceDialog(getString(R.string.ai_style_row_title), items, checked) { which ->
            settings.aiAnswerStyle = styles[which]
            updateAnswerStyleText()
        }
    }

    // ------------------------------------------------------------------- UI

    private fun color(resId: Int): Int = ContextCompat.getColor(this, resId)

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

    private fun addSection(titleRes: Int, descriptionRes: Int): LinearLayout {
        val card = MaterialCardView(this).apply {
            radius = dp(14).toFloat()
            setCardBackgroundColor(color(R.color.card_bg))
            strokeColor = color(R.color.card_stroke)
            strokeWidth = dp(1)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                setMargins(dp(16), dp(8), dp(16), dp(8))
            }
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(12))
        }
        column.addView(TextView(this).apply {
            text = getString(titleRes)
            setTextColor(color(R.color.amber_accent))
            textSize = 16f
            setTypeface(typeface, Typeface.BOLD)
        })
        column.addView(TextView(this).apply {
            text = getString(descriptionRes)
            setTextColor(color(R.color.text_secondary))
            textSize = 12f
            setPadding(0, dp(4), 0, dp(4))
        })
        card.addView(column)
        container.addView(card)
        return column
    }

    private fun addSwitchRow(
        parent: LinearLayout,
        titleRes: Int,
        subtitleRes: Int,
        checked: Boolean,
        onChange: (Boolean) -> Unit,
    ): SwitchMaterial {
        if (parent.childCount > 0) parent.addView(divider())
        val row = layoutInflater.inflate(R.layout.item_privacy_radio, parent, false)
        val title = row.findViewById<TextView>(R.id.tv_radio_title)
        title.text = getString(titleRes)
        row.findViewById<TextView>(R.id.tv_radio_subtitle).text = getString(subtitleRes)
        val switch = row.findViewById<SwitchMaterial>(R.id.switch_radio)
        switch.id = View.generateViewId()
        switch.isUseMaterialThemeColors = false
        switch.thumbTintList = ContextCompat.getColorStateList(this, R.color.ark_switch_thumb)
        switch.trackTintList = ContextCompat.getColorStateList(this, R.color.ark_switch_track)
        switch.contentDescription = getString(titleRes)
        switch.isChecked = checked
        switch.setOnCheckedChangeListener { _, isChecked -> onChange(isChecked) }
        row.setOnClickListener { switch.toggle() }
        parent.addView(row)
        return switch
    }

    private fun addActionRow(
        parent: LinearLayout,
        title: CharSequence,
        subtitle: CharSequence,
        actionLabel: CharSequence,
        onClick: () -> Unit,
    ): TextView {
        if (parent.childCount > 0) parent.addView(divider())
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(0, dp(12), 0, dp(12))
            isClickable = true
            isFocusable = true
            background = selectableBackground()
            setOnClickListener { onClick() }
        }
        val textColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        textColumn.addView(TextView(this).apply {
            text = title
            setTextColor(color(R.color.text_primary))
            textSize = 15f
            setTypeface(typeface, Typeface.BOLD)
        })
        val subtitleView = TextView(this).apply {
            text = subtitle
            setTextColor(color(R.color.text_secondary))
            textSize = 12f
            setPadding(0, dp(2), 0, 0)
        }
        textColumn.addView(subtitleView)
        row.addView(textColumn)
        row.addView(TextView(this).apply {
            text = actionLabel
            setTextColor(color(R.color.amber_accent))
            textSize = 12f
            setTypeface(typeface, Typeface.BOLD)
            setPadding(dp(10), dp(6), 0, dp(6))
            setOnClickListener { onClick() }
        })
        parent.addView(row)
        return subtitleView
    }

    private fun actionText(
        label: CharSequence,
        textColor: Int,
        onClick: (() -> Unit)?,
    ): TextView = TextView(this).apply {
        text = label
        setTextColor(textColor)
        textSize = 12f
        setTypeface(typeface, Typeface.BOLD)
        setPadding(dp(8), dp(6), dp(8), dp(6))
        if (onClick != null) {
            background = selectableBackground()
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }
    }

    private fun makeButton(label: CharSequence, onClick: () -> Unit): MaterialButton =
        MaterialButton(this).apply {
            text = label
            isAllCaps = false
            textSize = 13f
            cornerRadius = dp(10)
            setTextColor(color(R.color.amber_accent))
            strokeColor = ColorStateList.valueOf(color(R.color.amber_accent))
            strokeWidth = dp(1)
            backgroundTintList = ColorStateList.valueOf(color(R.color.card_bg))
            minimumHeight = dp(40)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dp(8)
            }
            setOnClickListener { onClick() }
        }

    private fun selectableBackground(): android.graphics.drawable.Drawable? {
        val value = TypedValue()
        if (!theme.resolveAttribute(android.R.attr.selectableItemBackground, value, true)) return null
        return ContextCompat.getDrawable(this, value.resourceId)
    }

    private fun divider(): View = View(this).apply {
        setBackgroundColor(color(R.color.card_stroke))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(1),
        )
    }

    private fun paintDialog(dialog: AlertDialog) {
        val bg = color(R.color.bg_dark)
        val ink = color(R.color.text_primary)
        dialog.window?.setBackgroundDrawable(bg.toDrawable())
        dialog.findViewById<TextView>(android.R.id.message)?.setTextColor(ink)
        dialog.findViewById<TextView>(androidx.appcompat.R.id.alertTitle)?.setTextColor(ink)
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(ink)
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE)?.setTextColor(ink)
        dialog.listView?.setBackgroundColor(bg)
    }

    private fun confirmDialog(message: CharSequence, positiveTextRes: Int, onPositive: () -> Unit) {
        val dialog = AlertDialog.Builder(this, R.style.ThemeOverlay_Ark_DisplayDialog)
            .setMessage(message)
            .setPositiveButton(positiveTextRes) { _, _ -> onPositive() }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener { paintDialog(dialog) }
        dialog.show()
    }

    private fun infoDialog(titleRes: Int, message: CharSequence) {
        val dialog = AlertDialog.Builder(this, R.style.ThemeOverlay_Ark_DisplayDialog)
            .setTitle(titleRes)
            .setMessage(message)
            .setPositiveButton(android.R.string.ok, null)
            .create()
        dialog.setOnShowListener { paintDialog(dialog) }
        dialog.show()
    }

    private fun showMessageDialog(message: CharSequence) {
        infoDialog(R.string.setting_ai_title, message)
    }

    private fun choiceDialog(
        title: CharSequence,
        items: Array<String>,
        checked: Int,
        onPick: (Int) -> Unit,
    ) {
        val dialog = AlertDialog.Builder(this, R.style.ThemeOverlay_Ark_DisplayDialog)
            .setTitle(title)
            .setSingleChoiceItems(items, checked) { d, which ->
                d.dismiss()
                onPick(which)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener { paintDialog(dialog) }
        dialog.show()
    }

    private fun applyThemeColors() {
        val bg = color(R.color.bg_dark)
        val accent = color(R.color.amber_accent)
        findViewById<NestedScrollView>(R.id.root_ai_settings).setBackgroundColor(bg)
        findViewById<android.widget.ImageButton>(R.id.btn_back).imageTintList =
            ColorStateList.valueOf(accent)
        findViewById<TextView>(R.id.tv_ai_settings_header).setTextColor(accent)
        ScreenDisplay.apply(window, settings, isRedFilterActive, bg)
    }

    companion object {
        private const val EXTRA_RED_FILTER_ACTIVE = "extra_red_filter_active"

        fun createIntent(context: Context, isRedFilterActive: Boolean): Intent =
            Intent(context, AiSettingsActivity::class.java).apply {
                putExtra(EXTRA_RED_FILTER_ACTIVE, isRedFilterActive)
            }
    }
}
