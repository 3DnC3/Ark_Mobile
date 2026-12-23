package com.example.arkmobile

import android.Manifest
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.core.graphics.drawable.toDrawable
import android.os.Bundle
import android.os.SystemClock
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.PopupMenu
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.arkmobile.identify.GemmaVisionDescriber
import com.example.arkmobile.identify.IdentifyCameraActivity
import com.example.arkmobile.identify.IdentifyEntry
import com.example.arkmobile.identify.IdentifyScoring
import com.example.arkmobile.identify.PlantDatabase
import com.example.arkmobile.identify.PlantIntent
import com.example.arkmobile.identify.PlantVisualSearch
import com.example.arkmobile.identify.PlantWebDownloader
import com.example.arkmobile.identify.plant.PlantIdentificationManager
import com.example.arkmobile.identify.plant.PlantModelTransfer
import com.example.arkmobile.library.DownloadUi
import com.example.arkmobile.library.LibraryDownloadService
import com.example.arkmobile.library.LibraryDownloads
import com.example.arkmobile.library.ZimText
import com.example.arkmobile.library.rag.RagHit
import com.example.arkmobile.library.rag.RagRetriever
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber
import java.io.File

class AiChatActivity : AppCompatActivity() {

    private lateinit var localAiManager: LocalAiManager
    private lateinit var storageManager: LibraryStorageManager
    private var isRedFilterActive = false
    private var generating = false
    /** Stop ends this turn. A library revision must not start after it. */
    private var suppressLibraryRevision = false
    private var librarySearch: Deferred<List<RagHit>>? = null
    private var identifyJob: Job? = null
    private var identifyGeneration = 0
    /** Bumped when a new Identify search replaces the transcript. */
    private var identifyTranscriptEpoch = 0
    private var zimExcerpt: String? = null
    private var zimSource: String? = null
    private var zimExcerptUsed = false
    private var identifyMode = false
    private var showPlantDownloadHint = false
    private var skipInitialCamera = false
    private var isModelCardExpanded = false
    /**
     * Photo captured for Identify that is already in the chat but is waiting
     * for the user to add optional descriptive details before searching.
     */
    private var pendingIdentifyPhoto: String? = null
    private var pendingIdentifyMessageIndex = -1

    private val messages = mutableListOf<ChatMessage>()
    private lateinit var chatAdapter: ChatAdapter

