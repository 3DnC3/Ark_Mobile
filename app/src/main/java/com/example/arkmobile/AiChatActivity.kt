package com.example.arkmobile

import android.Manifest
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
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
import android.view.LayoutInflater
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
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.PopupMenu
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.arkmobile.ai.LiteRtChatCatalog
import com.example.arkmobile.ai.LiteRtModelRegistry
import com.example.arkmobile.ai.VisionCompanion
import com.example.arkmobile.ai.resource.DeviceCapabilityDetector
import com.example.arkmobile.ai.resource.PowerResourceManager
import androidx.lifecycle.Lifecycle
import com.example.arkmobile.identify.CapturedPlantPhoto
import com.example.arkmobile.identify.GemmaVisionDescriber
import com.example.arkmobile.identify.GuidedPlantIdentifyActivity
import com.example.arkmobile.identify.IdentifyCameraActivity
import com.example.arkmobile.identify.IdentifyEntry
import com.example.arkmobile.identify.IdentifyResult
import com.example.arkmobile.identify.IdentifyScoring
import com.example.arkmobile.identify.PlantContext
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

class AiChatActivity : ArkActivity() {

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

    private enum class CameraPurpose { IDENTIFY, VISION }

    private var cameraPurpose = CameraPurpose.IDENTIFY

