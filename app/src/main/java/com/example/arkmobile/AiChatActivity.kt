package com.example.arkmobile

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Bitmap
import androidx.core.graphics.drawable.toDrawable
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.PopupMenu
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.arkmobile.library.ZimReference
import com.example.arkmobile.library.ZimText
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

class AiChatActivity : AppCompatActivity() {

    private lateinit var localAiManager: LocalAiManager
    private lateinit var storageManager: LibraryStorageManager
    private var isRedFilterActive = false
    private var generating = false
    private var zimExcerpt: String? = null
    private var zimSource: String? = null
    private var zimExcerptUsed = false
    private var identifyMode = false
    private var isModelCardExpanded = false

    private val messages = mutableListOf<ChatMessage>()
    private lateinit var chatAdapter: ChatAdapter

    private val cameraPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) launchIdentifyCamera() else showPhotoMissing()
    }

    private val identifyCameraLauncher = registerForActivityResult(
        IdentifyPreviewContract(),
    ) { bitmap ->
        if (bitmap == null) {
            showPhotoMissing()
            return@registerForActivityResult
        }
        lifecycleScope.launch {
            val path = withContext(Dispatchers.IO) { saveIdentifyBitmap(bitmap) }
            if (isDestroyed) return@launch
            if (path == null) showPhotoMissing() else sendIdentification(path)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_ai_chat)

        localAiManager = LocalAiManager(this)
        storageManager = LibraryStorageManager(this)
        isRedFilterActive = intent.getBooleanExtra(EXTRA_RED_FILTER_ACTIVE, false)
        zimExcerpt = intent.getStringExtra(EXTRA_ZIM_EXCERPT)?.takeIf { it.isNotBlank() }
        zimSource = intent.getStringExtra(EXTRA_ZIM_SOURCE)?.takeIf { it.isNotBlank() }
        identifyMode = ((savedInstanceState?.getBoolean(STATE_IDENTIFY_MODE) == true) ||
            intent.getBooleanExtra(EXTRA_IDENTIFY_MODE, false) ||
            (!intent.getStringExtra(EXTRA_IDENTIFY_PHOTO).isNullOrBlank()))
        isModelCardExpanded = savedInstanceState?.getBoolean(STATE_MODEL_CARD_EXPANDED) == true

        setupUI()
        lifecycleScope.launch {
            localAiManager.statuses.collect { status ->
                if (!isDestroyed) showModelStatus(status)
            }
        }
        if (!identifyMode) localAiManager.start()
        applyThemeColors()
        if (savedInstanceState == null) {
            val photoPath = intent.getStringExtra(EXTRA_IDENTIFY_PHOTO)
            if (!photoPath.isNullOrBlank()) {
                sendIdentification(photoPath)
            } else if (identifyMode) {
                launchIdentifyCamera()
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_IDENTIFY_MODE, identifyMode)
        outState.putBoolean(STATE_MODEL_CARD_EXPANDED, isModelCardExpanded)
    }

    private fun setupUI() {
        val btnBack = findViewById<ImageButton>(R.id.btn_back)
        btnBack.setOnClickListener { finish() }

        val layoutHeaderTitle = findViewById<View>(R.id.layout_header_title)
        val btnAiMenu = findViewById<ImageButton>(R.id.btn_ai_menu)
        val tvHeader = findViewById<TextView>(R.id.tv_chat_header)
        tvHeader.text = getString(if (identifyMode) R.string.menu_identify else R.string.menu_ai_chat)

        val menuClickListener = View.OnClickListener { showAiDropdownMenu(it) }
        layoutHeaderTitle?.setOnClickListener(menuClickListener)
        btnAiMenu?.setOnClickListener(menuClickListener)

        val layoutCardHeader = findViewById<View>(R.id.layout_card_header)
        layoutCardHeader?.setOnClickListener {
            toggleModelCardExpansion()
        }
        if (isModelCardExpanded && !identifyMode) {
            findViewById<View>(R.id.layout_model_download)?.visibility = View.VISIBLE
            findViewById<ImageView>(R.id.iv_toggle_model_card)?.rotation = 180f
        }

        val recyclerView = findViewById<RecyclerView>(R.id.rv_chat_messages)
        chatAdapter = ChatAdapter(messages)
        recyclerView.layoutManager = LinearLayoutManager(this).apply {
            stackFromEnd = true
        }
        // No item animations: change animations on every streamed token made
        // the growing bubble flicker/jump instead of expanding smoothly.
        recyclerView.itemAnimator = null
        recyclerView.adapter = chatAdapter

        val etInput = findViewById<EditText>(R.id.et_prompt_input)
        val btnSend = findViewById<MaterialButton>(R.id.btn_send_prompt)
        val btnCamera = findViewById<MaterialButton>(R.id.btn_identify_camera)
        btnCamera.visibility = if (identifyMode) View.VISIBLE else View.GONE
        btnCamera.setOnClickListener { launchIdentifyCamera() }
        if (identifyMode) etInput.hint = getString(R.string.identify_prompt_hint)

        btnSend.setOnClickListener {
            if (generating) {
                if (!identifyMode) localAiManager.cancelGeneration()
                return@setOnClickListener
            }
            val promptText = etInput.text.toString().trim()
            if (promptText.isNotEmpty()) {
                etInput.setText("")
                sendPrompt(promptText)
            }
        }

        setupModelDownloadSection()
    }

    private fun showAiDropdownMenu(anchor: View) {
        val popup = PopupMenu(this, anchor)
        popup.menuInflater.inflate(R.menu.menu_ai_chat, popup.menu)

        val modelSettingsItem = popup.menu.findItem(R.id.action_model_settings)
        modelSettingsItem?.title = if (isModelCardExpanded) {
            getString(R.string.ai_menu_hide_model_settings)
        } else {
            getString(R.string.ai_menu_model_management)
        }

        if (identifyMode) {
            popup.menu.findItem(R.id.action_identify_mode)?.isEnabled = false
        } else {
            popup.menu.findItem(R.id.action_chat_mode)?.isEnabled = false
        }
        if (generating) {
            // Clearing the list or switching modes mid-generation would invalidate
            // the message indices captured by the in-flight generation callbacks.
            popup.menu.findItem(R.id.action_clear_chat)?.isEnabled = false
            popup.menu.findItem(R.id.action_chat_mode)?.isEnabled = false
            popup.menu.findItem(R.id.action_identify_mode)?.isEnabled = false
        }

        popup.setOnMenuItemClickListener { menuItem ->
            when (menuItem.itemId) {
                R.id.action_model_settings -> {
                    toggleModelCardExpansion()
                    true
                }
                R.id.action_chat_mode -> {
                    if (identifyMode) switchMode(newIdentifyMode = false)
                    true
                }
                R.id.action_identify_mode -> {
                    if (!identifyMode) switchMode(newIdentifyMode = true)
                    true
                }
                R.id.action_quick_water -> {
                    sendPrompt("How do I purify water in an emergency?")
                    true
                }
                R.id.action_quick_first_aid -> {
                    sendPrompt("What are the basic first aid steps for emergency care?")
                    true
                }
                R.id.action_quick_shelter -> {
                    sendPrompt("How do I build an emergency outdoor shelter?")
                    true
                }
                R.id.action_quick_fire_starting -> {
                    sendPrompt("How do I start a fire without matches in an emergency?")
                    true
                }
                R.id.action_quick_food_storage -> {
                    sendPrompt("How do I properly store food for emergency long-term survival?")
                    true
                }
                R.id.action_quick_emergency_comms -> {
                    sendPrompt("What are the best practices for emergency radio and mesh communication?")
                    true
                }
                R.id.action_quick_medical_triage -> {
                    sendPrompt("How do I perform medical triage in a mass casualty emergency?")
                    true
                }
                R.id.action_quick_bleeding_control -> {
                    sendPrompt("What are the steps for severe bleeding control and tourniquet use?")
                    true
                }
                R.id.action_quick_evacuation_plan -> {
                    sendPrompt("How do I create and execute an emergency evacuation plan?")
                    true
                }
                R.id.action_quick_power_outage -> {
                    sendPrompt("What should I do during a prolonged power outage?")
                    true
                }
                R.id.action_quick_situational_awareness -> {
                    sendPrompt("How do I maintain situational awareness in a crisis?")
                    true
                }
                R.id.action_quick_survival_checklist -> {
                    sendPrompt("What are the essential items for an emergency survival checklist?")
                    true
                }
                R.id.action_clear_chat -> {
                    val oldSize = messages.size
                    if (!generating && oldSize > 0) {
                        messages.clear()
                        chatAdapter.notifyItemRangeRemoved(0, oldSize)
                        Toast.makeText(this, getString(R.string.ai_menu_chat_cleared), Toast.LENGTH_SHORT).show()
                    }
                    true
                }
                else -> false
            }
        }
        popup.show()
    }

    private fun switchMode(newIdentifyMode: Boolean) {
        if (generating) return
        identifyMode = newIdentifyMode
        val tvHeader = findViewById<TextView>(R.id.tv_chat_header)
        val etInput = findViewById<EditText>(R.id.et_prompt_input)
        val btnCamera = findViewById<MaterialButton>(R.id.btn_identify_camera)

        tvHeader.text = getString(if (identifyMode) R.string.menu_identify else R.string.menu_ai_chat)
        btnCamera.visibility = if (identifyMode) View.VISIBLE else View.GONE
        etInput.hint = getString(if (identifyMode) R.string.identify_prompt_hint else R.string.prompt_hint)

        showModelStatus(localAiManager.getModelStatus())
        findViewById<ImageView>(R.id.iv_toggle_model_card)?.rotation =
            if (isModelCardExpanded && !identifyMode) 180f else 0f
        // The engine is not started while in identify mode (see onCreate), so start
        // it when returning to chat. start() is a no-op when no model file is present
        // or the engine is already loading/loaded.
        if (!identifyMode) localAiManager.start()
    }

    private fun toggleModelCardExpansion(forceExpand: Boolean? = null) {
        // The download section only exists in chat mode; in identify mode the card
        // header tap must not flip the flag or rotate the (hidden) chevron.
        if (identifyMode) return
        val downloadLayout = findViewById<View>(R.id.layout_model_download) ?: return
        val toggleIcon = findViewById<ImageView>(R.id.iv_toggle_model_card)

        isModelCardExpanded = forceExpand ?: !isModelCardExpanded
        downloadLayout.visibility = if (isModelCardExpanded && !identifyMode) View.VISIBLE else View.GONE
        toggleIcon?.animate()?.rotation(if (isModelCardExpanded) 180f else 0f)?.setDuration(200)?.start()
    }

    private var modelDownloadJob: Job? = null

    private fun setupModelDownloadSection() {
        val spinner = findViewById<Spinner>(R.id.spinner_model_tier) ?: return
        val btnDownload = findViewById<MaterialButton>(R.id.btn_download_model) ?: return
        val btnDelete = findViewById<MaterialButton>(R.id.btn_delete_model) ?: return
        val cardBgColor = ContextCompat.getColor(this, R.color.card_bg)

        val adapter = ArrayAdapter(
            this,
            R.layout.item_spinner_selected,
            modelTiers.map { it.levelName },
        ).apply {
            setDropDownViewResource(R.layout.item_spinner_dropdown)
        }
        spinner.adapter = adapter
        spinner.setPopupBackgroundDrawable(cardBgColor.toDrawable())

        val activeFile = localAiManager.findAvailableModelFile()
        val initialIndex = modelTiers.indexOfFirst { it.modelFileName == activeFile?.name }.coerceAtLeast(0)
        spinner.setSelection(initialIndex, false)

        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                updateModelControls()
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }

        btnDownload.setOnClickListener {
            val tier = modelTiers.getOrNull(spinner.selectedItemPosition) ?: return@setOnClickListener
            val tierFile = File(storageManager.modelsDir, tier.modelFileName)
            val isDownloaded = tierFile.isFile && tierFile.length() > 0L
            if (isDownloaded && localAiManager.getModelStatus() !is AiModelStatus.Error) {
                localAiManager.switchModel(tier.modelFileName)
            } else {
                startModelDownload(tier)
            }
        }

        btnDelete.setOnClickListener {
            val tier = modelTiers.getOrNull(spinner.selectedItemPosition)
            val target = findModelToDelete(tier) ?: return@setOnClickListener
            val sizeMB = target.length() / (1024 * 1024)
            AlertDialog.Builder(this)
                .setTitle(R.string.ai_delete_confirm_title)
                .setMessage(getString(R.string.ai_delete_confirm_message, target.name, sizeMB))
                .setPositiveButton(R.string.ai_delete_confirm) { _, _ ->
                    deleteModelFile(target)
                }
                .setNegativeButton(R.string.ai_delete_cancel, null)
                .show()
        }

        updateModelControls()
    }

    private fun findModelToDelete(selectedTier: AiModelTier?): File? {
        val modelsDir = storageManager.modelsDir
        if (selectedTier != null) {
            val selectedFile = File(modelsDir, selectedTier.modelFileName)
            if (selectedFile.isFile && selectedFile.length() > 0L) return selectedFile
        }
        return localAiManager.findAvailableModelFile()
            ?: modelsDir.listFiles()?.firstOrNull {
                it.isFile && it.length() > 0L && it.extension.equals("litertlm", ignoreCase = true)
            }
    }

    private fun deleteModelFile(targetFile: File) {
        if (generating || modelDownloadJob?.isActive == true) return
        val activePath = localAiManager.findAvailableModelFile()?.absolutePath
        val tvProgress = findViewById<TextView>(R.id.tv_download_progress)
        tvProgress?.visibility = View.GONE

        if (activePath == targetFile.absolutePath) {
            localAiManager.unloadAndRun {
                val settings = SettingsManager(this)
                if (settings.selectedAiModelFilename == targetFile.name) {
                    settings.selectedAiModelFilename = ""
                }
                val deleted = targetFile.delete()
                runOnUiThread {
                    if (!isDestroyed) {
                        val message = if (deleted) {
                            "Deleted ${targetFile.name}"
                        } else {
                            "Could not delete ${targetFile.name}"
                        }
                        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
                        updateModelControls()
                    }
                }
            }
        } else {
            lifecycleScope.launch(Dispatchers.IO) {
                val deleted = targetFile.delete()
                withContext(Dispatchers.Main) {
                    if (!isDestroyed) {
                        if (deleted) {
                            Toast.makeText(this@AiChatActivity, "Deleted ${targetFile.name}", Toast.LENGTH_SHORT).show()
                        }
                        updateModelControls()
                    }
                }
            }
        }
    }

    private fun updateModelControls() {
        val spinner = findViewById<Spinner>(R.id.spinner_model_tier) ?: return
        val tvDesc = findViewById<TextView>(R.id.tv_tier_description) ?: return
        val btnDownload = findViewById<MaterialButton>(R.id.btn_download_model) ?: return
        val btnDelete = findViewById<MaterialButton>(R.id.btn_delete_model) ?: return

        val selected = modelTiers.getOrNull(spinner.selectedItemPosition) ?: return
        val modelsDir = storageManager.modelsDir
        val selectedFile = File(modelsDir, selected.modelFileName)
        val isSelectedDownloaded = selectedFile.isFile && selectedFile.length() > 0L

        val status = localAiManager.getModelStatus()
        val activeFile = (status as? AiModelStatus.Ready)?.modelFile
            ?: localAiManager.findAvailableModelFile()
        val isSelectedActive = isSelectedDownloaded &&
            activeFile?.name == selected.modelFileName &&
            status is AiModelStatus.Ready &&
            status.isLoaded

        val stateLabel = when {
            isSelectedActive -> getString(R.string.ai_state_active)
            isSelectedDownloaded -> getString(R.string.ai_state_installed)
            else -> getString(R.string.ai_state_not_downloaded)
        }
        tvDesc.text = getString(
            R.string.ai_tier_description,
            selected.description, selected.sizeMB, selected.ramRequired, stateLabel,
        )

        val downloading = modelDownloadJob?.isActive == true
        val busy = downloading || generating || status is AiModelStatus.Loading
        val anyModelInstalled = findModelToDelete(selected) != null

        spinner.isEnabled = !busy
        when {
            downloading -> {
                btnDownload.isEnabled = false
                btnDownload.text = getString(R.string.btn_downloading_model)
            }
            isSelectedActive -> {
                btnDownload.isEnabled = false
                btnDownload.text = getString(R.string.btn_active_model)
            }
            isSelectedDownloaded && status !is AiModelStatus.Error -> {
                btnDownload.isEnabled = !busy
                btnDownload.text = getString(R.string.btn_load_model)
            }
            else -> {
                btnDownload.isEnabled = !busy
                val hasPartial = File(storageManager.modelsDir, "${selected.modelFileName}.partial")
                    .let { it.isFile && it.length() > 0L }
                btnDownload.text = getString(
                    if (hasPartial) R.string.download_resume else R.string.btn_download_model,
                )
            }
        }

        btnDelete.isEnabled = !busy && anyModelInstalled
        btnDelete.alpha = if (btnDelete.isEnabled) 1f else 0.45f
        btnDelete.text = getString(
            if (isSelectedDownloaded || !anyModelInstalled) {
                R.string.btn_delete_model
            } else {
                R.string.btn_delete_existing
            },
        )
    }

    private fun startModelDownload(tier: AiModelTier) {
        val modelsDir = storageManager.modelsDir
        val targetFile = File(modelsDir, tier.modelFileName)
        val partialFile = File(modelsDir, "${tier.modelFileName}.partial")

        if (
            targetFile.isFile &&
            targetFile.length() == tier.expectedSizeBytes &&
            localAiManager.getModelStatus() !is AiModelStatus.Error
        ) {
            Toast.makeText(this, "${tier.modelFileName} is already downloaded!", Toast.LENGTH_SHORT).show()
            localAiManager.switchModel(tier.modelFileName)
            return
        }

        val progressBar = findViewById<ProgressBar>(R.id.progress_model_download) ?: return
        val tvProgress = findViewById<TextView>(R.id.tv_download_progress) ?: return
        val btnDownload = findViewById<MaterialButton>(R.id.btn_download_model) ?: return
        val btnDelete = findViewById<MaterialButton>(R.id.btn_delete_model)
        val spinner = findViewById<Spinner>(R.id.spinner_model_tier) ?: return

        btnDownload.isEnabled = false
        btnDownload.text = getString(R.string.btn_downloading_model)
        btnDelete?.isEnabled = false
        btnDelete?.alpha = 0.45f
        spinner.isEnabled = false
        progressBar.visibility = View.VISIBLE
        tvProgress.visibility = View.VISIBLE
        progressBar.isIndeterminate = true
        tvProgress.text = getString(R.string.ai_download_connecting)

        modelDownloadJob?.cancel()
        modelDownloadJob = lifecycleScope.launch(Dispatchers.IO) {
            var connection: HttpURLConnection? = null
            try {
                if (!modelsDir.exists()) modelsDir.mkdirs()
                var already = if (partialFile.isFile) partialFile.length() else 0L
                if (already > 0L && tier.expectedSizeBytes > 0L && already > tier.expectedSizeBytes) {
                    // Oversize partial cannot belong to this model; start clean.
                    partialFile.delete()
                    already = 0L
                }

                var currentUrl = tier.downloadUrl
                var responseCode: Int
                var redirects = 0

                while (true) {
                    coroutineContext.ensureActive()
                    val url = URL(currentUrl)
                    val conn = (url.openConnection() as HttpURLConnection).apply {
                        connectTimeout = 20_000
                        readTimeout = 60_000
                        requestMethod = "GET"
                        setRequestProperty("User-Agent", "ArkMobile/1.0")
                        if (already > 0L) setRequestProperty("Range", "bytes=$already-")
                        instanceFollowRedirects = false
                    }
                    responseCode = conn.responseCode
                    if (responseCode in 300..399 && redirects < 5) {
                        val loc = conn.getHeaderField("Location")
                        conn.disconnect()
                        if (!loc.isNullOrBlank()) {
                            currentUrl = URL(url, loc).toString()
                            redirects++
                            continue
                        }
                    }
                    connection = conn
                    break
                }

                val rangeTotal = connection.getHeaderField("Content-Range")
                    ?.substringAfter('/', "")?.trim()?.toLongOrNull()
                val alreadyComplete = responseCode == 416 && already > 0L &&
                    (already == tier.expectedSizeBytes || rangeTotal == already)
                if (responseCode == 416 && !alreadyComplete) {
                    // The partial is longer than the server's file: stale, remove it.
                    partialFile.delete()
                    error("Server returned HTTP 416 for the partial download; the partial file was removed.")
                }
                if (!alreadyComplete && responseCode !in 200..299) {
                    error("Server returned HTTP $responseCode")
                }
                val append = responseCode == 206
                if (append) {
                    val start = connection.getHeaderField("Content-Range")
                        ?.substringAfter("bytes ", "")?.substringBefore("-")?.toLongOrNull()
                    if (start != null && start != already) {
                        partialFile.delete()
                        error("The unfinished model file does not match the server; the partial file was removed.")
                    }
                }

                val activeConnection = connection
                val contentLength = activeConnection.contentLengthLong
                val totalBytes = when {
                    append && contentLength > 0L -> already + contentLength
                    contentLength > 0L -> contentLength
                    else -> tier.expectedSizeBytes
                }
                var bytesWritten = if (alreadyComplete || append) already else 0L

                if (!alreadyComplete) {
                activeConnection.inputStream.use { input ->
                    FileOutputStream(partialFile, append).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var lastUpdate = SystemClock.elapsedRealtime()

                        while (true) {
                            coroutineContext.ensureActive()
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            bytesWritten += read

                            val now = SystemClock.elapsedRealtime()
                            if (now - lastUpdate > 150) {
                                lastUpdate = now
                                val percent = if (totalBytes > 0L) {
                                    ((bytesWritten * 100L) / totalBytes).toInt().coerceIn(0, 100)
                                } else {
                                    0
                                }
                                val writtenMb = bytesWritten / (1024 * 1024)
                                val totalMb = totalBytes / (1024 * 1024)
                                withContext(Dispatchers.Main) {
                                    progressBar.isIndeterminate = false
                                    progressBar.progress = percent
                                    tvProgress.text = getString(R.string.ai_downloading_progress, percent, writtenMb, totalMb)
                                }
                            }
                        }
                        output.flush()
                    }
                }
                }

                if (bytesWritten <= 0L) {
                    error("Downloaded file was empty")
                }
                if (totalBytes > 0L && bytesWritten != totalBytes) {
                    error("Incomplete download ($bytesWritten / $totalBytes bytes)")
                }

                if (targetFile.exists() && !targetFile.delete()) {
                    error("Could not replace existing model file")
                }
                if (!partialFile.renameTo(targetFile)) {
                    error("Could not save downloaded model file")
                }

                withContext(Dispatchers.Main) {
                    progressBar.visibility = View.GONE
                    tvProgress.visibility = View.GONE
                    Toast.makeText(this@AiChatActivity, "Downloaded ${tier.modelFileName}!", Toast.LENGTH_SHORT).show()
                    localAiManager.switchModel(tier.modelFileName)
                    updateModelControls()
                }
            } catch (_: CancellationException) {
                // Keep the partial file: the download can be resumed from here.
                withContext(Dispatchers.Main) {
                    progressBar.visibility = View.GONE
                    tvProgress.text = getString(R.string.ai_download_cancelled)
                    updateModelControls()
                }
            } catch (e: Exception) {
                // Keep a partial shorter than the full model so it can resume;
                // an oversize partial is stale/corrupt and would never match.
                if (partialFile.isFile && tier.expectedSizeBytes > 0L &&
                    partialFile.length() > tier.expectedSizeBytes
                ) {
                    partialFile.delete()
                }
                withContext(Dispatchers.Main) {
                    progressBar.visibility = View.GONE
                    tvProgress.text = getString(R.string.ai_download_failed, e.message.orEmpty())
                    Toast.makeText(this@AiChatActivity, "Download failed: ${e.message}", Toast.LENGTH_LONG).show()
                    updateModelControls()
                }
            } finally {
                connection?.disconnect()
            }
        }
    }

    private fun showModelStatus(status: AiModelStatus) {
        val tvStatus = findViewById<TextView>(R.id.tv_model_status)
        val dotView = findViewById<View>(R.id.view_model_status_dot)
        val tvLoadState = findViewById<TextView>(R.id.tv_model_load_state)
        val downloadLayout = findViewById<View>(R.id.layout_model_download)
        val toggleIcon = findViewById<ImageView>(R.id.iv_toggle_model_card)
        if (identifyMode) {
            tvStatus.text = getString(R.string.identify_library_status)
            dotView?.visibility = View.GONE
            tvLoadState?.visibility = View.GONE
            downloadLayout?.visibility = View.GONE
            toggleIcon?.visibility = View.GONE
            return
        }

        toggleIcon?.visibility = View.VISIBLE
        dotView?.visibility = View.VISIBLE
        tvLoadState?.visibility = View.VISIBLE
        downloadLayout?.visibility = if (isModelCardExpanded) View.VISIBLE else View.GONE

        val isLoaded = status is AiModelStatus.Ready && status.isLoaded
        val indicatorColor = ContextCompat.getColor(
            this,
            if (isLoaded) R.color.field_green else R.color.red_accent,
        )
        dotView?.backgroundTintList = ColorStateList.valueOf(indicatorColor)
        tvLoadState?.text = getString(
            if (isLoaded) R.string.ai_status_loaded else R.string.ai_status_unloaded,
        )
        tvLoadState?.setTextColor(indicatorColor)

        when (status) {
            is AiModelStatus.NotInstalled -> {
                tvStatus.text = getString(R.string.ai_no_model_installed)
            }
            is AiModelStatus.Ready -> {
                val modelFile = status.modelFile
                val sizeMB = modelFile.length() / (1024 * 1024)
                val prefix = getString(
                    if (status.isLoaded) R.string.ai_model_active_prefix else R.string.ai_model_installed_prefix,
                )
                tvStatus.text = getString(R.string.ai_model_status_format, prefix, modelFile.name, sizeMB)
            }
            is AiModelStatus.Loading -> {
                val file = localAiManager.findAvailableModelFile()
                val fileName = file?.name ?: AppConstants.AI_MODEL_FILENAME
                tvStatus.text = getString(R.string.ai_model_loading, fileName)
            }
            is AiModelStatus.Error -> {
                tvStatus.text = getString(R.string.ai_init_error, status.message)
            }
        }
        updateModelControls()
    }

    private fun setGenerating(active: Boolean) {
        generating = active
        findViewById<EditText>(R.id.et_prompt_input).isEnabled = !active
        findViewById<MaterialButton>(R.id.btn_send_prompt).text = getString(
            if (active) R.string.btn_stop else R.string.btn_send,
        )
        findViewById<MaterialButton>(R.id.btn_identify_camera).isEnabled = !active
        updateModelControls()
    }

    private fun sendIdentification(photoPath: String) {
        messages.add(ChatMessage(MessageSender.USER, getString(R.string.identify_user_prompt), photoPath))
        val aiMessageIndex = messages.size
        val aiMessage = ChatMessage(MessageSender.AI, "...")
        messages.add(aiMessage)
        chatAdapter.notifyItemRangeInserted(aiMessageIndex - 1, 2)

        val recyclerView = findViewById<RecyclerView>(R.id.rv_chat_messages)
        recyclerView.scrollToPosition(aiMessageIndex)
        setSearching(active = true)
        lifecycleScope.launch(Dispatchers.Main) {
            try {
                localAiManager.identifyPhoto(photoPath).collect { token ->
                    if (isDestroyed) return@collect
                    aiMessage.text = token
                    // stackFromEnd (findViewById setup) keeps this pinned to the bottom.
                    chatAdapter.notifyItemChanged(aiMessageIndex, ChatAdapter.PAYLOAD_TEXT)
                }
                if (!isDestroyed && (aiMessage.text.isBlank() || aiMessage.text == "...")) {
                    aiMessage.text = LibraryIdentifySearch.COULD_NOT_IDENTIFY
                    chatAdapter.notifyItemChanged(aiMessageIndex, ChatAdapter.PAYLOAD_TEXT)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (!isDestroyed) {
                    aiMessage.text = LibraryIdentifySearch.COULD_NOT_IDENTIFY
                    chatAdapter.notifyItemChanged(aiMessageIndex, ChatAdapter.PAYLOAD_TEXT)
                }
            } finally {
                if (!isDestroyed) setSearching(active = false)
            }
        }
    }

    private fun sendPrompt(prompt: String) {
        if (generating) return
        if (identifyMode) {
            sendLibraryAnswer(prompt)
            return
        }
        // Add User Message
        messages.add(ChatMessage(MessageSender.USER, prompt))
        val userIndex = messages.size - 1
        chatAdapter.notifyItemInserted(userIndex)

        // Add Placeholder AI Message
        val aiMessageIndex = messages.size
        val aiMessage = ChatMessage(MessageSender.AI, "...")
        messages.add(aiMessage)
        chatAdapter.notifyItemInserted(aiMessageIndex)

        val recyclerView = findViewById<RecyclerView>(R.id.rv_chat_messages)
        // One-time jump to the new exchange; streaming updates after this rely on
        // stackFromEnd (below) to stay pinned to the bottom instead of being
        // scrolled on every token, which fought the layout and bounced the view.
        recyclerView.scrollToPosition(aiMessageIndex)

        val attached = zimExcerpt
        val useAttached = !attached.isNullOrBlank() && !zimExcerptUsed
        if (useAttached) zimExcerptUsed = true
        setGenerating(true)
        lifecycleScope.launch(Dispatchers.Main) {
            try {
            val prepared = withContext(Dispatchers.IO) {
                modelPrompt(prompt, if (useAttached) attached else null)
            }
            if (isDestroyed) return@launch
            if (prepared.second != null) {
                messages[userIndex].text = prompt + "\n\n" + prepared.second
                chatAdapter.notifyItemChanged(userIndex)
            }
            val answer = StringBuilder()
            val channels = linkedMapOf<String, StringBuilder>()
            var lastUiUpdateMs = 0L
            localAiManager.generateResponseStream(prepared.first).collect { event ->
                    if (isDestroyed) return@collect
                    when (event) {
                        is AiResponseEvent.Text -> answer.append(event.text)
                        is AiResponseEvent.Channel -> {
                            channels.getOrPut(event.name) { StringBuilder() }.append(event.text)
                        }
                        AiResponseEvent.ModelMissing -> {
                            aiMessage.text = getString(
                                R.string.setting_ai_missing,
                                AppConstants.AI_MODEL_FILENAME,
                                storageManager.modelsDir.absolutePath,
                            )
                        }
                        AiResponseEvent.Stopped -> {
                            val partial = renderResponse(channels, answer)
                            aiMessage.text = if (partial.isBlank()) {
                                getString(R.string.ai_response_stopped)
                            } else {
                                partial + "\n\n" + getString(R.string.ai_response_stopped)
                            }
                        }
                        is AiResponseEvent.Failed -> {
                            aiMessage.text = getString(R.string.setting_ai_error, event.message)
                        }
                    }
                    if (event is AiResponseEvent.Text || event is AiResponseEvent.Channel) {
                        val rendered = renderResponse(channels, answer)
                        if (rendered.isNotEmpty()) aiMessage.text = rendered
                    }
                    // No manual scroll here: stackFromEnd keeps the last item
                    // anchored to the bottom as it grows. Repaint at most every
                    // ~80ms (and only rebind the text) so the bubble expands in
                    // fewer, smoother steps instead of jumping on every token.
                    val now = SystemClock.elapsedRealtime()
                    val terminal = event !is AiResponseEvent.Text && event !is AiResponseEvent.Channel
                    if (terminal || lastUiUpdateMs == 0L || now - lastUiUpdateMs >= 80L) {
                        lastUiUpdateMs = now
                        chatAdapter.notifyItemChanged(aiMessageIndex, ChatAdapter.PAYLOAD_TEXT)
                    }
                }
            if (!isDestroyed && (aiMessage.text.isBlank() || aiMessage.text == "...")) {
                // Safety net: never strand the placeholder if the stream ends empty.
                aiMessage.text = getString(R.string.ai_empty_response)
            }
            } finally {
                if (!isDestroyed) {
                    // Flush any tokens coalesced by the ~80ms throttle above.
                    chatAdapter.notifyItemChanged(aiMessageIndex, ChatAdapter.PAYLOAD_TEXT)
                    setGenerating(false)
                }
            }
        }
    }

    private fun sendLibraryAnswer(prompt: String) {
        messages.add(ChatMessage(MessageSender.USER, prompt))
        val aiMessageIndex = messages.size
        val aiMessage = ChatMessage(MessageSender.AI, "...")
        messages.add(aiMessage)
        chatAdapter.notifyItemRangeInserted(aiMessageIndex - 1, 2)
        val recyclerView = findViewById<RecyclerView>(R.id.rv_chat_messages)
        recyclerView.scrollToPosition(aiMessageIndex)
        setSearching(active = true)
        lifecycleScope.launch(Dispatchers.Main) {
            try {
                localAiManager.answerExplanation(prompt).collect { token ->
                    if (isDestroyed) return@collect
                    aiMessage.text = token
                    // stackFromEnd (findViewById setup) keeps this pinned to the bottom.
                    chatAdapter.notifyItemChanged(aiMessageIndex, ChatAdapter.PAYLOAD_TEXT)
                }
                if (!isDestroyed && (aiMessage.text.isBlank() || aiMessage.text == "...")) {
                    aiMessage.text = LibraryIdentifySearch.COULD_NOT_IDENTIFY
                    chatAdapter.notifyItemChanged(aiMessageIndex, ChatAdapter.PAYLOAD_TEXT)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (!isDestroyed) {
                    aiMessage.text = LibraryIdentifySearch.COULD_NOT_IDENTIFY
                    chatAdapter.notifyItemChanged(aiMessageIndex, ChatAdapter.PAYLOAD_TEXT)
                }
            } finally {
                if (!isDestroyed) setSearching(active = false)
            }
        }
    }

    private fun setSearching(active: Boolean) {
        generating = active
        findViewById<EditText>(R.id.et_prompt_input).isEnabled = !active
        findViewById<MaterialButton>(R.id.btn_send_prompt).isEnabled = !active
        findViewById<MaterialButton>(R.id.btn_identify_camera).isEnabled = !active
    }

    private fun launchIdentifyCamera() {
        if (generating || !identifyMode) return
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted) {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
            return
        }
        try {
            identifyCameraLauncher.launch(null)
        } catch (_: Exception) {
            Toast.makeText(this, R.string.identify_no_camera, Toast.LENGTH_LONG).show()
            showPhotoMissing()
        }
    }

    private fun saveIdentifyBitmap(bitmap: Bitmap): String? {
        val dir = File(filesDir, "identify").apply { mkdirs() }
        val photo = File(dir, "capture_${System.currentTimeMillis()}.jpg")
        val wrote = runCatching {
            FileOutputStream(photo).use { out ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)
            }
        }.getOrDefault(false)
        if (wrote && photo.isFile && photo.length() > 0L) return photo.absolutePath
        photo.delete()
        return null
    }

    private fun showPhotoMissing() {
        if (isDestroyed || !::chatAdapter.isInitialized) return
        messages.add(ChatMessage(MessageSender.AI, LibraryIdentifySearch.COULD_NOT_IDENTIFY))
        val index = messages.lastIndex
        chatAdapter.notifyItemInserted(index)
        findViewById<RecyclerView>(R.id.rv_chat_messages).scrollToPosition(index)
    }

    private fun modelPrompt(prompt: String, attached: String?): Pair<String, String?> {
        val result = try {
            if (!attached.isNullOrBlank()) {
                val source = zimSource ?: getString(R.string.library_branch_zim)
                ZimText.prompt(attached, prompt) to getString(R.string.ai_archive_note, source)
            } else {
                val found = ZimReference.excerpt(this, storageManager.libraryDir, prompt)
                if (found == null) {
                    prompt to null
                } else {
                    ZimText.prompt(found.text, prompt) to getString(R.string.ai_archive_note, found.source)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            prompt to null
        } catch (_: LinkageError) {
            prompt to null
        }
        return result
    }

    private fun renderResponse(
        channels: Map<String, StringBuilder>,
        answer: StringBuilder,
    ): String {
        val rendered = StringBuilder()
        for ((name, text) in channels) {
            if (text.isEmpty()) continue
            val label = if (name.equals("thought", ignoreCase = true)) "Thinking" else name
            rendered.append(label).append('\n').append(text).append("\n\n")
        }
        rendered.append(answer)
        return rendered.toString().trimEnd()
    }

    override fun onDestroy() {
        modelDownloadJob?.cancel()
        generating = false
        localAiManager.dispose()
        super.onDestroy()
    }

    private fun applyThemeColors() {
        val accentColor = ContextCompat.getColor(this, R.color.amber_accent)
        val bgColor = ContextCompat.getColor(this, R.color.bg_dark)
        val cardBgColor = ContextCompat.getColor(this, R.color.card_bg)
        val cardStrokeColor = ContextCompat.getColor(this, R.color.card_stroke)

        findViewById<LinearLayout>(R.id.root_chat_layout).setBackgroundColor(bgColor)

        findViewById<ImageButton>(R.id.btn_back).imageTintList = ColorStateList.valueOf(accentColor)
        findViewById<ImageButton>(R.id.btn_ai_menu)?.imageTintList = ColorStateList.valueOf(accentColor)
        findViewById<ImageView>(R.id.iv_header_dropdown)?.imageTintList = ColorStateList.valueOf(accentColor)
        findViewById<ImageView>(R.id.iv_toggle_model_card)?.imageTintList = ColorStateList.valueOf(accentColor)
        findViewById<TextView>(R.id.tv_chat_header).setTextColor(accentColor)
        findViewById<TextView>(R.id.tv_model_status).setTextColor(accentColor)

        val cardStatus = findViewById<MaterialCardView>(R.id.card_model_status)
        cardStatus.setCardBackgroundColor(cardBgColor)
        cardStatus.strokeColor = cardStrokeColor

        val btnSend = findViewById<MaterialButton>(R.id.btn_send_prompt)
        btnSend.setBackgroundColor(cardBgColor)
        btnSend.setTextColor(accentColor)
        btnSend.strokeColor = ColorStateList.valueOf(accentColor)

        val btnCamera = findViewById<MaterialButton>(R.id.btn_identify_camera)
        btnCamera.setBackgroundColor(cardBgColor)
        btnCamera.setTextColor(accentColor)
        btnCamera.strokeColor = ColorStateList.valueOf(accentColor)

        findViewById<TextView>(R.id.tv_download_heading)?.setTextColor(accentColor)
        findViewById<TextView>(R.id.tv_download_progress)?.setTextColor(accentColor)
        findViewById<ProgressBar>(R.id.progress_model_download)?.apply {
            progressTintList = ColorStateList.valueOf(accentColor)
            indeterminateTintList = ColorStateList.valueOf(accentColor)
        }
        findViewById<MaterialButton>(R.id.btn_download_model)?.apply {
            setTextColor(accentColor)
            strokeColor = ColorStateList.valueOf(accentColor)
        }

        ScreenDisplay.apply(window, SettingsManager(this), isRedFilterActive, bgColor)
    }

    private data class AiModelTier(
        val levelName: String,
        val modelFileName: String,
        val sizeMB: String,
        val ramRequired: String,
        val description: String,
        val downloadUrl: String,
        val expectedSizeBytes: Long,
    )

    private val modelTiers = listOf(
        AiModelTier(
            levelName = "Level 1: Fast & Compact (0.6B)",
            modelFileName = "Qwen3-0.6B.litertlm",
            sizeMB = "585 MB",
            ramRequired = "3+ GB RAM",
            description = "Compact & fast response. Ideal for older devices or low RAM.",
            downloadUrl = "https://huggingface.co/litert-community/Qwen3-0.6B/resolve/main/Qwen3-0.6B.litertlm",
            expectedSizeBytes = 613_722_264L,
        ),
        AiModelTier(
            levelName = "Level 2: Balanced Standard (1.7B)",
            modelFileName = "Qwen3-1.7B_dynamic_wi4b32_afp32.litertlm",
            sizeMB = "932 MB",
            ramRequired = "4 - 8 GB RAM",
            description = "Great balance of reasoning, response speed, and knowledge.",
            downloadUrl = "https://huggingface.co/litert-community/Qwen3-1.7B/resolve/main/Qwen3-1.7B_dynamic_wi4b32_afp32.litertlm",
            expectedSizeBytes = 977_184_032L,
        ),
        AiModelTier(
            levelName = "Level 3: High Precision (4B)",
            modelFileName = "qwen3_4b_mixed_int4.litertlm",
            sizeMB = "2.12 GB",
            ramRequired = "8+ GB RAM",
            description = "Deep reasoning & top accuracy. Requires high-end device.",
            downloadUrl = "https://huggingface.co/litert-community/Qwen3-4B/resolve/main/qwen3_4b_mixed_int4.litertlm",
            expectedSizeBytes = 2_272_935_936L,
        ),
    )

    companion object {
        private const val EXTRA_RED_FILTER_ACTIVE = "extra_red_filter_active"
        private const val EXTRA_IDENTIFY_PHOTO = "extra_identify_photo"
        private const val EXTRA_IDENTIFY_MODE = "extra_identify_mode"
        private const val STATE_IDENTIFY_MODE = "state_identify_mode"
        private const val STATE_MODEL_CARD_EXPANDED = "state_model_card_expanded"
        private const val EXTRA_ZIM_EXCERPT = "extra_zim_excerpt"
        private const val EXTRA_ZIM_SOURCE = "extra_zim_source"

        fun createIntent(
            context: Context,
            isRedFilterActive: Boolean,
            identifyPhotoPath: String? = null,
            zimExcerpt: String? = null,
            zimSource: String? = null,
            identifyMode: Boolean = false,
        ): Intent {
            return Intent(context, AiChatActivity::class.java).apply {
                putExtra(EXTRA_RED_FILTER_ACTIVE, isRedFilterActive)
                if (identifyMode) putExtra(EXTRA_IDENTIFY_MODE, true)
                if (!identifyPhotoPath.isNullOrBlank()) {
                    putExtra(EXTRA_IDENTIFY_PHOTO, identifyPhotoPath)
                }
                if (!zimExcerpt.isNullOrBlank()) {
                    putExtra(EXTRA_ZIM_EXCERPT, zimExcerpt)
                    if (!zimSource.isNullOrBlank()) putExtra(EXTRA_ZIM_SOURCE, zimSource)
                }
            }
        }
    }
}