    /**
     * Serialized IO scope for history writes: one lane keeps repeated
     * onPause saves from interleaving writes to the same temp file. Not
     * cancelled in onDestroy so the final write can complete.
     */
    private val historyScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    private val cameraPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) launchIdentifyCamera() else showPhotoMissing()
    }

    private var plantImportJob: Job? = null
    private var plantWebJob: Job? = null
    private var plantModelError: String? = null
    private var modelLoadAttempts = 0

    private var plantPickerFallbackLaunched = false

    // The plant database host rejects non-browser downloads (Cloudflare):
    // the button first tries the checked URL download, and only when that
    // is blocked does the picker open (directly in Downloads, where a
    // browser-downloaded copy would be) so the user can select the .zim;
    // either way it is imported through the same validation/catalog path.
    private val plantFilePicker = registerForActivityResult(
        object : ActivityResultContracts.OpenDocument() {
            override fun createIntent(context: Context, input: Array<String>): Intent {
                val intent = super.createIntent(context, input)
                // Open directly in the Downloads folder (where a browser
                // download of the .zim would be), not the picker root.
                runCatching {
                    DocumentsContract.buildDocumentUri(
                        "com.android.externalstorage.documents",
                        "primary:Download",
                    )
                }.getOrNull()?.let { downloadsUri ->
                    intent.putExtra(DocumentsContract.EXTRA_INITIAL_URI, downloadsUri)
                }
                return intent
            }
        },
    ) { uri ->
        if (uri == null) {
            refreshPlantDatabaseRow()
            return@registerForActivityResult
        }
        startPlantImportJob(
            openStream = { contentResolver.openInputStream(uri) },
            totalBytes = plantUriSize(uri),
        )
    }

    private fun plantUriSize(uri: Uri): Long = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getLong(0) else -1L
        } ?: -1L
    }.getOrDefault(-1L)

    // In-app CameraX capture (full-resolution JPEG path returned via the
    // result intent). The system camera intent proved unreliable on device:
    // the LG camera silently ignored the EXTRA_OUTPUT FileProvider URI.
    private val identifyCameraLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val path = result.data?.getStringExtra(IdentifyCameraActivity.EXTRA_PHOTO_PATH)
        if (result.resultCode == RESULT_OK && !path.isNullOrBlank() &&
            File(path).let { it.isFile && it.length() > 0L }
        ) {
            stageIdentificationPhoto(path)
        } else {
            showPhotoMissing()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_ai_chat)

        localAiManager = LocalAiManager.shared(this)
        localAiManager.start()
        storageManager = LibraryStorageManager(this)
        isRedFilterActive = intent.getBooleanExtra(EXTRA_RED_FILTER_ACTIVE, false)
        zimExcerpt = intent.getStringExtra(EXTRA_ZIM_EXCERPT)?.takeIf { it.isNotBlank() }
        zimSource = intent.getStringExtra(EXTRA_ZIM_SOURCE)?.takeIf { it.isNotBlank() }
        identifyMode = ((savedInstanceState?.getBoolean(STATE_IDENTIFY_MODE) == true) ||
            intent.getBooleanExtra(EXTRA_IDENTIFY_MODE, false) ||
            (!intent.getStringExtra(EXTRA_IDENTIFY_PHOTO).isNullOrBlank()))
        isModelCardExpanded = savedInstanceState?.getBoolean(STATE_MODEL_CARD_EXPANDED) == true
        pendingIdentifyPhoto = savedInstanceState?.getString(STATE_PENDING_IDENTIFY_PHOTO)
        prepareIdentifyEntry(savedInstanceState)

        setupUI()
        // Load history before any photo identification starts: identification
        // results update adapter indices that a later history insert would shift.
        lifecycleScope.launch {
            loadChatHistoryNow()
            if (savedInstanceState == null) {
                val photoPath = intent.getStringExtra(EXTRA_IDENTIFY_PHOTO)
                if (!photoPath.isNullOrBlank()) {
                    stageIdentificationPhoto(photoPath)
                } else if (identifyMode && !skipInitialCamera) {
                    launchIdentifyCamera()
                }
            } else if (pendingIdentifyPhoto != null) {
                pendingIdentifyMessageIndex = messages.indexOfLast {
                    it.sender == MessageSender.USER && it.imagePath == pendingIdentifyPhoto
                }
                applyIdentifyPromptChrome()
            }
        }
        lifecycleScope.launch {
            localAiManager.statuses.collect { status ->
                if (!isDestroyed) showModelStatus(status)
            }
        }
        lifecycleScope.launch {
            LibraryDownloads.ui.collect { ui ->
                if (!isDestroyed) refreshPlantDatabaseRow(ui)
            }
        }
        if (!identifyMode) localAiManager.start()
        var modelDownloadWasRunning = ChatModelDownload.ui.value.running
        lifecycleScope.launch {
            ChatModelDownload.ui.collect { ui ->
                if (isDestroyed) return@collect
                val justFinished = modelDownloadWasRunning && ui.finished && !ui.running
                val justFailed = modelDownloadWasRunning && ui.failed && !ui.running
                modelDownloadWasRunning = ui.running
                showModelDownload(ui, justFinished, justFailed)
            }
        }
        var plantModelWasRunning = PlantModelTransfer.ui.value.running
        lifecycleScope.launch {
            PlantModelTransfer.ui.collect { ui ->
                if (isDestroyed) return@collect
                val justFinished = plantModelWasRunning && ui.finished && !ui.running
                plantModelWasRunning = ui.running
                showPlantModelTransfer(ui, justFinished)
            }
        }
        resumePlantDatabaseDownload()
        runCatching {
            getSystemService(ConnectivityManager::class.java)?.registerDefaultNetworkCallback(networkCallback)
        }
        updateNetworkIndicator()
        applyThemeColors()
    }

    override fun onResume() {
        super.onResume()
        if (!identifyMode) loadChatModelWhenSafe()
    }

    override fun onStop() {
        // Rotation keeps the engine. Leaving AI Chat frees it. Identify never loaded it.
        if (!identifyMode && !isChangingConfigurations) localAiManager.unload()
        super.onStop()
    }

    override fun onPause() {
        super.onPause()
        saveChatHistory()
    }

    private fun chatHistoryFile(): File =
        File(filesDir, if (identifyMode) "chat/identify-history.json" else "chat/history.json")

    /**
     * Reads and parses the history off the main thread, then applies it to
     * the adapter. [parseChatHistory] also stats every referenced image.
     */
    private suspend fun loadChatHistoryNow() {
        // Resolve the mode-specific file on the caller thread: identifyMode
        // may change before the IO read runs.
        val file = chatHistoryFile()
        val modeAtStart = identifyMode
        val epochAtStart = identifyTranscriptEpoch
        val parsed = withContext(Dispatchers.IO) { readChatHistory(file) }
        if (isDestroyed || modeAtStart != identifyMode || epochAtStart != identifyTranscriptEpoch || parsed.isEmpty()) return
        // Insert in front: a photo identification may already have added
        // messages before the disk read finished.
        messages.addAll(0, parsed)
        chatAdapter.notifyDataSetChanged()
        findViewById<RecyclerView>(R.id.rv_chat_messages)?.scrollToPosition(messages.lastIndex)
    }

    private fun readChatHistory(file: File): List<ChatMessage> {
        if (!file.isFile) return emptyList()
        return runCatching { parseChatHistory(file) }.getOrElse { error ->
            // Keep the damaged file instead of letting the next onPause save
            // overwrite it, then continue with an empty in-memory history.
            Timber.w(error, "Chat history could not be parsed; quarantining %s", file)
            val quarantine = File(file.parentFile, "${file.name}.bad")
            runCatching {
                quarantine.delete()
                if (!file.renameTo(quarantine)) file.copyTo(quarantine, overwrite = true)
            }
            emptyList()
        }.takeLast(MAX_HISTORY_MESSAGES)
    }

    private fun sourceLinkJson(link: SourceLink): JSONObject {
        val item = JSONObject()
            .put("label", link.label)
            .put("kind", link.kind.name)
            .put("target", link.target)
        if (link.page != null) item.put("page", link.page)
        return item
    }

    private fun parseSourceLink(linkItem: JSONObject): SourceLink? {
        val kind = runCatching {
            SourceLinkKind.valueOf(linkItem.optString("kind"))
        }.getOrNull() ?: return null
        val label = linkItem.optString("label")
        val target = linkItem.optString("target")
        if (label.isBlank() || target.isBlank()) return null
        val page = if (linkItem.has("page")) linkItem.optInt("page").takeIf { it > 0 } else null
        return SourceLink(label, kind, target, page)
    }

    private fun parseChatHistory(file: File): List<ChatMessage> {
        val raw = file.readText(Charsets.UTF_8)
        val array = if (raw.trimStart().startsWith("{")) {
            JSONObject(raw).optJSONArray("messages")
                ?: throw org.json.JSONException("Chat history is missing its messages array.")
        } else {
            JSONArray(raw)
        }
        val loaded = mutableListOf<ChatMessage>()
        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index) ?: continue
            val sender = runCatching {
                MessageSender.valueOf(item.optString("sender"))
            }.getOrNull() ?: continue
            val text = item.optString("text")
            if (text.isBlank() || text == "...") continue
            val imageLink = item.optJSONObject("imageLink")?.let { linkItem ->
                parseSourceLink(linkItem)
            }
            val links = mutableListOf<SourceLink>()
            val linksArray = item.optJSONArray("links")
            if (linksArray != null) {
                for (linkIndex in 0 until linksArray.length()) {
                    val linkItem = linksArray.optJSONObject(linkIndex) ?: continue
                    parseSourceLink(linkItem)?.let { links += it }
                }
            }
            loaded += ChatMessage(
                sender = sender,
                text = text,
                imagePath = item.optString("imagePath").takeIf { it.isNotBlank() && File(it).isFile },
                timestamp = item.optString("timestamp"),
                sourceLinks = links,
                imageLink = imageLink,
            )
        }
        return loaded
    }

    private fun saveChatHistory() {
        // Snapshot on the caller thread, then serialize and write on IO.
        // Unbounded text is capped by total characters, not just by message
        // count, so a few huge messages cannot bloat the file.
        var budget = MAX_HISTORY_FILE_CHARS
        val snapshot = ArrayList<ChatMessage>()
        for (message in messages.asReversed()) {
            if (snapshot.size >= MAX_HISTORY_MESSAGES) break
            if (message.text.isBlank() || message.text == "...") continue
            if (message.text.length > budget) break
            budget -= message.text.length
            snapshot += ChatMessage(
                message.sender,
                message.text.take(MAX_HISTORY_TEXT_CHARS),
                message.imagePath,
                message.timestamp,
                message.sourceLinks,
                message.imageLink,
            )
        }
        snapshot.reverse()
        // Resolve the mode-specific path on the caller thread: identifyMode
        // can change before the queued IO write runs.
        val file = chatHistoryFile()
        if (snapshot.isEmpty()) {
            // Nothing to persist (e.g. after Clear chat): remove any older
            // history file so the cleared state survives an app restart.
            historyScope.launch {
                runCatching {
                    file.delete()
                    File(file.parentFile, "${file.name}.tmp").delete()
                }
            }
            return
        }
        // Serialized IO scope: onPause used to serialize and write up to
        // 200 x 20k chars on the main thread. The scope is deliberately not
        // lifecycle-bound so the write survives an immediately finishing
        // Activity.
        historyScope.launch {
            runCatching {
                file.parentFile?.mkdirs()
                val array = JSONArray()
                for (message in snapshot) {
                    val linksArray = JSONArray()
                    for (link in message.sourceLinks) {
                        linksArray.put(sourceLinkJson(link))
                    }
                    array.put(
                        JSONObject()
                            .put("sender", message.sender.name)
                            .put("text", message.text)
                            .put("imagePath", message.imagePath ?: "")
                            .put("timestamp", message.timestamp)
                            .put("links", linksArray)
                            .put(
                                "imageLink",
                                message.imageLink?.let { sourceLinkJson(it) } ?: JSONObject.NULL,
                            ),
                    )
                }
                val temp = File(file.parentFile, "${file.name}.tmp")
                temp.writeText(JSONObject().put("messages", array).toString(), Charsets.UTF_8)
                if (!temp.renameTo(file)) {
                    temp.copyTo(file, overwrite = true)
                    temp.delete()
                }
            }.onFailure { Timber.w(it, "Chat history could not be saved") }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_IDENTIFY_MODE, identifyMode)
        outState.putBoolean(STATE_MODEL_CARD_EXPANDED, isModelCardExpanded)
        outState.putBoolean(STATE_PLANT_HINT, showPlantDownloadHint)
        pendingIdentifyPhoto?.let { outState.putString(STATE_PENDING_IDENTIFY_PHOTO, it) }
    }

    /**
     * First open stays on this screen so the plant repository can be downloaded.
     * The preference is recorded immediately, so the next open starts the camera.
     */
    private fun prepareIdentifyEntry(savedInstanceState: Bundle?) {
        val photoOnOpen = !intent.getStringExtra(EXTRA_IDENTIFY_PHOTO).isNullOrBlank()
        if (savedInstanceState != null) {
            showPlantDownloadHint = savedInstanceState.getBoolean(STATE_PLANT_HINT)
            return
        }
        if (!identifyMode || photoOnOpen) return
        val settings = SettingsManager(this)
        val plantInstalled = PlantDatabase.isInstalled(this)
        skipInitialCamera = IdentifyEntry.stayOnChat(settings.identifyToolOpened, plantInstalled)
        showPlantDownloadHint = IdentifyEntry.showDownloadHint(
            stayOnChat = skipInitialCamera,
            plantDatabaseInstalled = plantInstalled,
        )
        settings.identifyToolOpened = true
    }

    private fun setupUI() {
        val btnBack = findViewById<ImageButton>(R.id.btn_back)
        btnBack.setOnClickListener { finish() }

        val btnAiMenu = findViewById<ImageButton>(R.id.btn_ai_menu)
        val tvHeader = findViewById<TextView>(R.id.tv_chat_header)
        tvHeader.text = getString(if (identifyMode) R.string.menu_identify else R.string.menu_ai_chat)

        // Single menu affordance: the ⋮ button. The header title previously
        // opened the identical dropdown; its listener and chevron are gone.
        findViewById<ImageView>(R.id.iv_header_dropdown)?.visibility = View.GONE
        btnAiMenu?.setOnClickListener { showAiDropdownMenu(it) }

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
        findViewById<MaterialButton>(R.id.btn_download_plant_db)
            ?.setOnClickListener { startPlantDatabaseDownload() }
        findViewById<MaterialButton>(R.id.btn_download_identify_requirements)
            ?.setOnClickListener {
                runCatching { startIdentifyRequirementsDownload() }
                    .onFailure { error ->
                        Timber.e(error, "Identify model download could not start")
                        Toast.makeText(
                            this,
                            error.message ?: getString(R.string.plant_model_failed),
                            Toast.LENGTH_LONG,
                        ).show()
                    }
            }
        findViewById<View>(R.id.card_model_status)?.visibility =
            if (identifyMode) View.GONE else View.VISIBLE
        refreshPlantDatabaseRow()
        refreshIdentifyRequirements()
        applyIdentifyPromptChrome()

        btnSend.setOnClickListener {
            if (generating && !identifyMode) {
                suppressLibraryRevision = true
                librarySearch?.cancel()
                localAiManager.cancelGeneration()
                return@setOnClickListener
            }
            submitPromptFromInput()
        }
        etInput.setOnEditorActionListener { _, actionId, event ->
            val imeSend = actionId == EditorInfo.IME_ACTION_SEND
            val enterKey = event != null &&
                event.keyCode == KeyEvent.KEYCODE_ENTER &&
                !event.isShiftPressed
            if (identifyMode && (imeSend || enterKey)) {
                if (event == null || event.action == KeyEvent.ACTION_DOWN) {
                    submitPromptFromInput()
                }
                true
            } else {
                false
            }
        }

        setupModelDownloadSection()
    }

    private fun showAiDropdownMenu(anchor: View) {
        val popup = PopupMenu(this, anchor)
        popup.menuInflater.inflate(R.menu.menu_ai_chat, popup.menu)

        if (generating) {
            // Clearing the list mid-generation would invalidate the message
            // indices captured by the in-flight generation callbacks.
            popup.menu.findItem(R.id.action_clear_chat)?.isEnabled = false
        }

        popup.setOnMenuItemClickListener { menuItem ->
            when (menuItem.itemId) {
                R.id.action_clear_chat -> {
                    val oldSize = messages.size
                    if (!generating && oldSize > 0) {
                        messages.clear()
                        chatAdapter.notifyItemRangeRemoved(0, oldSize)
                        // Delete the persisted history too, or the cleared
                        // chat reappears on the next app start.
                        val historyFile = chatHistoryFile()
                        historyScope.launch {
                            runCatching {
                                historyFile.delete()
                                File(historyFile.parentFile, "${historyFile.name}.tmp").delete()
                            }
                        }
                        Toast.makeText(this, getString(R.string.ai_menu_chat_cleared), Toast.LENGTH_SHORT).show()
                    }
                    true
                }
                else -> false
            }
        }
        popup.show()
    }

    /** Cleared before the finished download refreshes the Identify button. */
    private var modelDownloadRunning = false
    private var identifierDownloadRunning = false

    private fun setupModelDownloadSection() {
        val btnDownload = findViewById<MaterialButton>(R.id.btn_download_ai_model) ?: return
        btnDownload.setOnClickListener {
            val tier = modelTiers.firstOrNull() ?: return@setOnClickListener
            val tierFile = File(storageManager.modelsDir, tier.modelFileName)
            val isDownloaded = tierFile.isFile && tierFile.length() > 0L
            if (isDownloaded && tierFile.length() == tier.expectedSizeBytes) {
                localAiManager.switchModel(tier.modelFileName)
            } else {
                startModelDownload(tier)
            }
        }
        updateModelControls()
    }

    private fun updateModelControls() {
        val btnDownload = findViewById<MaterialButton>(R.id.btn_download_ai_model) ?: return
        val selected = modelTiers.firstOrNull() ?: return
        val modelsDir = storageManager.modelsDir
        val selectedFile = File(modelsDir, selected.modelFileName)
        val isSelectedDownloaded = selectedFile.isFile && selectedFile.length() > 0L

        val topDownloadLayout = findViewById<View>(R.id.layout_ai_download_top)
        topDownloadLayout?.visibility = if (identifyMode || isSelectedDownloaded) View.GONE else View.VISIBLE

        val status = localAiManager.getModelStatus()
        val downloading = modelDownloadRunning || ChatModelDownload.isRunning()
        val busy = downloading || status is AiModelStatus.Loading

        btnDownload.isEnabled = !busy
        when {
            downloading -> {
                btnDownload.text = getString(R.string.btn_downloading_model)
            }
            status is AiModelStatus.Loading -> {
                btnDownload.text = getString(R.string.ai_status_loading)
            }
            isSelectedDownloaded && status !is AiModelStatus.Error -> {
                btnDownload.text = getString(R.string.btn_load_model)
            }
            else -> {
                val hasPartial = File(storageManager.modelsDir, "${selected.modelFileName}.partial")
                    .let { it.isFile && it.length() > 0L }
                btnDownload.text = getString(
                    if (hasPartial) R.string.download_resume else R.string.btn_download_ai_model,
                )
            }
        }
        refreshIdentifyRequirements()
    }

    private fun chatModelInstalled(): Boolean {
        val tier = modelTiers.firstOrNull() ?: return false
        val file = File(storageManager.modelsDir, tier.modelFileName)
        return file.isFile && file.length() > 0L
    }

    /** Identify screen: one tap starts the chat model and the plant identifier. */
    private fun startIdentifyRequirementsDownload() {
        if (!identifyMode) return
        val tier = modelTiers.firstOrNull()
        if (tier != null && !chatModelInstalled() && !ChatModelDownload.isRunning()) {
            startModelDownload(tier)
        }
        if (!PlantIdentificationManager(this).isInstalled() && !PlantModelTransfer.isRunning()) {
            startPlantModelDownload()
        }
        refreshIdentifyRequirements()
    }

    private fun startModelDownload(tier: AiModelTier) {
        val targetFile = File(storageManager.modelsDir, tier.modelFileName)
        if (
            targetFile.isFile &&
            targetFile.length() == tier.expectedSizeBytes &&
            localAiManager.getModelStatus() !is AiModelStatus.Error
        ) {
            Toast.makeText(this, "${tier.modelFileName} is already downloaded!", Toast.LENGTH_SHORT).show()
            loadChatModelWhenSafe()
            return
        }
        modelDownloadRunning = true
        val progressBar = findViewById<ProgressBar>(
            if (identifyMode) R.id.progress_identify_model else R.id.progress_ai_model_download,
        )
        val tvProgress = findViewById<TextView>(
            if (identifyMode) R.id.tv_identify_model_status else R.id.tv_ai_download_progress,
        )
        val btnDownload = findViewById<MaterialButton>(
            if (identifyMode) R.id.btn_download_identify_requirements else R.id.btn_download_ai_model,
        )
        btnDownload?.isEnabled = false
        btnDownload?.text = getString(
            if (identifyMode) R.string.identify_requirements_downloading else R.string.btn_downloading_model,
        )
        progressBar?.visibility = View.VISIBLE
        tvProgress?.visibility = View.VISIBLE
        progressBar?.isIndeterminate = true
        tvProgress?.text = getString(
            if (identifyMode) R.string.identify_model_connecting else R.string.ai_download_connecting,
        )
        ChatModelDownload.start(this, tier.modelFileName, tier.downloadUrl, tier.expectedSizeBytes)
        updateModelControls()
    }

    /**
     * Loads the chat engine after the file is on disk. Identify does not
     * load it; the engine is only opened from AI Chat.
     */
    private fun loadChatModelWhenSafe() {
        if (identifyMode) return
        if (!chatModelInstalled()) return
        val status = localAiManager.getModelStatus()
        if (status is AiModelStatus.Ready && status.isLoaded) {
            modelLoadAttempts = 0
            return
        }
        if (status is AiModelStatus.Loading) return
        if (modelLoadAttempts >= 2) return
        modelLoadAttempts++
        val name = modelTiers.firstOrNull()?.modelFileName ?: return
        localAiManager.switchModel(name)
    }

    private fun showModelDownload(ui: ChatModelDownload.Ui, justFinished: Boolean, justFailed: Boolean) {
        if (isDestroyed) return
        modelDownloadRunning = ui.running
        val progressBar = findViewById<ProgressBar>(
            if (identifyMode) R.id.progress_identify_model else R.id.progress_ai_model_download,
        )
        val tvProgress = findViewById<TextView>(
            if (identifyMode) R.id.tv_identify_model_status else R.id.tv_ai_download_progress,
        )
        val btnDownload = findViewById<MaterialButton>(
            if (identifyMode) R.id.btn_download_identify_requirements else R.id.btn_download_ai_model,
        )
        if (ui.running) {
            btnDownload?.isEnabled = false
            btnDownload?.text = getString(
                if (identifyMode) R.string.identify_requirements_downloading else R.string.btn_downloading_model,
            )
            progressBar?.visibility = View.VISIBLE
            tvProgress?.visibility = View.VISIBLE
            val known = ui.totalBytes > 0L
            progressBar?.isIndeterminate = !known
            if (known) progressBar?.progress = ui.percent
            val writtenMb = (ui.writtenBytes / (1024 * 1024)).toInt()
            val totalMb = (ui.totalBytes / (1024 * 1024)).toInt()
            tvProgress?.text = if (!known) {
                getString(if (identifyMode) R.string.identify_model_connecting else R.string.ai_download_connecting)
            } else if (identifyMode) {
                getString(R.string.identify_model_progress, ui.percent, writtenMb, totalMb)
            } else {
                getString(R.string.ai_downloading_progress, ui.percent, writtenMb, totalMb)
            }
        } else if (justFailed) {
            progressBar?.visibility = View.GONE
            tvProgress?.visibility = View.VISIBLE
            tvProgress?.text = getString(R.string.ai_download_failed, ui.message)
            Toast.makeText(this, getString(R.string.ai_download_failed, ui.message), Toast.LENGTH_LONG).show()
        } else if (justFinished) {
            progressBar?.visibility = View.GONE
            tvProgress?.visibility = View.GONE
            if (ui.fileName.isNotBlank()) {
                Toast.makeText(this, "Downloaded ${ui.fileName}!", Toast.LENGTH_SHORT).show()
            }
            loadChatModelWhenSafe()
        }
        updateModelControls()
        refreshIdentifyRequirements()
    }

    private fun showPlantModelTransfer(ui: PlantModelTransfer.Ui, justFinished: Boolean) {
        if (isDestroyed || !identifyMode) return
        identifierDownloadRunning = ui.running
        if (ui.running) {
            showPlantModelProgress(ui.percent, ui.written, ui.total)
        } else if (justFinished) {
            plantModelError = null
            Toast.makeText(this, R.string.plant_model_downloaded, Toast.LENGTH_SHORT).show()
        } else if (!ui.error.isNullOrBlank() && !ui.error.contains("cancelled")) {
            plantModelError = ui.error
        }
        refreshIdentifyRequirements()
    }

    private fun showModelStatus(status: AiModelStatus) {
        val card = findViewById<View>(R.id.card_model_status)
        val dotView = findViewById<View>(R.id.view_model_status_dot)
        val tvLoadState = findViewById<TextView>(R.id.tv_model_load_state)
        if (identifyMode) {
            card?.visibility = View.GONE
            return
        }
        card?.visibility = View.VISIBLE

        dotView?.visibility = View.VISIBLE
        tvLoadState?.visibility = View.VISIBLE

        val isLoaded = status is AiModelStatus.Ready && status.isLoaded
        val isLoading = status is AiModelStatus.Loading
        val indicatorColor = ContextCompat.getColor(
            this,
            when {
                isLoaded -> R.color.field_green
                isLoading -> R.color.amber_accent
                else -> R.color.red_accent
            },
        )
        dotView?.backgroundTintList = ColorStateList.valueOf(indicatorColor)
        tvLoadState?.text = getString(
            when {
                isLoaded -> R.string.ai_status_loaded
                isLoading -> R.string.ai_status_loading
                else -> R.string.ai_status_unloaded
            },
        )
        tvLoadState?.setTextColor(indicatorColor)

        updateModelControls()
        if (status is AiModelStatus.Ready && status.isLoaded) {
            modelLoadAttempts = 0
        } else if (status is AiModelStatus.Error && chatModelInstalled()) {
            loadChatModelWhenSafe()
        }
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

    private fun applyIdentifyPromptChrome() {
        val etInput = findViewById<EditText>(R.id.et_prompt_input) ?: return
        val examples = findViewById<TextView>(R.id.tv_identify_examples)
        examples?.visibility = if (identifyMode) View.VISIBLE else View.GONE
        if (identifyMode) {
            examples?.text = getString(R.string.identify_description_examples)
        }
        etInput.hint = when {
            !identifyMode -> getString(R.string.prompt_hint)
            else -> getString(R.string.identify_prompt_hint)
        }
        etInput.imeOptions = if (identifyMode) {
            EditorInfo.IME_ACTION_SEND
        } else {
            EditorInfo.IME_ACTION_NONE
        }
    }

    private fun submitPromptFromInput() {
        if (generating && !identifyMode) return
        val etInput = findViewById<EditText>(R.id.et_prompt_input) ?: return
        val promptText = etInput.text.toString().trim()
        if (identifyMode && pendingIdentifyPhoto != null) {
            etInput.setText("")
            submitStagedIdentification(promptText)
            return
        }
        if (promptText.isNotEmpty()) {
            etInput.setText("")
            sendPrompt(promptText)
        }
    }

    /**
     * Puts the captured photo into the chat right away and waits for the
     * user's optional description before running identification.
     */
    private fun stageIdentificationPhoto(photoPath: String) {
        if (isDestroyed || !::chatAdapter.isInitialized) return
        // A new picture replaces the previous transcript before the next question.
        val userMessage = ChatMessage(MessageSender.USER, getString(R.string.identify_preprompt), photoPath)
        beginIdentifyTurn(listOf(userMessage))
        pendingIdentifyPhoto = photoPath
        pendingIdentifyMessageIndex = 0
        setSearching(active = false)
        findViewById<RecyclerView>(R.id.rv_chat_messages).scrollToPosition(0)
        applyIdentifyPromptChrome()
        focusDescriptionInput()
    }

    private fun focusDescriptionInput() {
        val etInput = findViewById<EditText>(R.id.et_prompt_input) ?: return
        etInput.post {
            if (isDestroyed || isFinishing) return@post
            etInput.requestFocus()
            getSystemService(InputMethodManager::class.java)
                ?.showSoftInput(etInput, 0)
        }
    }

    private fun submitStagedIdentification(description: String) {
        val photoPath = pendingIdentifyPhoto ?: return
        val messageIndex = pendingIdentifyMessageIndex
        val preprompt = getString(R.string.identify_preprompt)
        val messageText = if (description.isBlank()) preprompt else "$preprompt $description"
        if (messageIndex in messages.indices) {
            messages[messageIndex].text = messageText
            chatAdapter.notifyItemChanged(messageIndex)
        }
        pendingIdentifyPhoto = null
        pendingIdentifyMessageIndex = -1
        applyIdentifyPromptChrome()
        startIdentification(photoPath, description)
    }

    private fun startIdentification(photoPath: String, description: String) {
        val preprompt = getString(R.string.identify_preprompt)
        val messageText = if (description.isBlank()) preprompt else "$preprompt $description"
        val userMessage = ChatMessage(MessageSender.USER, messageText, photoPath)
        val aiMessage = ChatMessage(MessageSender.AI, "...")
        val generation = beginIdentifyTurn(listOf(userMessage, aiMessage))
        val aiMessageIndex = 1
        val recyclerView = findViewById<RecyclerView>(R.id.rv_chat_messages)
        recyclerView.scrollToPosition(aiMessageIndex)
        setSearching(active = true)
        identifyJob = lifecycleScope.launch(Dispatchers.Main) {
            try {
                localAiManager.identifyPhoto(
                    photoPath,
                    description.takeIf { it.isNotBlank() },
                ).collect { result ->
                    if (isDestroyed || generation != identifyGeneration) return@collect
                    aiMessage.text = result.message
                    aiMessage.sourceLinks = result.links
                    aiMessage.imagePath = result.imagePath
                    aiMessage.imageLink = result.imageLink
                    chatAdapter.notifyItemChanged(aiMessageIndex, ChatAdapter.PAYLOAD_TEXT)
                }
                if (!isDestroyed && generation == identifyGeneration &&
                    (aiMessage.text.isBlank() || aiMessage.text == "...")
                ) {
                    aiMessage.text = LibraryIdentifySearch.COULD_NOT_IDENTIFY
                    chatAdapter.notifyItemChanged(aiMessageIndex, ChatAdapter.PAYLOAD_TEXT)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (!isDestroyed && generation == identifyGeneration) {
                    aiMessage.text = LibraryIdentifySearch.COULD_NOT_IDENTIFY
                    chatAdapter.notifyItemChanged(aiMessageIndex, ChatAdapter.PAYLOAD_TEXT)
                }
            } finally {
                if (!isDestroyed && generation == identifyGeneration) setSearching(active = false)
            }
        }
    }

    /**
     * A new Identify question drops the previous transcript. The lookup then
     * sees only this photo or description, and a second search is not stuck
     * on the last answer.
     */
    private fun beginIdentifyTurn(turns: List<ChatMessage>): Int {
        val generation = ++identifyGeneration
        identifyJob?.cancel()
        identifyTranscriptEpoch++
        messages.clear()
        messages.addAll(turns)
        chatAdapter.notifyDataSetChanged()
        val historyFile = chatHistoryFile()
        historyScope.launch {
            runCatching {
                historyFile.delete()
                File(historyFile.parentFile, "${historyFile.name}.tmp").delete()
            }
        }
        return generation
    }

    private fun sendPrompt(prompt: String) {
        if (generating && !identifyMode) return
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
        val aiMessage = ChatMessage(MessageSender.AI, "...", stillWorking = true)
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
        // Pure greetings ("hello", "hi there", "good morning") get a simple
        // greeting reply. Retrieval would otherwise match passages that
        // merely contain the word and derail the answer into source talk.
        if (!useAttached && isGreetingPrompt(prompt)) {
            aiMessage.stillWorking = false
            aiMessage.text = getString(R.string.ai_greeting_reply)
            chatAdapter.notifyItemChanged(aiMessageIndex, ChatAdapter.PAYLOAD_TEXT)
            return
        }
        setGenerating(true)
        suppressLibraryRevision = false
        lifecycleScope.launch(Dispatchers.Main) {
            // Search while the model answers from its own knowledge. The engine
            // is one thread, so a library revision starts only after that answer.
            val search = if (useAttached) {
                null
            } else {
                async(Dispatchers.IO) { retrieveLibraryHits(prompt) }.also { librarySearch = it }
            }
            try {
                val firstPrompt = if (useAttached) {
                    ZimText.prompt(attached.orEmpty(), prompt)
                } else {
                    ownAnswerPrompt(prompt)
                }
                val first = streamAnswer(aiMessage, aiMessageIndex, firstPrompt, replaceExisting = false)
                if (isDestroyed) return@launch
                if (first != StreamKind.Completed || suppressLibraryRevision) {
                    search?.cancel()
                    return@launch
                }
                val hits = if (search == null) {
                    emptyList()
                } else {
                    try {
                        search.await()
                    } catch (cancelled: CancellationException) {
                        if (!isActive || !suppressLibraryRevision) throw cancelled
                        return@launch
                    }
                }
                if (isDestroyed || suppressLibraryRevision || hits.isEmpty()) return@launch
                val imageHit = hits.firstOrNull { it.imagePath != null }
                imageHit?.let { hit ->
                    val imageFile = hit.imagePath
                    if (imageFile != null && File(imageFile).isFile) {
                        aiMessage.imagePath = imageFile
                        aiMessage.imageLink = RagRetriever.sourceCitations(listOf(hit)).firstOrNull()
                        chatAdapter.notifyItemChanged(aiMessageIndex, ChatAdapter.PAYLOAD_TEXT)
                    }
                }
                val draft = aiMessage.text.takeIf { it.isNotBlank() && it != "..." }.orEmpty()
                val revised = streamAnswer(
                    aiMessage,
                    aiMessageIndex,
                    revisionPrompt(prompt, hits, draft),
                    replaceExisting = true,
                )
                if (!isDestroyed && !suppressLibraryRevision &&
                    (revised == StreamKind.Completed || revised == StreamKind.Failed)
                ) {
                    appendSourceCitations(aiMessage, aiMessageIndex, prompt, hits, imageHit)
                }
            } finally {
                if (librarySearch === search) librarySearch = null
                if (!isDestroyed) {
                    aiMessage.stillWorking = false
                    if (aiMessage.text.isBlank() || aiMessage.text == "...") {
                        aiMessage.text = getString(R.string.ai_empty_response)
                    }
                    chatAdapter.notifyItemChanged(aiMessageIndex, ChatAdapter.PAYLOAD_TEXT)
                    setGenerating(false)
                }
            }
        }
    }

    private enum class StreamKind { Completed, Stopped, Failed }

    /**
     * Streams one model reply into [aiMessage]. When [replaceExisting] is set,
     * the text already on screen stays until the first new token arrives.
     */
    private suspend fun streamAnswer(
        aiMessage: ChatMessage,
        aiMessageIndex: Int,
        promptText: String,
        replaceExisting: Boolean,
    ): StreamKind {
        val answer = StringBuilder()
        val channels = linkedMapOf<String, StringBuilder>()
        val kept = if (replaceExisting) aiMessage.text else null
        var started = false
        var kind = StreamKind.Completed
        var lastUiUpdateMs = 0L
        localAiManager.generateResponseStream(promptText).collect { event ->
            if (isDestroyed) return@collect
            when (event) {
                is AiResponseEvent.Text -> {
                    answer.append(event.text)
                    if (event.text.isNotEmpty()) started = true
                }
                is AiResponseEvent.Channel -> {
                    channels.getOrPut(event.name) { StringBuilder() }.append(event.text)
                    if (event.text.isNotEmpty()) started = true
                }
                AiResponseEvent.ModelMissing -> {
                    kind = StreamKind.Failed
                    if (answer.isBlank() && !kept.isNullOrBlank() && kept != "...") {
                        aiMessage.text = kept
                    } else {
                        aiMessage.text = getString(
                            R.string.setting_ai_missing,
                            AppConstants.AI_MODEL_FILENAME,
                            storageManager.modelsDir.absolutePath,
                        )
                    }
                }
                AiResponseEvent.Stopped -> {
                    kind = StreamKind.Stopped
                    val partial = renderResponse(channels, answer)
                    val stopped = getString(R.string.ai_response_stopped)
                    aiMessage.text = when {
                        partial.isNotBlank() -> partial + "\n\n" + stopped
                        !kept.isNullOrBlank() && kept != "..." -> kept.trimEnd() + "\n\n" + stopped
                        else -> stopped
                    }
                }
                is AiResponseEvent.Failed -> {
                    val nothingNew = answer.isBlank()
                    val emptyModel = nothingNew &&
                        event.message.contains("no response", ignoreCase = true)
                    if (replaceExisting && nothingNew && !kept.isNullOrBlank() && kept != "...") {
                        aiMessage.text = kept
                        kind = StreamKind.Failed
                    } else if (!replaceExisting && emptyModel) {
                        // The first pass can finish empty. Library passages may still answer.
                        kind = StreamKind.Completed
                    } else {
                        kind = StreamKind.Failed
                        aiMessage.text = getString(R.string.setting_ai_error, event.message)
                    }
                }
            }
            if (event is AiResponseEvent.Text || event is AiResponseEvent.Channel) {
                val rendered = renderResponse(channels, answer)
                if (rendered.isNotEmpty() && (started || !replaceExisting)) {
                    aiMessage.text = rendered
                }
            }
            val now = SystemClock.elapsedRealtime()
            val terminal = event !is AiResponseEvent.Text && event !is AiResponseEvent.Channel
            if (terminal || lastUiUpdateMs == 0L || now - lastUiUpdateMs >= 80L) {
                lastUiUpdateMs = now
                chatAdapter.notifyItemChanged(aiMessageIndex, ChatAdapter.PAYLOAD_TEXT)
            }
        }
        return kind
    }

    private fun sendLibraryAnswer(prompt: String) {
        val preprompt = getString(R.string.identify_preprompt)
        val aiMessage = ChatMessage(MessageSender.AI, "...")
        val generation = beginIdentifyTurn(
            listOf(ChatMessage(MessageSender.USER, "$preprompt $prompt"), aiMessage),
        )
        val aiMessageIndex = 1
        val recyclerView = findViewById<RecyclerView>(R.id.rv_chat_messages)
        recyclerView.scrollToPosition(aiMessageIndex)
        setSearching(active = true)
        identifyJob = lifecycleScope.launch(Dispatchers.Main) {
            try {
                localAiManager.answerExplanation(prompt).collect { result ->
                    if (isDestroyed || generation != identifyGeneration) return@collect
                    aiMessage.text = result.message
                    aiMessage.sourceLinks = result.links
                    aiMessage.imagePath = result.imagePath
                    aiMessage.imageLink = result.imageLink
                    // stackFromEnd (findViewById setup) keeps this pinned to the bottom.
                    chatAdapter.notifyItemChanged(aiMessageIndex, ChatAdapter.PAYLOAD_TEXT)
                }
                if (!isDestroyed && generation == identifyGeneration &&
                    (aiMessage.text.isBlank() || aiMessage.text == "...")
                ) {
                    aiMessage.text = LibraryIdentifySearch.COULD_NOT_IDENTIFY
                    chatAdapter.notifyItemChanged(aiMessageIndex, ChatAdapter.PAYLOAD_TEXT)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (!isDestroyed && generation == identifyGeneration) {
                    aiMessage.text = LibraryIdentifySearch.COULD_NOT_IDENTIFY
                    chatAdapter.notifyItemChanged(aiMessageIndex, ChatAdapter.PAYLOAD_TEXT)
                }
            } finally {
                if (!isDestroyed && generation == identifyGeneration) setSearching(active = false)
            }
        }
    }

    private fun setSearching(active: Boolean) {
        // Identify keeps Photo and Send enabled so a second search can replace
        // a search that is still running. Chat mode uses setGenerating instead.
        generating = active
    }

    private fun launchIdentifyCamera() {
        if (!identifyMode) return
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted) {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
            return
        }
        try {
            identifyCameraLauncher.launch(IdentifyCameraActivity.createIntent(this))
        } catch (_: Exception) {
            Toast.makeText(this, R.string.identify_no_camera, Toast.LENGTH_LONG).show()
            showPhotoMissing()
        }
    }

    /**
     * Grey plant-database button in identify mode: downloads (or imports a
     * local copy of) the edible-plant ZIM into the library, where the
     * identify search picks it up automatically. Greyed/disabled once the
     * database is installed.
     */
    private fun refreshPlantDatabaseRow(ui: DownloadUi? = null) {
        val layout = findViewById<View>(R.id.layout_plant_database) ?: return
        // Installed databases make the whole row disappear.
        val hint = findViewById<View>(R.id.layout_plant_download_hint)
        if (PlantDatabase.isInstalled(this)) {
            layout.visibility = View.GONE
            hint?.visibility = View.GONE
            return
        }
        layout.visibility = if (identifyMode) View.VISIBLE else View.GONE
        if (!identifyMode) {
            hint?.visibility = View.GONE
            return
        }
        val btn = findViewById<MaterialButton>(R.id.btn_download_plant_db) ?: return
        val bar = findViewById<ProgressBar>(R.id.progress_plant_db)
        val status = findViewById<TextView>(R.id.tv_plant_db_status)
        val importing = plantImportJob?.isActive == true
        val downloading = (ui?.running == true && ui.title == PlantDatabase.FILE_NAME) ||
            plantWebJob?.isActive == true
        hint?.visibility = if (showPlantDownloadHint && !importing && !downloading) {
            View.VISIBLE
        } else {
            View.GONE
        }
        when {
            importing -> {
                btn.isEnabled = false
                btn.text = getString(R.string.plant_db_copying)
                bar?.visibility = View.VISIBLE
                status?.visibility = View.VISIBLE
            }
            downloading -> {
                btn.isEnabled = false
                btn.text = getString(R.string.plant_db_downloading)
                bar?.visibility = View.VISIBLE
                bar?.isIndeterminate = ui == null || ui.total <= 0L
                if (ui != null && ui.total > 0L) {
                    bar?.progress = ((ui.written * 100L) / ui.total).toInt().coerceIn(0, 100)
                }
                status?.visibility = View.VISIBLE
            }
            else -> {
                btn.isEnabled = true
                btn.text = getString(R.string.plant_db_download_button)
                bar?.visibility = View.GONE
                if (ui?.failed == true && ui.title == PlantDatabase.FILE_NAME) {
                    status?.visibility = View.VISIBLE
                    status?.text = getString(R.string.plant_db_blocked_hint)
                    if (!plantPickerFallbackLaunched) {
                        plantPickerFallbackLaunched = true
                        try {
                            plantFilePicker.launch(arrayOf("*/*"))
                        } catch (_: Exception) {
                            status?.text = ui.message.ifBlank { getString(R.string.plant_db_failed) }
                        }
                    }
                } else {
                    status?.visibility = View.GONE
                }
            }
        }
    }

    /**
     * Center Identify control. Stays until the chat model file and the
     * OpenPlants package are both installed, then the whole group is removed.
     */
    private fun refreshIdentifyRequirements() {
        val layout = findViewById<View>(R.id.layout_identify_requirements) ?: return
        if (!identifyMode) {
            layout.visibility = View.GONE
            return
        }
        val modelReady = chatModelInstalled()
        val identifierReady = PlantIdentificationManager(this).isInstalled()
        if (modelReady && identifierReady) {
            layout.visibility = View.GONE
            return
        }
        layout.visibility = View.VISIBLE
        val btn = findViewById<MaterialButton>(R.id.btn_download_identify_requirements) ?: return
        val modelBusy = modelDownloadRunning || ChatModelDownload.isRunning()
        val identifierBusy = identifierDownloadRunning || PlantModelTransfer.isRunning()
        btn.isEnabled = !modelBusy && !identifierBusy
        btn.text = getString(
            if (modelBusy || identifierBusy) {
                R.string.identify_requirements_downloading
            } else {
                R.string.identify_requirements_download_button
            },
        )
        val modelBar = findViewById<ProgressBar>(R.id.progress_identify_model)
        val modelStatus = findViewById<TextView>(R.id.tv_identify_model_status)
        if (modelBusy) {
            modelBar?.visibility = View.VISIBLE
            modelStatus?.visibility = View.VISIBLE
        } else if (modelReady) {
            modelBar?.visibility = View.GONE
            modelStatus?.visibility = View.GONE
        }
        val identifierBar = findViewById<ProgressBar>(R.id.progress_identify_identifier)
        val identifierStatus = findViewById<TextView>(R.id.tv_identify_identifier_status)
        when {
            identifierBusy -> {
                identifierBar?.visibility = View.VISIBLE
                identifierStatus?.visibility = View.VISIBLE
                if (identifierStatus?.text.isNullOrBlank()) {
                    identifierStatus?.text = getString(R.string.plant_model_downloading)
                }
            }
            !plantModelError.isNullOrBlank() && !identifierReady -> {
                identifierBar?.visibility = View.GONE
                identifierStatus?.visibility = View.VISIBLE
                identifierStatus?.text = plantModelError
            }
            else -> {
                identifierBar?.visibility = View.GONE
                identifierStatus?.visibility = View.GONE
            }
        }
    }

    private fun showPlantModelProgress(percent: Int, written: Long, total: Long) {
        if (isDestroyed) return
        val bar = findViewById<ProgressBar>(R.id.progress_identify_identifier)
        bar?.visibility = View.VISIBLE
        bar?.isIndeterminate = total <= 0L
        if (total > 0L) bar?.progress = percent
        val status = findViewById<TextView>(R.id.tv_identify_identifier_status)
        status?.visibility = View.VISIBLE
        status?.text = if (total > 0L) {
            getString(
                R.string.identify_identifier_progress,
                percent,
                LibraryDownloadService.formatBytes(written),
                LibraryDownloadService.formatBytes(total),
            )
        } else {
            getString(R.string.plant_model_downloading)
        }
    }

    private fun startPlantModelDownload() {
        if (!identifyMode || identifierDownloadRunning || PlantModelTransfer.isRunning()) return
        if (PlantIdentificationManager(this).isInstalled()) {
            refreshIdentifyRequirements()
            return
        }
        plantModelError = null
        identifierDownloadRunning = true
        val bar = findViewById<ProgressBar>(R.id.progress_identify_identifier)
        bar?.visibility = View.VISIBLE
        bar?.isIndeterminate = true
        findViewById<TextView>(R.id.tv_identify_identifier_status)?.apply {
            visibility = View.VISIBLE
            text = getString(R.string.plant_model_downloading)
        }
        PlantModelTransfer.start(this)
        refreshIdentifyRequirements()
    }

    private fun resumePlantDatabaseDownload() {
        if (PlantDatabase.isInstalled(this)) return
        val id = PlantWebDownloader.rememberedId(this) ?: return
        if (!PlantWebDownloader.isPending(this, id)) return
        watchPlantDownload(id)
    }

    /** Continues a DownloadManager transfer after this screen was left. */
    private fun watchPlantDownload(id: Long) {
        if (plantWebJob?.isActive == true || plantImportJob?.isActive == true) return
        val bar = findViewById<ProgressBar>(R.id.progress_plant_db)
        bar?.visibility = View.VISIBLE
        bar?.isIndeterminate = true
        plantWebJob = lifecycleScope.launch {
            var installed = false
            try {
                val downloaded = PlantWebDownloader.await(this@AiChatActivity, id) { percent, downloadedBytes, totalBytes ->
                    showPlantProgress(percent, downloadedBytes, totalBytes)
                }
                if (downloaded != null) {
                    installed = PlantDatabase.importLocalCopy(this@AiChatActivity, downloaded) { percent, downloadedBytes, totalBytes ->
                        lifecycleScope.launch(Dispatchers.Main) {
                            showPlantProgress(percent, downloadedBytes, totalBytes)
                        }
                    }
                }
            } catch (_: CancellationException) {
                installed = false
            }
            withContext(Dispatchers.Main) {
                if (isDestroyed) return@withContext
                findViewById<FrameLayout>(R.id.plant_web_host)?.visibility = View.GONE
                findViewById<ProgressBar>(R.id.progress_plant_db)?.visibility = View.GONE
                if (installed) {
                    Toast.makeText(this@AiChatActivity, R.string.plant_db_downloaded, Toast.LENGTH_SHORT).show()
                    PlantVisualSearch.maybeBuildAsync(this@AiChatActivity)
                }
                refreshPlantDatabaseRow()
            }
        }
        refreshPlantDatabaseRow()
    }

    private fun startPlantDatabaseDownload() {
        if (plantImportJob?.isActive == true || plantWebJob?.isActive == true ||
            PlantDatabase.isInstalled(this)
        ) {
            return
        }
        val pending = PlantWebDownloader.rememberedId(this)
        if (pending != null && PlantWebDownloader.isPending(this, pending)) {
            watchPlantDownload(pending)
            return
        }
        val alreadyDownloaded = PlantWebDownloader.downloadedFile(this)
        if (alreadyDownloaded.isFile && alreadyDownloaded.length() == PlantDatabase.EXPECTED_BYTES) {
            // A previous website download finished but its import was interrupted.
            startPlantImportJob(
                openStream = { alreadyDownloaded.inputStream() },
                totalBytes = alreadyDownloaded.length(),
            )
            return
        }
        plantPickerFallbackLaunched = false
        startPlantWebDownload()
    }

    /**
     * Primary path: download the .zim directly from the published URL in a
     * WebView (passes the host's Cloudflare challenge that rejects plain
     * HTTP clients), then import it through the validated catalog path so
     * the identify search can use it. Fallbacks, in order: a readable copy
     * already in Downloads, then the file picker opened in Downloads.
     */
    /** Live percentage + byte-size readout under the plant database button. */
    private fun showPlantProgress(percent: Int, downloadedBytes: Long, totalBytes: Long) {
        if (isDestroyed) return
        val bar = findViewById<ProgressBar>(R.id.progress_plant_db)
        bar?.visibility = View.VISIBLE
        bar?.isIndeterminate = false
        bar?.progress = percent
        val status = findViewById<TextView>(R.id.tv_plant_db_status)
        status?.visibility = View.VISIBLE
        status?.text = getString(
            R.string.plant_db_progress,
            percent,
            LibraryDownloadService.formatBytes(downloadedBytes),
            LibraryDownloadService.formatBytes(totalBytes),
        )
    }

    private fun startPlantWebDownload() {
        val host = findViewById<FrameLayout>(R.id.plant_web_host) ?: return
        host.visibility = View.VISIBLE
        val bar = findViewById<ProgressBar>(R.id.progress_plant_db)
        bar?.visibility = View.VISIBLE
        bar?.isIndeterminate = true
        plantWebJob = lifecycleScope.launch {
            var installed = false
            try {
                val downloaded = PlantWebDownloader.downloadViaWebView(this@AiChatActivity, host) { percent, downloadedBytes, totalBytes ->
                    showPlantProgress(percent, downloadedBytes, totalBytes)
                }
                if (downloaded != null) {
                    installed = PlantDatabase.importLocalCopy(this@AiChatActivity, downloaded) { percent, downloadedBytes, totalBytes ->
                        lifecycleScope.launch(Dispatchers.Main) {
                            showPlantProgress(percent, downloadedBytes, totalBytes)
                        }
                    }
                }
            } catch (_: CancellationException) {
                installed = false
            }
            withContext(Dispatchers.Main) {
                if (isDestroyed) return@withContext
                host.visibility = View.GONE
                bar?.visibility = View.GONE
                if (installed) {
                    Toast.makeText(this@AiChatActivity, R.string.plant_db_downloaded, Toast.LENGTH_SHORT).show()
                    PlantVisualSearch.maybeBuildAsync(this@AiChatActivity)
                    refreshPlantDatabaseRow()
                    return@withContext
                }
                val localCopy = PlantDatabase.localDownloadCopy()
                if (localCopy != null) {
                    startPlantImportJob(
                        openStream = { localCopy.inputStream() },
                        totalBytes = localCopy.length(),
                    )
                    return@withContext
                }
                val status = findViewById<TextView>(R.id.tv_plant_db_status)
                status?.visibility = View.VISIBLE
                status?.text = getString(R.string.plant_db_blocked_hint)
                if (!plantPickerFallbackLaunched) {
                    plantPickerFallbackLaunched = true
                    runCatching { plantFilePicker.launch(arrayOf("*/*")) }
                }
                refreshPlantDatabaseRow()
            }
        }
        refreshPlantDatabaseRow()
    }

    private fun startPlantImportJob(
        openStream: () -> java.io.InputStream?,
        totalBytes: Long,
    ) {
        if (plantImportJob?.isActive == true) return
        val bar = findViewById<ProgressBar>(R.id.progress_plant_db)
        val status = findViewById<TextView>(R.id.tv_plant_db_status)
        bar?.visibility = View.VISIBLE
        bar?.isIndeterminate = true
        plantImportJob = lifecycleScope.launch {
            var installed = false
            try {
                installed = PlantDatabase.importFromStream(this@AiChatActivity, openStream, totalBytes) { percent, downloadedBytes, total ->
                    lifecycleScope.launch(Dispatchers.Main) {
                        showPlantProgress(percent, downloadedBytes, total)
                    }
                }
            } catch (_: CancellationException) {
                installed = false
            }
            withContext(Dispatchers.Main) {
                if (isDestroyed) return@withContext
                bar?.visibility = View.GONE
                if (installed) {
                    Toast.makeText(this@AiChatActivity, R.string.plant_db_downloaded, Toast.LENGTH_SHORT).show()
                    PlantVisualSearch.maybeBuildAsync(this@AiChatActivity)
                } else {
                    status?.visibility = View.VISIBLE
                    status?.text = getString(R.string.plant_db_failed)
                }
                refreshPlantDatabaseRow()
            }
        }
        refreshPlantDatabaseRow()
    }

    private fun showPhotoMissing() {
        if (isDestroyed || !::chatAdapter.isInitialized) return
        // Cancelling a retake keeps the photo already waiting in the chat.
        if (pendingIdentifyPhoto != null) return
        messages.add(ChatMessage(MessageSender.AI, LibraryIdentifySearch.COULD_NOT_IDENTIFY))
        val index = messages.lastIndex
        chatAdapter.notifyItemInserted(index)
        findViewById<RecyclerView>(R.id.rv_chat_messages).scrollToPosition(index)
    }

    private val GREETING_PATTERN =
        Regex("^(hello|hi|hey|greetings)(\\s+there)?$|^good\\s+(morning|afternoon|evening)$")

    private fun isGreetingPrompt(prompt: String): Boolean {
        val normalized = prompt.trim().lowercase()
            .trimEnd('.', '!', '?', ',')
            .replace(Regex("\\s+"), " ")
        return GREETING_PATTERN.matches(normalized)
    }

    /**
     * The user question before the one just sent, and the answer that followed
     * it. The current question and the empty assistant placeholder are skipped.
     */
    private fun earlierExchange(): Pair<String, String>? {
        val prior = messages.dropLastWhile { it.sender == MessageSender.AI && it.text == "..." }
        if (prior.lastOrNull()?.sender != MessageSender.USER) return null
        val beforeCurrent = prior.dropLast(1)
        val answer = beforeCurrent.lastOrNull()?.takeIf { it.sender == MessageSender.AI }?.text?.trim().orEmpty()
        val question = beforeCurrent.dropLastWhile { it.sender == MessageSender.AI }
            .lastOrNull()
            ?.takeIf { it.sender == MessageSender.USER }
            ?.text
            ?.trim()
            .orEmpty()
        if (question.isEmpty()) return null
        return question to answer
    }

    /** Follow-up context, included only when retrieval keeps the previous subject. */
    private fun priorExchangeBlock(prompt: String): String? {
        val earlier = earlierExchange() ?: return null
        val retrievalQuestion = RagRetriever.retrievalQuestion(prompt, earlier.first, earlier.second)
        if (retrievalQuestion == prompt) return null
        return buildString {
            append("Earlier question: ").append(earlier.first.take(240))
            if (earlier.second.isNotBlank()) {
                append("\nEarlier answer: ").append(earlier.second.take(280))
            }
        }
    }

    /** The question alone, so the first tokens do not wait on the library. */
    private fun ownAnswerPrompt(prompt: String): String {
        val (text, _) = RagRetriever.buildPrompt(
            prompt,
            emptyList(),
            priorExchange = priorExchangeBlock(prompt),
        )
        return text
    }

    /**
     * One later pass over the passages. The draft stays in the prompt so the
     * model can keep an answer the files agree with, or correct it.
     */
    private fun revisionPrompt(prompt: String, hits: List<RagHit>, draft: String): String {
        val budget = com.example.arkmobile.ai.resource.AIResourceManager.retrievalPromptChars(this)
        val (base, _) = RagRetriever.buildPrompt(
            prompt,
            hits,
            budget,
            priorExchangeBlock(prompt),
        )
        val clipped = draft.trim().take(480)
        if (clipped.isEmpty()) return base
        return base +
            "\n\nDraft answer already shown to the user:\n" +
            clipped +
            "\n\nUpdate that draft. Keep it when the library passages agree. " +
            "Change it where those passages correct it or add a specific fact. " +
            "Do not add or keep a Bible quotation unless the user asked about the Bible or a verse. " +
            "Do not mention the draft."
    }

    private fun retrieveLibraryHits(prompt: String): List<RagHit> {
        return try {
            val earlier = earlierExchange()
            val retrievalQuestion = RagRetriever.retrievalQuestion(
                prompt,
                earlier?.first,
                earlier?.second,
            )
            val plantIntent = PlantIntent.isPlantQuestion(retrievalQuestion)
            val prior = priorExchangeBlock(prompt)
            val promptBudget = com.example.arkmobile.ai.resource.AIResourceManager.retrievalPromptChars(this)
            RagRetriever.mergeSources(
                RagRetriever.retrieve(applicationContext, storageManager.libraryDir, retrievalQuestion)
                    .filter { hit -> plantIntent || !hit.source.startsWith(PlantDatabase.FILE_NAME) },
                retrievalQuestion,
                maxPromptChars = promptBudget,
                priorExchange = prior,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        } catch (_: LinkageError) {
            emptyList()
        }
    }

    /** Quotes and the tappable Sources line. A PDF opens on the cited page. */
    private suspend fun appendSourceCitations(
        aiMessage: ChatMessage,
        aiMessageIndex: Int,
        prompt: String,
        hits: List<RagHit>,
        imageHit: RagHit?,
    ) {
        if (isDestroyed || hits.isEmpty()) return
        val terms = RagRetriever.termsOf(prompt)
        val primaryHit = imageHit ?: hits.firstOrNull()
        val primaryText = primaryHit?.let { hit ->
            withContext(Dispatchers.IO) {
                RagRetriever.pageText(applicationContext, storageManager.libraryDir, hit)
            }
        } ?: ""
        val quotes = IdentifyScoring.chatSourceQuotes(primaryText, terms)
        val sections = quotes.joinToString("\n") { "\"$it\"" }
        val orderedHits = buildList {
            primaryHit?.let { add(it) }
            hits.filter { it !== primaryHit }.forEach { add(it) }
        }
        val chatLinks = RagRetriever.sourceCitations(orderedHits)
        val sourceLine = RagRetriever.sourceLine(chatLinks)
        if (sections.isBlank() && sourceLine.isEmpty()) return
        aiMessage.text = buildString {
            append(aiMessage.text.trimEnd())
            if (sections.isNotBlank()) {
                append("\n\nFrom the sources:\n").append(sections)
            }
            if (sourceLine.isNotEmpty()) {
                append("\n\n").append(sourceLine)
            }
        }
        aiMessage.sourceLinks = chatLinks
        chatAdapter.notifyItemChanged(aiMessageIndex, ChatAdapter.PAYLOAD_TEXT)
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

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = updateNetworkIndicator()
        override fun onLost(network: Network) = updateNetworkIndicator()
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) =
            updateNetworkIndicator()
    }

    /** Online/offline label next to the model load state in the status card. */
    private fun updateNetworkIndicator() {
        lifecycleScope.launch(Dispatchers.Main) {
            if (isDestroyed) return@launch
            val manager = getSystemService(ConnectivityManager::class.java)
            val online = manager?.activeNetwork?.let { network ->
                manager.getNetworkCapabilities(network)?.let { caps ->
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                }
            } == true
            val label = findViewById<TextView>(R.id.tv_network_state) ?: return@launch
            label.text = getString(if (online) R.string.ai_network_online else R.string.ai_network_offline)
            label.setTextColor(
                ContextCompat.getColor(
                    this@AiChatActivity,
                    if (online) R.color.field_green else R.color.red_accent,
                ),
            )
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
            level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL
        ) {
            localAiManager.releaseIfIdle()
        }
    }

    override fun onDestroy() {
        runCatching {
            getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(networkCallback)
        }
        plantWebJob?.cancel()
        identifyJob?.cancel()
        suppressLibraryRevision = true
        librarySearch?.cancel()
        generating = false
        // onStop already unloads the chat engine when the user leaves AI Chat.
        // Downloads keep running. Cancel a reply that is still on this screen.
        localAiManager.cancelGeneration()
        // The vision model is only used from this screen; release its ~2.6 GB
        // engine when the user leaves instead of holding it for the process.
        GemmaVisionDescriber.releaseEngine()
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
        findViewById<TextView>(R.id.tv_chat_header).setTextColor(accentColor)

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

        findViewById<TextView>(R.id.tv_ai_download_progress)?.setTextColor(accentColor)
        findViewById<ProgressBar>(R.id.progress_ai_model_download)?.apply {
            progressTintList = ColorStateList.valueOf(accentColor)
            indeterminateTintList = ColorStateList.valueOf(accentColor)
        }
        findViewById<MaterialButton>(R.id.btn_download_ai_model)?.apply {
            setTextColor(accentColor)
            strokeColor = ColorStateList.valueOf(accentColor)
        }
        findViewById<MaterialButton>(R.id.btn_download_identify_requirements)?.apply {
            setTextColor(accentColor)
            strokeColor = ColorStateList.valueOf(accentColor)
        }
        findViewById<TextView>(R.id.tv_identify_model_status)?.setTextColor(accentColor)
        findViewById<TextView>(R.id.tv_identify_identifier_status)?.setTextColor(accentColor)
        listOf(R.id.progress_identify_model, R.id.progress_identify_identifier).forEach { id ->
            findViewById<ProgressBar>(id)?.apply {
                progressTintList = ColorStateList.valueOf(accentColor)
                indeterminateTintList = ColorStateList.valueOf(accentColor)
            }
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
            levelName = "Fast & Compact (0.6B)",
            modelFileName = "Qwen3-0.6B.litertlm",
            sizeMB = "585 MB",
            ramRequired = "3+ GB RAM",
            description = "Compact & fast response. Ideal for older devices or low RAM.",
            downloadUrl = "https://huggingface.co/litert-community/Qwen3-0.6B/resolve/main/Qwen3-0.6B.litertlm",
            expectedSizeBytes = 613_722_264L,
        ),
    )

    companion object {
        private const val EXTRA_RED_FILTER_ACTIVE = "extra_red_filter_active"
        private const val EXTRA_IDENTIFY_PHOTO = "extra_identify_photo"
        private const val EXTRA_IDENTIFY_MODE = "extra_identify_mode"
        private const val MAX_HISTORY_MESSAGES = 200
        private const val MAX_HISTORY_TEXT_CHARS = 20_000
        private const val MAX_HISTORY_FILE_CHARS = 1_000_000
        private const val STATE_IDENTIFY_MODE = "state_identify_mode"
        private const val STATE_MODEL_CARD_EXPANDED = "state_model_card_expanded"
        private const val STATE_PLANT_HINT = "state_plant_download_hint"
        private const val STATE_PENDING_IDENTIFY_PHOTO = "state_pending_identify_photo"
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