    private val cameraPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val purpose = cameraPurpose
        if (!granted) {
            if (purpose == CameraPurpose.VISION) {
                showVisionBanner(null)
                TopToast.makeText(this, R.string.vision_camera_denied, Toast.LENGTH_LONG).show()
            } else {
                showPhotoMissing()
            }
            return@registerForActivityResult
        }
        if (purpose == CameraPurpose.VISION) openVisionCamera() else launchIdentifyCamera()
    }

    private var plantImportJob: Job? = null
    private var plantWebJob: Job? = null
    private var plantModelError: String? = null
    private var pendingChatImage: String? = null
    private var visionBanner: String? = null
    private var visionUseWarned = false
    private var visionOfferDialog: AlertDialog? = null
    /** Verified primary models before the download that is starting. -1 when unknown. */
    private var primariesVerifiedBeforeDownload = -1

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
    private val chatImagePicker = registerForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) {
            showVisionBanner(null)
            return@registerForActivityResult
        }
        prepareVisionAttachment(null, uri)
    }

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

    private val guidedIdentifyLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode != RESULT_OK) return@registerForActivityResult
        val photos = GuidedPlantIdentifyActivity.parsePhotos(result.data)
        val context = GuidedPlantIdentifyActivity.parseContext(result.data)
        if (photos.isEmpty()) return@registerForActivityResult
        startGuidedIdentification(photos, context)
    }

    private val visionCameraLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val path = result.data?.getStringExtra(IdentifyCameraActivity.EXTRA_PHOTO_PATH)
        if (result.resultCode != RESULT_OK || path.isNullOrBlank() ||
            !File(path).let { it.isFile && it.length() > 0L }
        ) {
            showVisionBanner(null)
            return@registerForActivityResult
        }
        prepareVisionAttachment(File(path))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_ai_chat)

        localAiManager = LocalAiManager.shared(this)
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
                    showIdentifyModeChooser()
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
            localAiManager.switchMessage.collect { message ->
                if (message.isNullOrBlank() || isDestroyed) return@collect
                localAiManager.consumeSwitchMessage()
                showModelNotice(message)
                renderModelMenu()
                updateChatImageButton()
            }
        }
        lifecycleScope.launch {
            localAiManager.visionLoaded.collect {
                if (isDestroyed) return@collect
                renderModelMenu()
                updateChatImageButton()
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
        // Background indexing and heavy maintenance defer while the assistant
        // is on screen. The model itself is never unloaded by Power Options.
        PowerResourceManager.setForegroundAiActive(true)
        if (!identifyMode) {
            localAiManager.start()
            maybeShowPendingVisionOffer()
        }
        updateChatImageButton()
    }

    override fun onStop() {
        PowerResourceManager.setForegroundAiActive(false)
        // Rotation keeps the engine. Leaving AI Chat frees it unless the
        // user chose to keep the model loaded in AI & Model Settings.
        if (!identifyMode && !isChangingConfigurations && !chatSettings().keepAiModelLoaded) {
            localAiManager.unload()
        }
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
        // Saving disabled: remove stale transcripts and start with a blank chat.
        if (!chatSettings().saveChatHistory) {
            withContext(Dispatchers.IO) { AiStorage.clearChatHistory(applicationContext) }
            return
        }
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
                visionAnalysis = item.optString("visionAnalysis").takeIf { it.isNotBlank() },
            )
        }
        return loaded
    }

    private fun saveChatHistory() {
        // Resolve the mode-specific path on the caller thread: identifyMode
        // can change before the queued IO write runs.
        val file = chatHistoryFile()
        if (!chatSettings().saveChatHistory) {
            // Do not persist new messages; also remove anything saved earlier.
            historyScope.launch {
                runCatching {
                    file.delete()
                    File(file.parentFile, "${file.name}.tmp").delete()
                }
            }
            return
        }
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
            snapshot += message.copy(
                text = message.text.take(MAX_HISTORY_TEXT_CHARS),
                visionAnalysis = message.visionAnalysis?.take(MAX_VISION_ANALYSIS_CHARS),
                stillWorking = false,
                searchingMoreInfo = false,
            )
        }
        snapshot.reverse()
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
                            .put("visionAnalysis", message.visionAnalysis ?: "")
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
        btnCamera.setOnClickListener { showIdentifyModeChooser() }
        findViewById<MaterialButton>(R.id.btn_download_plant_db)
            ?.setOnClickListener { startPlantDatabaseDownload() }
        findViewById<MaterialButton>(R.id.btn_download_identify_requirements)
            ?.setOnClickListener {
                runCatching { startIdentifyRequirementsDownload() }
                    .onFailure { error ->
                        Timber.e(error, "Identify model download could not start")
                        TopToast.makeText(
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
                        localAiManager.clearConversation()
                        // Delete the persisted history too, or the cleared
                        // chat reappears on the next app start.
                        val historyFile = chatHistoryFile()
                        historyScope.launch {
                            runCatching {
                                historyFile.delete()
                                File(historyFile.parentFile, "${historyFile.name}.tmp").delete()
                            }
                        }
                        TopToast.makeText(this, getString(R.string.ai_menu_chat_cleared), Toast.LENGTH_SHORT).show()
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
        findViewById<View>(R.id.layout_card_header)?.setOnClickListener {
            isModelCardExpanded = !isModelCardExpanded
            renderModelMenu()
        }
        findViewById<MaterialButton>(R.id.btn_chat_camera)?.setOnClickListener {
            launchVisionCamera()
        }
        findViewById<MaterialButton>(R.id.btn_chat_image)?.setOnClickListener {
            launchVisionPicker()
        }
        val menu = findViewById<View>(R.id.layout_model_menu)
        menu?.visibility = if (isModelCardExpanded) View.VISIBLE else View.GONE
        updateModelControls()
        renderModelMenu()
    }

    private fun updateModelControls() {
        val anyInstalled = LiteRtChatCatalog.primaryModels().any { model ->
            LiteRtModelRegistry.isVerified(storageManager.modelsDir, model)
        }
        val status = localAiManager.getModelStatus()
        val downloading = modelDownloadRunning || ChatModelDownload.isRunning()
        val progressText = findViewById<TextView>(R.id.tv_ai_download_progress)
        val showProgress = !identifyMode && !anyInstalled &&
            (downloading || status is AiModelStatus.Loading ||
                progressText?.visibility == View.VISIBLE)
        findViewById<View>(R.id.layout_ai_download_top)?.visibility =
            if (showProgress) View.VISIBLE else View.GONE
        refreshIdentifyRequirements()
        updateChatImageButton()
    }

    /** Identify screen: downloads only the OpenPlants plant identifier.
     *  The normal Chat LLM is never required for plant identification. */
    private fun startIdentifyRequirementsDownload() {
        if (!identifyMode) return
        if (!PlantIdentificationManager(this).isInstalled() && !PlantModelTransfer.isRunning()) {
            startPlantModelDownload()
        }
        refreshIdentifyRequirements()
    }

    private fun startModelDownload(model: LiteRtChatCatalog.Model) {
        if (ChatModelDownload.isRunning() && ChatModelDownload.ui.value.fileName != model.fileName) {
            TopToast.makeText(this, R.string.model_download_busy, Toast.LENGTH_LONG).show()
            return
        }
        if (!model.specialist) {
            primariesVerifiedBeforeDownload = LiteRtChatCatalog.primaryModels().count { primary ->
                LiteRtModelRegistry.isVerified(storageManager.modelsDir, primary)
            }
        }
        val started = ChatModelDownload.start(this, model)
        val ui = ChatModelDownload.ui.value
        if (!started) {
            TopToast.makeText(
                this,
                ui.message.ifBlank { getString(R.string.model_download_busy) },
                Toast.LENGTH_LONG,
            ).show()
            renderModelMenu()
            return
        }
        if (ui.finished && !ui.running) {
            onCatalogDownloadReady(model)
            renderModelMenu()
            updateModelControls()
            return
        }
        modelDownloadRunning = true
        if (!identifyMode) {
            val progressBar = findViewById<ProgressBar>(R.id.progress_ai_model_download)
            val tvProgress = findViewById<TextView>(R.id.tv_ai_download_progress)
            progressBar?.visibility = View.VISIBLE
            tvProgress?.visibility = View.VISIBLE
            progressBar?.isIndeterminate = true
            tvProgress?.text = getString(R.string.ai_download_connecting)
        }
        updateModelControls()
        renderModelMenu()
    }

    private fun showModelDownload(ui: ChatModelDownload.Ui, justFinished: Boolean, justFailed: Boolean) {
        if (isDestroyed) return
        modelDownloadRunning = ui.running
        if (!identifyMode) {
            val progressBar = findViewById<ProgressBar>(R.id.progress_ai_model_download)
            val tvProgress = findViewById<TextView>(R.id.tv_ai_download_progress)
            if (ui.running) {
                progressBar?.visibility = View.VISIBLE
                tvProgress?.visibility = View.VISIBLE
                val known = ui.totalBytes > 0L
                progressBar?.isIndeterminate = !known
                if (known) progressBar?.progress = ui.percent
                val writtenMb = (ui.writtenBytes / (1024 * 1024)).toInt()
                val totalMb = (ui.totalBytes / (1024 * 1024)).toInt()
                tvProgress?.text = when {
                    ui.message == ChatModelDownload.CHECKING_MESSAGE -> ui.message
                    !known -> getString(R.string.ai_download_connecting)
                    else -> getString(R.string.ai_downloading_progress, ui.percent, writtenMb, totalMb)
                }
            } else if (justFailed) {
                progressBar?.visibility = View.GONE
                tvProgress?.visibility = View.VISIBLE
                tvProgress?.text = getString(R.string.ai_download_failed, ui.message)
                TopToast.makeText(this, getString(R.string.ai_download_failed, ui.message), Toast.LENGTH_LONG).show()
            } else if (justFinished) {
                progressBar?.visibility = View.GONE
                tvProgress?.visibility = View.GONE
                val model = LiteRtChatCatalog.byFileName(ui.fileName)
                if (model != null) onCatalogDownloadReady(model)
            }
        }
        updateModelControls()
        refreshIdentifyRequirements()
        refreshModelHeader(localAiManager.getModelStatus())
        renderModelMenu()
    }

    private fun showPlantModelTransfer(ui: PlantModelTransfer.Ui, justFinished: Boolean) {
        if (isDestroyed || !identifyMode) return
        identifierDownloadRunning = ui.running
        if (ui.running) {
            showPlantModelProgress(ui.percent, ui.written, ui.total)
        } else if (justFinished) {
            plantModelError = null
            TopToast.makeText(this, R.string.plant_model_downloaded, Toast.LENGTH_SHORT).show()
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

        val isLoaded = status is AiModelStatus.Ready && status.isLoaded && visionBanner.isNullOrBlank()
        val isLoading = status is AiModelStatus.Loading || !visionBanner.isNullOrBlank()
        val indicatorColor = ContextCompat.getColor(
            this,
            when {
                isLoaded -> R.color.field_green
                isLoading -> R.color.amber_accent
                else -> R.color.red_accent
            },
        )
        dotView?.backgroundTintList = ColorStateList.valueOf(indicatorColor)
        tvLoadState?.text = visionBanner ?: getString(
            when {
                isLoaded -> R.string.ai_status_loaded
                isLoading -> R.string.ai_status_loading
                else -> R.string.ai_status_unloaded
            },
        )
        tvLoadState?.setTextColor(indicatorColor)
        refreshModelHeader(status)
        updateModelControls()
        renderModelMenu()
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
        val attachedImage = if (identifyMode || !visionControlsAvailable()) null else pendingChatImage
        if (attachedImage != null) {
            val text = promptText.ifBlank { getString(R.string.chat_image_prompt) }
            if (!confirmVisionMemory(text, attachedImage)) return
            etInput.setText("")
            pendingChatImage = null
            updateChatImageButton()
            sendPrompt(text, attachedImage)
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
                    applyIdentifyResult(aiMessage, result)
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

    private fun startGuidedIdentification(
        photos: List<CapturedPlantPhoto>,
        context: PlantContext?,
    ) {
        if (isDestroyed || !::chatAdapter.isInitialized || photos.isEmpty()) return
        val viewsText = photos.joinToString(", ") { it.viewType.displayName }
        val contextPart = context?.takeIf { !it.isEmpty() }?.let { "\nContext: ${it.summaryLine()}" }.orEmpty()
        val preprompt = getString(R.string.identify_preprompt)
        val userSummary = "$preprompt Guided session (${photos.size} photos: $viewsText)$contextPart"
        val userMessage = ChatMessage(MessageSender.USER, userSummary, photos.first().path)
        val aiMessage = ChatMessage(MessageSender.AI, "...")
        val generation = beginIdentifyTurn(listOf(userMessage, aiMessage))
        val aiMessageIndex = 1
        findViewById<RecyclerView>(R.id.rv_chat_messages)?.scrollToPosition(aiMessageIndex)
        setSearching(active = true)
        identifyJob = lifecycleScope.launch(Dispatchers.Main) {
            try {
                localAiManager.identifySession(
                    photos = photos,
                    description = null,
                    context = context,
                ).collect { result ->
                    if (isDestroyed || generation != identifyGeneration) return@collect
                    applyIdentifyResult(aiMessage, result)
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

    private fun showIdentifyModeChooser() {
        if (!identifyMode || isDestroyed || isFinishing) return
        val options = arrayOf(
            getString(R.string.identify_mode_quick),
            getString(R.string.identify_mode_guided),
        )
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.identify_mode_title)
            .setItems(options) { _, which ->
                if (which == 0) {
                    launchIdentifyCamera()
                } else {
                    launchGuidedIdentify()
                }
            }
            .setNegativeButton(R.string.identify_cancel_button, null)
            .create()
        dialog.setOnShowListener {
            dialog.window?.let { window ->
                ScreenDisplay.apply(
                    window,
                    SettingsManager(this),
                    isRedFilterActive,
                    ContextCompat.getColor(this, R.color.bg_dark),
                )
            }
        }
        dialog.show()
    }

    private fun launchGuidedIdentify() {
        if (!identifyMode) return
        try {
            guidedIdentifyLauncher.launch(
                GuidedPlantIdentifyActivity.createIntent(this, isRedFilterActive),
            )
        } catch (_: Exception) {
            TopToast.makeText(this, R.string.identify_no_camera, Toast.LENGTH_LONG).show()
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

    private fun applyIdentifyResult(aiMessage: ChatMessage, result: IdentifyResult) {
        // Names already written into the answer become the tappable text.
        // Only labels that are missing from the answer get a Sources line.
        val extra = result.links.filter { link -> !result.message.contains(link.label) }
        val sourceLine = if (extra.isNotEmpty()) {
            "Sources: " + extra.joinToString("; ") { it.label }
        } else {
            ""
        }
        aiMessage.text = result.message + if (sourceLine.isNotEmpty()) "\n\n$sourceLine" else ""
        aiMessage.sourceLinks = result.links
        aiMessage.imagePath = result.imagePath
        aiMessage.imageLink = result.imageLink
    }

    private fun sendPrompt(prompt: String, imagePath: String? = null) {
        if (generating && !identifyMode) return
        if (identifyMode) {
            sendLibraryAnswer(prompt)
            return
        }
        // Add User Message
        messages.add(ChatMessage(MessageSender.USER, prompt, imagePath))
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
        if (imagePath == null && !useAttached && isGreetingPrompt(prompt)) {
            aiMessage.stillWorking = false
            aiMessage.text = getString(R.string.ai_greeting_reply)
            chatAdapter.notifyItemChanged(aiMessageIndex, ChatAdapter.PAYLOAD_TEXT)
            return
        }
        setGenerating(true)
        suppressLibraryRevision = false
        val searchMode = chatSettings().aiLibrarySearchMode
        lifecycleScope.launch(Dispatchers.Main) {
            // MODEL_AND_LIBRARY searches while the model answers, then appends
            // new facts. LIBRARY_FIRST waits for passages before answering.
            // MODEL_ONLY skips the library entirely.
            val search = if (useAttached || searchMode == AiLibrarySearchMode.MODEL_ONLY) {
                null
            } else {
                async(Dispatchers.IO) { retrieveLibraryHits(prompt) }.also { librarySearch = it }
            }
            try {
                val visionContext = if (imagePath != null) {
                    val produced = collectVisionAnalysis(imagePath, prompt, userIndex, aiMessage, aiMessageIndex)
                    if (produced == null) {
                        search?.cancel()
                        return@launch
                    }
                    produced
                } else {
                    latestVisionContext()
                }
                if (imagePath != null && !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                    search?.cancel()
                    aiMessage.stillWorking = false
                    aiMessage.text = getString(R.string.vision_screen_closed)
                    chatAdapter.notifyItemChanged(aiMessageIndex, ChatAdapter.PAYLOAD_TEXT)
                    saveChatHistory()
                    return@launch
                }
                if (imagePath != null) {
                    val generatingLabel = getString(R.string.vision_stage_generating)
                    showVisionBanner(generatingLabel)
                    aiMessage.text = generatingLabel
                    chatAdapter.notifyItemChanged(aiMessageIndex, ChatAdapter.PAYLOAD_TEXT)
                }
                val preloadedHits: List<RagHit> = if (searchMode == AiLibrarySearchMode.LIBRARY_FIRST && search != null) {
                    try {
                        search.await()
                    } catch (cancelled: CancellationException) {
                        if (!isActive || !suppressLibraryRevision) throw cancelled
                        return@launch
                    }
                } else {
                    emptyList()
                }
                if (isDestroyed) return@launch
                val firstPrompt = when {
                    useAttached -> VisionCompanion.appendToPrompt(
                        ZimText.prompt(attached.orEmpty(), prompt),
                        visionContext,
                    )
                    searchMode == AiLibrarySearchMode.LIBRARY_FIRST && preloadedHits.isNotEmpty() ->
                        VisionCompanion.appendToPrompt(
                            libraryFirstPrompt(prompt, preloadedHits),
                            visionContext,
                        )
                    else -> VisionCompanion.appendToPrompt(ownAnswerPrompt(prompt), visionContext)
                }
                val first = streamAnswer(
                    aiMessage,
                    aiMessageIndex,
                    firstPrompt,
                    replaceExisting = false,
                )
                if (isDestroyed) return@launch
                if (searchMode == AiLibrarySearchMode.LIBRARY_FIRST) {
                    if (first == StreamKind.Completed && !suppressLibraryRevision &&
                        preloadedHits.isNotEmpty()
                    ) {
                        val imageHit = applyImageHit(aiMessage, aiMessageIndex, preloadedHits)
                        if (chatSettings().aiShowSourceCitations) {
                            appendSourceCitations(
                                aiMessage,
                                aiMessageIndex,
                                prompt,
                                preloadedHits,
                                imageHit,
                            )
                        }
                    }
                    return@launch
                }
                if (first != StreamKind.Completed || suppressLibraryRevision) {
                    search?.cancel()
                    return@launch
                }
                if (search != null) {
                    aiMessage.searchingMoreInfo = true
                    chatAdapter.notifyItemChanged(aiMessageIndex, ChatAdapter.PAYLOAD_TEXT)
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
                val imageHit = applyImageHit(aiMessage, aiMessageIndex, hits)
                val draft = aiMessage.text.takeIf { it.isNotBlank() && it != "..." }.orEmpty()
                if (!aiMessage.searchingMoreInfo) {
                    aiMessage.searchingMoreInfo = true
                    chatAdapter.notifyItemChanged(aiMessageIndex, ChatAdapter.PAYLOAD_TEXT)
                }
                val revised = streamAnswer(
                    aiMessage,
                    aiMessageIndex,
                    VisionCompanion.appendToPrompt(revisionPrompt(prompt, hits, draft), visionContext),
                    replaceExisting = false,
                    originalToAppend = draft,
                )
                if (!isDestroyed && !suppressLibraryRevision &&
                    (revised == StreamKind.Completed || revised == StreamKind.Failed) &&
                    chatSettings().aiShowSourceCitations
                ) {
                    appendSourceCitations(aiMessage, aiMessageIndex, prompt, hits, imageHit)
                }
            } finally {
                showVisionBanner(null)
                if (librarySearch === search) librarySearch = null
                if (!isDestroyed) {
                    aiMessage.stillWorking = false
                    aiMessage.searchingMoreInfo = false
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
     * Streams one model reply into [aiMessage]. When [originalToAppend] is
     * non-null, the answer already in the bubble stays untouched and only
     * text beyond it is appended, starting on a new line.
     */
    private suspend fun streamAnswer(
        aiMessage: ChatMessage,
        aiMessageIndex: Int,
        promptText: String,
        replaceExisting: Boolean,
        originalToAppend: String? = null,
    ): StreamKind {
        val answer = StringBuilder()
        val channels = linkedMapOf<String, StringBuilder>()
        val kept = if (replaceExisting) aiMessage.text else null
        val original = originalToAppend?.trimEnd()?.takeIf { it.isNotEmpty() }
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
                    aiMessage.searchingMoreInfo = false
                    aiMessage.text = when {
                        original != null -> original
                        answer.isBlank() && !kept.isNullOrBlank() && kept != "..." -> kept
                        else -> getString(
                            R.string.setting_ai_missing,
                            AppConstants.AI_MODEL_FILENAME,
                            storageManager.modelsDir.absolutePath,
                        )
                    }
                }
                AiResponseEvent.Stopped -> {
                    kind = StreamKind.Stopped
                    aiMessage.searchingMoreInfo = false
                    val partial = renderResponse(channels, answer)
                    val stopped = getString(R.string.ai_response_stopped)
                    aiMessage.text = when {
                        original != null -> {
                            val addition = ChatAnswerMerge.additionalOnly(original, partial)
                            if (addition.isNotBlank()) {
                                original + "\n" + addition + "\n\n" + stopped
                            } else {
                                original + "\n\n" + stopped
                            }
                        }
                        partial.isNotBlank() -> partial + "\n\n" + stopped
                        !kept.isNullOrBlank() && kept != "..." -> kept.trimEnd() + "\n\n" + stopped
                        else -> stopped
                    }
                }
                is AiResponseEvent.Failed -> {
                    val nothingNew = answer.isBlank()
                    val emptyModel = nothingNew &&
                        event.message.contains("no response", ignoreCase = true)
                    if (original != null) {
                        // Keep the first answer intact if the library pass adds
                        // nothing or fails; any streamed addition is already shown.
                        aiMessage.searchingMoreInfo = false
                        kind = StreamKind.Failed
                    } else if (replaceExisting && nothingNew && !kept.isNullOrBlank() && kept != "...") {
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
                if (original != null) {
                    val addition = ChatAnswerMerge.additionalOnly(original, rendered)
                    if (addition.isNotEmpty()) {
                        aiMessage.text = original + "\n" + addition
                        aiMessage.searchingMoreInfo = false
                        // Stop the placeholder dots once the addition streams.
                        aiMessage.stillWorking = false
                    }
                } else if (rendered.isNotEmpty() && (started || !replaceExisting)) {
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
                    applyIdentifyResult(aiMessage, result)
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
        cameraPurpose = CameraPurpose.IDENTIFY
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted) {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
            return
        }
        try {
            identifyCameraLauncher.launch(IdentifyCameraActivity.createIntent(this))
        } catch (_: Exception) {
            TopToast.makeText(this, R.string.identify_no_camera, Toast.LENGTH_LONG).show()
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
     * Center Identify control. Stays only while the optional OpenPlants
     * plant identifier is not installed; never depends on the Chat LLM.
     */
    private fun refreshIdentifyRequirements() {
        val layout = findViewById<View>(R.id.layout_identify_requirements) ?: return
        if (!identifyMode) {
            layout.visibility = View.GONE
            return
        }
        val identifierReady = PlantIdentificationManager(this).isInstalled()
        if (identifierReady) {
            layout.visibility = View.GONE
            return
        }
        layout.visibility = View.VISIBLE
        val btn = findViewById<MaterialButton>(R.id.btn_download_identify_requirements) ?: return
        val identifierBusy = identifierDownloadRunning || PlantModelTransfer.isRunning()
        btn.isEnabled = !identifierBusy
        btn.text = getString(
            if (identifierBusy) {
                R.string.plant_model_downloading
            } else {
                R.string.plant_model_download_button
            },
        )
        findViewById<ProgressBar>(R.id.progress_identify_model)?.visibility = View.GONE
        findViewById<TextView>(R.id.tv_identify_model_status)?.visibility = View.GONE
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
            !plantModelError.isNullOrBlank() -> {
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
                    TopToast.makeText(this@AiChatActivity, R.string.plant_db_downloaded, Toast.LENGTH_SHORT).show()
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
                    TopToast.makeText(this@AiChatActivity, R.string.plant_db_downloaded, Toast.LENGTH_SHORT).show()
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
                    TopToast.makeText(this@AiChatActivity, R.string.plant_db_downloaded, Toast.LENGTH_SHORT).show()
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
     * One later pass over the passages. The first answer stays in the bubble,
     * so this asks only for facts the draft does not already contain.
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
            "\n\nAnswer already shown to the user:\n" +
            clipped +
            "\n\nWrite ONLY new facts from the passages above that are not already in the answer. " +
            "Do not repeat, restate, or rewrite the answer or any sentence already shown. " +
            "Start directly with the additional information on a new line. " +
            "If the passages add nothing new, reply with nothing. " +
            "Do not mention the answer above. " +
            "Do not add or keep a Bible quotation unless the user asked about the Bible or a verse."
    }

    /** Attaches a matching library picture to the answer and returns the hit. */
    private fun applyImageHit(
        aiMessage: ChatMessage,
        aiMessageIndex: Int,
        hits: List<RagHit>,
    ): RagHit? {
        val imageHit = hits.firstOrNull { it.imagePath != null } ?: return null
        val imageFile = imageHit.imagePath
        if (imageFile != null && File(imageFile).isFile) {
            aiMessage.imagePath = imageFile
            aiMessage.imageLink = RagRetriever.sourceCitations(listOf(imageHit)).firstOrNull()
            chatAdapter.notifyItemChanged(aiMessageIndex, ChatAdapter.PAYLOAD_TEXT)
        }
        return imageHit
    }

    /** Prompt for Library-first mode: matching passages go in before the model answers. */
    private fun libraryFirstPrompt(prompt: String, hits: List<RagHit>): String {
        val budget = com.example.arkmobile.ai.resource.AIResourceManager.retrievalPromptChars(this)
        val (text, _) = RagRetriever.buildPrompt(
            prompt,
            hits,
            budget,
            priorExchangeBlock(prompt),
        )
        return text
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
        PowerResourceManager.setForegroundAiActive(false)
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
        findViewById<ImageView>(R.id.iv_model_dropdown)?.imageTintList = ColorStateList.valueOf(accentColor)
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
        listOf(R.id.btn_chat_image, R.id.btn_chat_camera).forEach { id ->
            findViewById<MaterialButton>(id)?.apply {
                setBackgroundColor(cardBgColor)
                setTextColor(accentColor)
                strokeColor = ColorStateList.valueOf(accentColor)
                iconTint = ColorStateList.valueOf(accentColor)
            }
        }

        findViewById<TextView>(R.id.tv_ai_download_progress)?.setTextColor(accentColor)
        findViewById<ProgressBar>(R.id.progress_ai_model_download)?.apply {
            progressTintList = ColorStateList.valueOf(accentColor)
            indeterminateTintList = ColorStateList.valueOf(accentColor)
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

    private fun refreshModelHeader(status: AiModelStatus) {
        val label = findViewById<TextView>(R.id.tv_status_label) ?: return
        visionBanner?.let { banner ->
            label.text = banner
            return
        }
        val download = ChatModelDownload.ui.value
        if (download.running) {
            val name = LiteRtChatCatalog.byFileName(download.fileName)?.displayName ?: download.fileName
            val progress = when {
                download.message == ChatModelDownload.CHECKING_MESSAGE -> download.message
                download.totalBytes > 0L -> "${download.percent}%"
                else -> getString(R.string.ai_download_connecting)
            }
            label.text = "$name · $progress"
            return
        }
        val activeName = when {
            status is AiModelStatus.Ready && status.isLoaded ->
                LiteRtChatCatalog.byFileName(status.modelFile.name)?.displayName
            status is AiModelStatus.Loading ->
                LiteRtChatCatalog.byFileName(localAiManager.selectedModelFileName)?.displayName
            else -> null
        }
        label.text = if (activeName.isNullOrBlank()) {
            getString(R.string.label_local_ai_status)
        } else {
            getString(R.string.model_status_with_name, activeName)
        }
    }

    private fun renderModelMenu() {
        val menu = findViewById<LinearLayout>(R.id.layout_model_menu) ?: return
        findViewById<ImageView>(R.id.iv_model_dropdown)?.rotation =
            if (isModelCardExpanded) 180f else 0f
        if (!isModelCardExpanded || identifyMode) {
            menu.visibility = View.GONE
            return
        }
        menu.visibility = View.VISIBLE
        menu.removeAllViews()
        val snapshot = DeviceCapabilityDetector.snapshot(this)
        val recommended = LiteRtChatCatalog.bestFit(snapshot.totalRamBytes)
        val status = localAiManager.getModelStatus()
        val loadedName = (status as? AiModelStatus.Ready)?.takeIf { it.isLoaded }?.modelFile?.name
        val loadingName = if (status is AiModelStatus.Loading) localAiManager.selectedModelFileName else null
        val download = ChatModelDownload.ui.value
        val green = ContextCompat.getColor(this, R.color.field_green)
        val amber = ContextCompat.getColor(this, R.color.amber_accent)
        val red = ContextCompat.getColor(this, R.color.red_accent)
        val inflater = LayoutInflater.from(this)
        fun addRow(model: LiteRtChatCatalog.Model, parent: ViewGroup) {
            val row = inflater.inflate(R.layout.item_chat_model_option, parent, false)
            val nameView = row.findViewById<TextView>(R.id.tv_model_name)
            val metaView = row.findViewById<TextView>(R.id.tv_model_meta)
            val actionView = row.findViewById<TextView>(R.id.tv_model_action)
            val progress = row.findViewById<ProgressBar>(R.id.progress_model_row)
            val recommendedMark = model.id == recommended.id
            val title = if (recommendedMark) {
                "${model.displayName}  ${getString(R.string.model_badge_recommended)}"
            } else {
                model.displayName
            }
            val span = SpannableString(title)
            if (recommendedMark) {
                span.setSpan(
                    ForegroundColorSpan(green),
                    model.displayName.length,
                    title.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                )
            }
            nameView.text = span
            if (model.specialist) {
                val fit = LiteRtChatCatalog.visionCompatibility(snapshot.totalRamBytes)
                val experimental = fit == LiteRtChatCatalog.VisionCompatibility.EXPERIMENTAL
                val fitLabel = getString(
                    if (experimental) R.string.model_meta_experimental else R.string.model_badge_recommended,
                )
                val meta = "${LiteRtChatCatalog.sizeLabel(model.exactBytes)} | " +
                    "${getString(R.string.vision_meta_shared)} | $fitLabel"
                val metaSpan = SpannableString(meta)
                metaSpan.setSpan(
                    ForegroundColorSpan(if (experimental) amber else green),
                    meta.length - fitLabel.length,
                    meta.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                )
                metaView.text = metaSpan
            } else {
                metaView.text = buildString {
                    append(LiteRtChatCatalog.sizeLabel(model.exactBytes))
                    append(" | ")
                    append(getString(R.string.model_meta_text))
                    if (model.experimental) {
                        append(" | ")
                        append(getString(R.string.model_meta_experimental))
                    }
                }
            }
            val verified = LiteRtModelRegistry.isVerified(storageManager.modelsDir, model)
            val partial = File(storageManager.modelsDir, "${model.fileName}.partial")
                .let { it.isFile && it.length() > 0L }
            val thisDownload = download.fileName == model.fileName
            val visionOn = chatSettings().visionEnabled
            when {
                model.specialist && localAiManager.visionLoaded.value -> {
                    actionView.text = getString(R.string.vision_state_loaded)
                    actionView.setTextColor(green)
                    progress.visibility = View.GONE
                }
                model.specialist && thisDownload && download.running -> {
                    actionView.text = when {
                        download.message == ChatModelDownload.CHECKING_MESSAGE -> download.message
                        download.totalBytes > 0L -> "${download.percent}%"
                        else -> getString(R.string.ai_download_connecting)
                    }
                    actionView.setTextColor(amber)
                    progress.visibility = View.VISIBLE
                    progress.isIndeterminate = download.totalBytes <= 0L
                    if (download.totalBytes > 0L) progress.progress = download.percent
                }
                model.specialist && thisDownload && download.failed && !verified -> {
                    actionView.text = getString(R.string.vision_state_error)
                    actionView.setTextColor(red)
                    progress.visibility = View.GONE
                }
                model.specialist && verified && visionOn -> {
                    actionView.text = getString(R.string.vision_state_ready)
                    actionView.setTextColor(green)
                    progress.visibility = View.GONE
                }
                model.specialist && verified -> {
                    actionView.text = getString(R.string.vision_state_downloaded)
                    actionView.setTextColor(amber)
                    progress.visibility = View.GONE
                }
                model.specialist && partial -> {
                    actionView.text = getString(R.string.model_action_resume)
                    actionView.setTextColor(amber)
                    progress.visibility = View.GONE
                }
                model.specialist -> {
                    actionView.text = getString(R.string.vision_state_not_downloaded)
                    actionView.setTextColor(amber)
                    progress.visibility = View.GONE
                }
                loadedName == model.fileName -> {
                    actionView.text = getString(R.string.model_badge_loaded)
                    actionView.setTextColor(green)
                    progress.visibility = View.GONE
                }
                loadingName == model.fileName -> {
                    actionView.text = getString(R.string.ai_status_loading)
                    actionView.setTextColor(amber)
                    progress.visibility = View.VISIBLE
                    progress.isIndeterminate = true
                }
                thisDownload && download.running -> {
                    actionView.text = when {
                        download.message == ChatModelDownload.CHECKING_MESSAGE -> download.message
                        download.totalBytes > 0L -> "${download.percent}%"
                        else -> getString(R.string.ai_download_connecting)
                    }
                    actionView.setTextColor(amber)
                    progress.visibility = View.VISIBLE
                    progress.isIndeterminate = download.totalBytes <= 0L
                    if (download.totalBytes > 0L) progress.progress = download.percent
                }
                thisDownload && download.failed -> {
                    actionView.text = getString(R.string.model_action_retry)
                    actionView.setTextColor(red)
                    progress.visibility = View.GONE
                }
                verified -> {
                    actionView.text = getString(R.string.model_action_load)
                    actionView.setTextColor(amber)
                    progress.visibility = View.GONE
                }
                partial -> {
                    actionView.text = getString(R.string.model_action_resume)
                    actionView.setTextColor(amber)
                    progress.visibility = View.GONE
                }
                else -> {
                    actionView.text = getString(R.string.model_action_download)
                    actionView.setTextColor(amber)
                    progress.visibility = View.GONE
                }
            }
            val click = View.OnClickListener {
                if (model.specialist) onVisionChosen(model) else onModelChosen(model)
            }
            actionView.setOnClickListener(click)
            row.setOnClickListener(click)
            parent.addView(row)
        }
        for (model in LiteRtChatCatalog.primaryModels()) {
            addRow(model, menu)
        }
        val visionBox = inflater.inflate(R.layout.item_chat_vision_box, menu, false)
        addRow(
            LiteRtChatCatalog.visionModel(),
            visionBox.findViewById(R.id.layout_vision_row),
        )
        menu.addView(visionBox)
    }

    private fun onModelChosen(model: LiteRtChatCatalog.Model) {
        val status = localAiManager.getModelStatus()
        val loaded = status is AiModelStatus.Ready &&
            status.isLoaded &&
            status.modelFile.name == model.fileName
        if (loaded) return
        if (status is AiModelStatus.Loading && localAiManager.selectedModelFileName == model.fileName) return
        val download = ChatModelDownload.ui.value
        if (download.running && download.fileName == model.fileName) return
        if (LiteRtModelRegistry.isVerified(storageManager.modelsDir, model)) {
            confirmLoad(model, afterDownload = false)
        } else {
            confirmDownload(model)
        }
    }

    private fun confirmDownload(model: LiteRtChatCatalog.Model) {
        if (ChatModelDownload.isRunning() && ChatModelDownload.ui.value.fileName != model.fileName) {
            TopToast.makeText(this, R.string.model_download_busy, Toast.LENGTH_LONG).show()
            return
        }
        showModelChoice(
            getString(
                R.string.model_download_confirm,
                model.displayName,
                LiteRtChatCatalog.sizeLabel(model.exactBytes),
            ),
            R.string.model_action_download,
        ) { startModelDownload(model) }
    }

    private fun confirmLoad(model: LiteRtChatCatalog.Model, afterDownload: Boolean) {
        val status = localAiManager.getModelStatus()
        if (status is AiModelStatus.Ready && status.isLoaded && status.modelFile.name == model.fileName) return
        val snapshot = DeviceCapabilityDetector.snapshot(this)
        val block = LiteRtChatCatalog.blockReason(model, snapshot.availableRamBytes, snapshot.lowMemory)
        if (block != null) {
            AlertDialog.Builder(this)
                .setMessage(block)
                .setPositiveButton(android.R.string.ok, null)
                .show()
            return
        }
        val current = (status as? AiModelStatus.Ready)
            ?.takeIf { it.isLoaded }
            ?.modelFile
            ?.name
            ?.let { name -> LiteRtChatCatalog.byFileName(name)?.displayName ?: name }
        val base = when {
            afterDownload -> getString(R.string.model_download_offer_load, model.displayName)
            current != null -> getString(R.string.model_load_confirm, model.displayName, current)
            else -> getString(R.string.model_load_confirm_none, model.displayName)
        }
        val warning = LiteRtChatCatalog.memoryWarning(model, snapshot.availableRamBytes, snapshot.lowMemory)
        val text = if (warning.isNullOrBlank()) base else "$base\n\n$warning"
        showModelChoice(text, R.string.model_action_load) {
            localAiManager.switchModel(model.fileName)
        }
    }

    /** Cancel, Download, and Load stay black on a white dialog. */
    private fun showModelChoice(message: CharSequence, positiveText: Int, onPositive: () -> Unit) {
        val dialog = AlertDialog.Builder(this)
            .setMessage(message)
            .setPositiveButton(positiveText) { _, _ -> onPositive() }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener { paintModelDialog(dialog) }
        dialog.show()
    }

    /** Load failures are longer than a toast, so the whole reason stays on screen. */
    private fun showModelNotice(message: CharSequence) {
        val dialog = AlertDialog.Builder(this)
            .setMessage(message)
            .setPositiveButton(android.R.string.ok, null)
            .create()
        dialog.setOnShowListener { paintModelDialog(dialog) }
        dialog.show()
    }

    private fun paintModelDialog(dialog: AlertDialog) {
        if (isRedFilterActive) {
            dialog.window?.let { window ->
                ScreenDisplay.apply(
                    window,
                    SettingsManager(this),
                    true,
                    ContextCompat.getColor(this, R.color.bg_dark),
                )
            }
            return
        }
        val black = ContextCompat.getColor(this, R.color.black)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.WHITE))
        dialog.findViewById<TextView>(android.R.id.message)?.setTextColor(black)
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setTextColor(black)
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE)?.setTextColor(black)
    }

    private fun updateChatImageButton() {
        val show = visionControlsAvailable()
        if (!show) pendingChatImage = null
        listOf(R.id.btn_chat_camera, R.id.btn_chat_image).forEach { id ->
            findViewById<MaterialButton>(id)?.apply {
                visibility = if (show) View.VISIBLE else View.GONE
                isEnabled = show && !generating
            }
        }
        findViewById<View>(R.id.layout_vision_buttons)?.visibility = if (show) View.VISIBLE else View.GONE
    }

    private fun visionControlsAvailable(): Boolean {
        if (identifyMode) return false
        return VisionCompanion.controlsVisible(
            installed = LiteRtModelRegistry.isVerified(storageManager.modelsDir, LiteRtChatCatalog.visionModel()),
            enabled = chatSettings().visionEnabled,
        )
    }

    private fun chatSettings(): SettingsManager = SettingsManager(this)

    private fun showVisionBanner(text: String?) {
        visionBanner = text
        if (!isDestroyed) showModelStatus(localAiManager.getModelStatus())
    }

    private fun onCatalogDownloadReady(model: LiteRtChatCatalog.Model) {
        val settings = chatSettings()
        val offer = VisionCompanion.shouldOffer(
            finishedIsPrimary = !model.specialist,
            verifiedPrimaryCountBefore = primariesVerifiedBeforeDownload,
            offerAnswered = settings.visionOfferAnswered,
        )
        primariesVerifiedBeforeDownload = -1
        if (model.specialist) {
            updateChatImageButton()
            return
        }
        if (!offer) {
            if (!identifyMode) confirmLoad(model, afterDownload = true)
            return
        }
        if (identifyMode) {
            settings.visionOfferPending = true
            return
        }
        settings.visionOfferPending = false
        showVisionOffer { confirmLoad(model, afterDownload = true) }
    }

    private fun maybeShowPendingVisionOffer() {
        val settings = chatSettings()
        if (!settings.visionOfferPending || settings.visionOfferAnswered || identifyMode) return
        if (visionOfferDialog?.isShowing == true) return
        settings.visionOfferPending = false
        showVisionOffer { }
    }

    private fun showVisionOffer(after: () -> Unit) {
        if (isDestroyed || isFinishing) {
            after()
            return
        }
        if (visionOfferDialog?.isShowing == true) return
        var finished = false
        fun finish(download: Boolean) {
            if (finished) return
            finished = true
            val settings = chatSettings()
            settings.visionOfferAnswered = true
            settings.visionOfferPending = false
            settings.visionEnabled = download
            if (download) startModelDownload(LiteRtChatCatalog.visionModel())
            updateChatImageButton()
            renderModelMenu()
            after()
        }
        visionOfferDialog = AlertDialog.Builder(this)
            .setTitle(R.string.vision_offer_title)
            .setMessage(R.string.vision_offer_message)
            .setPositiveButton(R.string.vision_offer_download) { _, _ -> finish(true) }
            .setNegativeButton(R.string.vision_offer_skip) { _, _ -> finish(false) }
            .setOnCancelListener { finish(false) }
            .show()
    }

    private fun onVisionChosen(model: LiteRtChatCatalog.Model) {
        val download = ChatModelDownload.ui.value
        if (download.running && download.fileName == model.fileName) return
        val verified = LiteRtModelRegistry.isVerified(storageManager.modelsDir, model)
        if (!verified) {
            confirmDownload(model)
            return
        }
        val enabled = chatSettings().visionEnabled
        val loaded = localAiManager.visionLoaded.value
        val labels = mutableListOf<String>()
        val actions = mutableListOf<() -> Unit>()
        labels += getString(if (enabled) R.string.vision_action_disable else R.string.vision_action_enable)
        actions += { setVisionEnabled(!enabled) }
        if (loaded) {
            labels += getString(R.string.vision_action_unload)
            actions += { localAiManager.unloadVisionIfIdle() }
        }
        labels += getString(R.string.vision_action_delete)
        actions += { confirmDeleteVision() }
        AlertDialog.Builder(this)
            .setTitle(model.displayName)
            .setItems(labels.toTypedArray()) { _, which -> actions[which].invoke() }
            .show()
    }

    private fun setVisionEnabled(enabled: Boolean) {
        val model = LiteRtChatCatalog.visionModel()
        val installed = LiteRtModelRegistry.isVerified(storageManager.modelsDir, model)
        if (enabled && !installed) {
            chatSettings().visionEnabled = true
            confirmDownload(model)
            return
        }
        val snapshot = DeviceCapabilityDetector.snapshot(this)
        val experimental = enabled &&
            LiteRtChatCatalog.visionCompatibility(snapshot.totalRamBytes) ==
            LiteRtChatCatalog.VisionCompatibility.EXPERIMENTAL
        if (experimental) {
            AlertDialog.Builder(this)
                .setMessage(R.string.vision_experimental_warning)
                .setPositiveButton(R.string.vision_action_enable) { _, _ -> applyVisionEnabled(true) }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
            return
        }
        applyVisionEnabled(enabled)
    }

    private fun applyVisionEnabled(enabled: Boolean) {
        chatSettings().visionEnabled = enabled
        TopToast.makeText(
            this,
            if (enabled) R.string.vision_enabled_toast else R.string.vision_disabled_toast,
            Toast.LENGTH_LONG,
        ).show()
        updateChatImageButton()
        renderModelMenu()
    }

    private fun confirmDeleteVision() {
        if (localAiManager.visionLoaded.value) {
            TopToast.makeText(this, R.string.vision_busy_delete, Toast.LENGTH_LONG).show()
            return
        }
        AlertDialog.Builder(this)
            .setMessage(R.string.vision_delete_confirm)
            .setPositiveButton(R.string.vision_action_delete) { _, _ ->
                chatSettings().visionEnabled = false
                localAiManager.deleteVisionModel()
                pendingChatImage = null
                updateChatImageButton()
                renderModelMenu()
                TopToast.makeText(this, R.string.vision_deleted, Toast.LENGTH_LONG).show()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun launchVisionCamera() {
        if (!visionControlsAvailable() || generating) return
        cameraPurpose = CameraPurpose.VISION
        showVisionBanner(getString(R.string.vision_stage_opening_camera))
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted) {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
            return
        }
        openVisionCamera()
    }

    private fun openVisionCamera() {
        try {
            visionCameraLauncher.launch(IdentifyCameraActivity.createIntent(this))
        } catch (_: Exception) {
            showVisionBanner(null)
            TopToast.makeText(this, R.string.identify_no_camera, Toast.LENGTH_LONG).show()
        }
    }

    private fun launchVisionPicker() {
        if (!visionControlsAvailable() || generating) return
        try {
            chatImagePicker.launch(arrayOf("image/*"))
        } catch (security: SecurityException) {
            showVisionBanner(null)
            TopToast.makeText(this, R.string.vision_image_denied, Toast.LENGTH_LONG).show()
            Timber.w(security, "Image picker permission denied")
        } catch (_: Exception) {
            showVisionBanner(null)
            TopToast.makeText(this, R.string.chat_image_failed, Toast.LENGTH_LONG).show()
        }
    }

    private fun prepareVisionAttachment(source: File?, uri: Uri? = null) {
        showVisionBanner(getString(R.string.vision_stage_preparing))
        lifecycleScope.launch(Dispatchers.IO) {
            val copied = when {
                uri != null -> try {
                    copyChatImage(uri)
                } catch (security: SecurityException) {
                    withContext(Dispatchers.Main) {
                        if (isDestroyed) return@withContext
                        showVisionBanner(null)
                        TopToast.makeText(this@AiChatActivity, R.string.vision_image_denied, Toast.LENGTH_LONG).show()
                    }
                    return@launch
                }
                source != null -> source
                else -> null
            }
            val prepared = copied?.let { prepareChatImage(it) }
            withContext(Dispatchers.Main) {
                if (isDestroyed) return@withContext
                showVisionBanner(null)
                if (prepared == null) {
                    TopToast.makeText(this@AiChatActivity, R.string.chat_image_failed, Toast.LENGTH_LONG).show()
                } else {
                    showPhotoPreviewDialog(prepared)
                }
                updateChatImageButton()
            }
        }
    }

    private fun showPhotoPreviewDialog(imageFile: File) {
        if (isDestroyed) return
        val density = resources.displayMetrics.density
        val imageView = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (300 * density).toInt(),
            )
            scaleType = ImageView.ScaleType.FIT_CENTER
            runCatching {
                val bitmap = android.graphics.BitmapFactory.decodeFile(imageFile.absolutePath)
                setImageBitmap(bitmap)
            }
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((24 * density).toInt(), (16 * density).toInt(), (24 * density).toInt(), (8 * density).toInt())
            addView(imageView)
        }

        AlertDialog.Builder(this)
            .setTitle(R.string.vision_photo_ready)
            .setView(container)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                val imagePath = imageFile.absolutePath
                val etInput = findViewById<EditText>(R.id.et_prompt_input)
                val promptText = etInput?.text?.toString()?.trim().orEmpty()
                val text = promptText.ifBlank { getString(R.string.chat_image_prompt) }
                if (etInput != null) etInput.setText("")
                pendingChatImage = null
                updateChatImageButton()
                if (confirmVisionMemory(text, imagePath)) {
                    sendPrompt(text, imagePath)
                } else {
                    runCatching { imageFile.delete() }
                }
            }
            .setNegativeButton(android.R.string.cancel) { _, _ ->
                runCatching { imageFile.delete() }
            }
            .setOnCancelListener {
                runCatching { imageFile.delete() }
            }
            .show()
    }

    private fun confirmVisionMemory(question: String, imagePath: String): Boolean {
        val snapshot = DeviceCapabilityDetector.snapshot(this)
        val vision = LiteRtChatCatalog.visionModel()
        val block = LiteRtChatCatalog.blockReason(vision, snapshot.availableRamBytes, snapshot.lowMemory)
        if (block != null) {
            AlertDialog.Builder(this)
                .setMessage(block)
                .setPositiveButton(android.R.string.ok, null)
                .show()
            return false
        }
        val experimental = LiteRtChatCatalog.visionCompatibility(snapshot.totalRamBytes) ==
            LiteRtChatCatalog.VisionCompatibility.EXPERIMENTAL
        val warning = LiteRtChatCatalog.memoryWarning(vision, snapshot.availableRamBytes, snapshot.lowMemory)
        if ((experimental && !visionUseWarned) || !warning.isNullOrBlank()) {
            val message = listOfNotNull(
                if (experimental) getString(R.string.vision_experimental_warning) else null,
                warning,
            ).joinToString(separator = "\n\n")
            AlertDialog.Builder(this)
                .setMessage(message)
                .setPositiveButton(R.string.vision_continue) { _, _ ->
                    visionUseWarned = true
                    val input = findViewById<EditText>(R.id.et_prompt_input)
                    input?.setText("")
                    pendingChatImage = null
                    updateChatImageButton()
                    sendPrompt(question, imagePath)
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
            return false
        }
        return true
    }

    private suspend fun collectVisionAnalysis(
        imagePath: String,
        question: String,
        userIndex: Int,
        aiMessage: ChatMessage,
        aiMessageIndex: Int,
    ): String? {
        var context: String? = null
        var failed = false
        showVisionBanner(getString(R.string.vision_stage_preparing))
        aiMessage.text = getString(R.string.vision_stage_preparing)
        chatAdapter.notifyItemChanged(aiMessageIndex, ChatAdapter.PAYLOAD_TEXT)
        localAiManager.analyzePhotograph(imagePath, question).collect { event ->
            if (isDestroyed) return@collect
            when (event) {
                is VisionEvent.Stage -> {
                    val label = visionStageLabel(event.stage)
                    showVisionBanner(label)
                    if (!suppressLibraryRevision) {
                        aiMessage.text = label
                        chatAdapter.notifyItemChanged(aiMessageIndex, ChatAdapter.PAYLOAD_TEXT)
                    }
                }
                is VisionEvent.Done -> {
                    val result = event.result
                    val analysis = result.analysis?.take(MAX_VISION_ANALYSIS_CHARS)
                    if (!analysis.isNullOrBlank() && userIndex in messages.indices) {
                        messages[userIndex].visionAnalysis = analysis
                        saveChatHistory()
                    }
                    val ready = !analysis.isNullOrBlank() &&
                        result.failure.isNullOrBlank() &&
                        result.primaryRestored &&
                        !suppressLibraryRevision
                    if (ready && !analysis.isNullOrBlank()) {
                        context = VisionCompanion.analysisContext(question, analysis)
                    } else {
                        failed = true
                        aiMessage.stillWorking = false
                        aiMessage.text = if (suppressLibraryRevision) {
                            getString(R.string.ai_response_stopped)
                        } else {
                            visionFailureText(result)
                        }
                        chatAdapter.notifyItemChanged(aiMessageIndex, ChatAdapter.PAYLOAD_TEXT)
                        saveChatHistory()
                        if (!suppressLibraryRevision && result.unloadedPrimary && !result.primaryRestored) {
                            offerVisionRestore()
                        }
                    }
                }
            }
        }
        if (suppressLibraryRevision) return null
        if (failed || context.isNullOrBlank()) return null
        return context
    }

    private fun visionStageLabel(stage: VisionStage): String = getString(
        when (stage) {
            VisionStage.SWITCHING -> R.string.vision_stage_switching
            VisionStage.ANALYZING -> R.string.vision_stage_analyzing
            VisionStage.RESTORING -> R.string.vision_stage_restoring
        },
    )

    private fun visionFailureText(result: VisionHandoffResult): String {
        val reason = result.failure?.takeIf { it.isNotBlank() } ?: getString(R.string.chat_image_failed)
        if (!result.unloadedPrimary) return reason
        val recovery = getString(
            if (result.primaryRestored) R.string.vision_restored_after_failure else R.string.vision_restore_failed,
        )
        return "$reason\n\n$recovery"
    }

    private fun offerVisionRestore() {
        if (isDestroyed || isFinishing) return
        AlertDialog.Builder(this)
            .setMessage(R.string.vision_restore_failed)
            .setPositiveButton(R.string.vision_restore_retry) { _, _ -> localAiManager.start() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun latestVisionContext(): String? {
        val message = messages.lastOrNull { it.sender == MessageSender.USER && !it.visionAnalysis.isNullOrBlank() }
            ?: return null
        val analysis = message.visionAnalysis ?: return null
        return VisionCompanion.analysisContext(message.text, analysis)
    }

    private fun copyChatImage(uri: Uri): File? {
        try {
            val dest = File(cacheDir, "chat-attach-source.jpg")
            contentResolver.openInputStream(uri)?.use { input ->
                dest.outputStream().use { output -> input.copyTo(output) }
            } ?: return null
            return dest.takeIf { it.isFile && it.length() > 0L }
        } catch (security: SecurityException) {
            throw security
        } catch (_: Exception) {
            return null
        }
    }

    private fun prepareChatImage(source: File): File? {
        val bitmap = PhotoBitmaps.decodeUpright(source.absolutePath, 1024) ?: return null
        val dest = File(cacheDir, "chat_img_${System.currentTimeMillis()}.jpg")
        return try {
            dest.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it) }
            dest.takeIf { it.isFile && it.length() > 0L }
        } finally {
            bitmap.recycle()
        }
    }

    companion object {
        private const val EXTRA_RED_FILTER_ACTIVE = "extra_red_filter_active"
        private const val EXTRA_IDENTIFY_PHOTO = "extra_identify_photo"
        private const val EXTRA_IDENTIFY_MODE = "extra_identify_mode"
        private const val MAX_HISTORY_MESSAGES = 200
        private const val MAX_HISTORY_TEXT_CHARS = 20_000
        private const val MAX_HISTORY_FILE_CHARS = 1_000_000
        private const val MAX_VISION_ANALYSIS_CHARS = 8_000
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

