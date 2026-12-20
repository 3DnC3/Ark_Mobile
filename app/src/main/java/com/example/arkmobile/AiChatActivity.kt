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
import com.example.arkmobile.library.DownloadUi
import com.example.arkmobile.library.LibraryDownloadService
import com.example.arkmobile.library.LibraryDownloads
import com.example.arkmobile.library.ZimText
import com.example.arkmobile.library.rag.RagRetriever
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber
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
    private var historyLoadJob: Job? = null

    private val cameraPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) launchIdentifyCamera() else showPhotoMissing()
    }

    private var plantImportJob: Job? = null
    private var plantWebJob: Job? = null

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
        runCatching {
            getSystemService(ConnectivityManager::class.java)?.registerDefaultNetworkCallback(networkCallback)
        }
        updateNetworkIndicator()
        applyThemeColors()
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
    private fun loadChatHistoryAsync() {
        historyLoadJob?.cancel()
        historyLoadJob = lifecycleScope.launch { loadChatHistoryNow() }
    }

    private suspend fun loadChatHistoryNow() {
        // Resolve the mode-specific file on the caller thread: identifyMode
        // may change before the IO read runs.
        val file = chatHistoryFile()
        val modeAtStart = identifyMode
        val parsed = withContext(Dispatchers.IO) { readChatHistory(file) }
        if (isDestroyed || modeAtStart != identifyMode || parsed.isEmpty()) return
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
        findViewById<MaterialButton>(R.id.btn_download_plant_db)
            ?.setOnClickListener { startPlantDatabaseDownload() }
        refreshPlantDatabaseRow()
        applyIdentifyPromptChrome()

        btnSend.setOnClickListener {
            if (generating) {
                if (!identifyMode) localAiManager.cancelGeneration()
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

    private fun switchMode(newIdentifyMode: Boolean) {
        if (generating) return
        if (newIdentifyMode == identifyMode) return
        // Each mode keeps its own transcript: plant identifications must not
        // leak into the general chat (and vice versa). Save the current one
        // before the flag flips, then load the other.
        saveChatHistory()
        messages.clear()
        chatAdapter.notifyDataSetChanged()
        pendingIdentifyPhoto = null
        pendingIdentifyMessageIndex = -1
        identifyMode = newIdentifyMode
        val tvHeader = findViewById<TextView>(R.id.tv_chat_header)
        val btnCamera = findViewById<MaterialButton>(R.id.btn_identify_camera)

        tvHeader.text = getString(if (identifyMode) R.string.menu_identify else R.string.menu_ai_chat)
        btnCamera.visibility = if (identifyMode) View.VISIBLE else View.GONE
        applyIdentifyPromptChrome()

        showModelStatus(localAiManager.getModelStatus())
        findViewById<ImageView>(R.id.iv_toggle_model_card)?.rotation =
            if (isModelCardExpanded && !identifyMode) 180f else 0f
        // The engine is not started while in identify mode (see onCreate), so start
        // it when returning to chat. start() is a no-op when no model file is present
        // or the engine is already loading/loaded.
        if (identifyMode) {
            val settings = SettingsManager(this)
            if (IdentifyEntry.stayOnChat(settings.identifyToolOpened, PlantDatabase.isInstalled(this))) {
                showPlantDownloadHint = IdentifyEntry.showDownloadHint(
                    stayOnChat = true,
                    plantDatabaseInstalled = PlantDatabase.isInstalled(this),
                )
                settings.identifyToolOpened = true
            }
        }
        if (!identifyMode) localAiManager.start()
        refreshPlantDatabaseRow()
        loadChatHistoryAsync()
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
        val cardBgColor = ContextCompat.getColor(this, R.color.card_bg)

        val adapter = object : ArrayAdapter<String>(
            this,
            R.layout.item_spinner_selected,
            modelTiers.map { it.levelName },
        ) {
            override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View {
                val view = super.getDropDownView(position, convertView, parent)
                val textView = view as? TextView ?: return view
                val tier = modelTiers.getOrNull(position)
                val status = localAiManager.getModelStatus()
                val isActiveTier = tier != null &&
                    status is AiModelStatus.Ready && status.isLoaded &&
                    status.modelFile.name == tier.modelFileName
                val label = tier?.levelName ?: textView.text.toString()
                val display = if (isActiveTier) "●  $label" else "   $label"
                val spannable = SpannableString(display)
                if (isActiveTier) {
                    spannable.setSpan(
                        ForegroundColorSpan(
                            ContextCompat.getColor(this@AiChatActivity, R.color.field_green),
                        ),
                        0,
                        1,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                    )
                }
                textView.text = spannable
                return view
            }
        }.apply {
            setDropDownViewResource(R.layout.item_spinner_dropdown)
        }
        spinner.adapter = adapter
        spinner.setPopupBackgroundDrawable(cardBgColor.toDrawable())

        val activeFile = (localAiManager.getModelStatus() as? AiModelStatus.Ready)?.modelFile
        val activeName = activeFile?.name ?: localAiManager.selectedModelFileName
        val initialIndex = modelTiers.indexOfFirst { it.modelFileName == activeName }.coerceAtLeast(0)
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


        updateModelControls()
    }

    private fun updateModelControls() {
        findViewById<TextView>(R.id.tv_resource_summary)?.text =
            com.example.arkmobile.ai.resource.AIResourceManager.summaryText(this)
        val spinner = findViewById<Spinner>(R.id.spinner_model_tier) ?: return
        val btnDownload = findViewById<MaterialButton>(R.id.btn_download_model) ?: return

        val selected = modelTiers.getOrNull(spinner.selectedItemPosition) ?: return
        val modelsDir = storageManager.modelsDir
        val selectedFile = File(modelsDir, selected.modelFileName)
        val isSelectedDownloaded = selectedFile.isFile && selectedFile.length() > 0L

        val status = localAiManager.getModelStatus()
        val activeName = (status as? AiModelStatus.Ready)?.modelFile?.name
            ?: localAiManager.selectedModelFileName
        val isSelectedActive = isSelectedDownloaded &&
            activeName == selected.modelFileName &&
            status is AiModelStatus.Ready &&
            status.isLoaded

        val downloading = modelDownloadJob?.isActive == true
        val busy = downloading || generating || status is AiModelStatus.Loading

        spinner.isEnabled = !busy
        when {
            downloading -> {
                btnDownload.isEnabled = false
                btnDownload.text = getString(R.string.btn_downloading_model)
            }
            status is AiModelStatus.Loading -> {
                btnDownload.isEnabled = false
                btnDownload.text = getString(R.string.ai_status_loading)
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
        (spinner.adapter as? ArrayAdapter<*>)?.notifyDataSetChanged()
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
        val spinner = findViewById<Spinner>(R.id.spinner_model_tier) ?: return

        btnDownload.isEnabled = false
        btnDownload.text = getString(R.string.btn_downloading_model)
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
                // Start loading immediately on the manager worker (not gated on
                // the UI coroutine) so the first download always auto-loads.
                localAiManager.switchModel(tier.modelFileName)

                withContext(Dispatchers.Main) {
                    progressBar.visibility = View.GONE
                    tvProgress.visibility = View.GONE
                    Toast.makeText(this@AiChatActivity, "Downloaded ${tier.modelFileName}!", Toast.LENGTH_SHORT).show()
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
        val dotView = findViewById<View>(R.id.view_model_status_dot)
        val tvLoadState = findViewById<TextView>(R.id.tv_model_load_state)
        val downloadLayout = findViewById<View>(R.id.layout_model_download)
        val toggleIcon = findViewById<ImageView>(R.id.iv_toggle_model_card)
        if (identifyMode) {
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
        val prefix = findViewById<TextView>(R.id.tv_identify_preprompt) ?: return
        val etInput = findViewById<EditText>(R.id.et_prompt_input) ?: return
        val examples = findViewById<TextView>(R.id.tv_identify_examples)
        prefix.visibility = if (identifyMode) View.VISIBLE else View.GONE
        examples?.visibility = if (identifyMode && pendingIdentifyPhoto != null) {
            View.VISIBLE
        } else {
            View.GONE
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
        if (generating) return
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
        // A new picture replaces one that is still waiting for a description.
        if (pendingIdentifyPhoto != null && pendingIdentifyMessageIndex in messages.indices) {
            messages.removeAt(pendingIdentifyMessageIndex)
            chatAdapter.notifyItemRemoved(pendingIdentifyMessageIndex)
            pendingIdentifyMessageIndex = -1
        }
        messages.add(ChatMessage(MessageSender.USER, getString(R.string.identify_preprompt), photoPath))
        pendingIdentifyPhoto = photoPath
        pendingIdentifyMessageIndex = messages.lastIndex
        chatAdapter.notifyItemInserted(pendingIdentifyMessageIndex)

        val recyclerView = findViewById<RecyclerView>(R.id.rv_chat_messages)
        recyclerView.scrollToPosition(pendingIdentifyMessageIndex)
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
        val aiMessageIndex = messages.size
        val aiMessage = ChatMessage(MessageSender.AI, "...")
        messages.add(aiMessage)
        chatAdapter.notifyItemInserted(aiMessageIndex)

        val recyclerView = findViewById<RecyclerView>(R.id.rv_chat_messages)
        recyclerView.scrollToPosition(aiMessageIndex)
        setSearching(active = true)
        lifecycleScope.launch(Dispatchers.Main) {
            try {
                localAiManager.identifyPhoto(
                    photoPath,
                    description.takeIf { it.isNotBlank() },
                ).collect { result ->
                    if (isDestroyed) return@collect
                    aiMessage.text = result.message
                    aiMessage.sourceLinks = result.links
                    aiMessage.imagePath = result.imagePath
                    aiMessage.imageLink = result.imageLink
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
        // Pure greetings ("hello", "hi there", "good morning") get a simple
        // greeting reply. Retrieval would otherwise match passages that
        // merely contain the word and derail the answer into source talk.
        if (!useAttached && isGreetingPrompt(prompt)) {
            aiMessage.text = getString(R.string.ai_greeting_reply)
            chatAdapter.notifyItemChanged(aiMessageIndex, ChatAdapter.PAYLOAD_TEXT)
            return
        }
        setGenerating(true)
        lifecycleScope.launch(Dispatchers.Main) {
            try {
            val prepared = withContext(Dispatchers.IO) {
                modelPrompt(prompt, if (useAttached) attached else null)
            }
            if (isDestroyed) return@launch
            // The user's bubble keeps exactly what they typed. The source
            // label (prepared.second) previously got appended into it after
            // retrieval, showing text the user never entered; sources now
            // appear only as citations inside the assistant's reply.
            // A picture from the cited sources (when present) shows in the
            // answer's own photo bubble above its text.
            prepared.imageHit?.let { hit ->
                val imageFile = hit.imagePath
                if (imageFile != null && File(imageFile).isFile) {
                    aiMessage.imagePath = imageFile
                    aiMessage.imageLink = RagRetriever.sourceCitations(listOf(hit)).firstOrNull()
                    chatAdapter.notifyItemChanged(aiMessageIndex, ChatAdapter.PAYLOAD_TEXT)
                }
            }
            val answer = StringBuilder()
            val channels = linkedMapOf<String, StringBuilder>()
            var lastUiUpdateMs = 0L
            localAiManager.generateResponseStream(prepared.promptText).collect { event ->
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
            // Quotes stay on one page so lines from other passages are not
            // mixed in. The Sources line lists every passage used in the
            // answer, with its file name and page, and each label is tappable.
            // A PDF opens on that page. The picture's source stays first.
            if (!isDestroyed && answer.isNotBlank() && prepared.hits.isNotEmpty()) {
                val terms = RagRetriever.termsOf(prompt)
                val primaryHit = prepared.imageHit ?: prepared.hits.firstOrNull()
                val primaryText = primaryHit?.let { hit ->
                    withContext(Dispatchers.IO) {
                        RagRetriever.pageText(applicationContext, storageManager.libraryDir, hit)
                    }
                } ?: ""
                val quotes = IdentifyScoring.chatSourceQuotes(primaryText, terms)
                val sections = quotes.joinToString("\n") { "\"$it\"" }
                val orderedHits = buildList {
                    primaryHit?.let { add(it) }
                    prepared.hits.filter { it !== primaryHit }.forEach { add(it) }
                }
                val chatLinks = RagRetriever.sourceCitations(orderedHits)
                val sourceLine = RagRetriever.sourceLine(chatLinks)
                if (sections.isNotBlank() || sourceLine.isNotEmpty()) {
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
            }
            // Nothing in the library covered the question: mark the answer as
            // general model knowledge instead of implying it came from the
            // user's downloaded documents.
            if (!isDestroyed && answer.isNotBlank() && prepared.hits.isEmpty() && !useAttached) {
                aiMessage.text = buildString {
                    append(aiMessage.text.trimEnd())
                    append("\n\n")
                    append(getString(R.string.chat_no_library_match))
                }
                chatAdapter.notifyItemChanged(aiMessageIndex, ChatAdapter.PAYLOAD_TEXT)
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
        val preprompt = getString(R.string.identify_preprompt)
        messages.add(ChatMessage(MessageSender.USER, "$preprompt $prompt"))
        val aiMessageIndex = messages.size
        val aiMessage = ChatMessage(MessageSender.AI, "...")
        messages.add(aiMessage)
        chatAdapter.notifyItemRangeInserted(aiMessageIndex - 1, 2)
        val recyclerView = findViewById<RecyclerView>(R.id.rv_chat_messages)
        recyclerView.scrollToPosition(aiMessageIndex)
        setSearching(active = true)
        lifecycleScope.launch(Dispatchers.Main) {
            try {
                localAiManager.answerExplanation(prompt).collect { result ->
                    if (isDestroyed) return@collect
                    aiMessage.text = result.message
                    aiMessage.sourceLinks = result.links
                    aiMessage.imagePath = result.imagePath
                    aiMessage.imageLink = result.imageLink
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

    private fun startPlantDatabaseDownload() {
        if (plantImportJob?.isActive == true || plantWebJob?.isActive == true ||
            PlantDatabase.isInstalled(this)
        ) {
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

    private data class PreparedPrompt(
        val promptText: String,
        val imageHit: com.example.arkmobile.library.rag.RagHit?,
        val hits: List<com.example.arkmobile.library.rag.RagHit>,
    )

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

    private fun modelPrompt(prompt: String, attached: String?): PreparedPrompt {
        // Contextual Ask (from a reader): the attached page/chapter excerpt
        // scopes the answer to that document, as before.
        if (!attached.isNullOrBlank()) {
            return PreparedPrompt(ZimText.prompt(attached, prompt), null, emptyList())
        }
        // Global Ask Ark:retrieve cited passages from every indexed source
        // in the library (documents, ZIMs, Bible verses/notes, map
        // metadata) and let the local model reason over them offline.
        return try {
            // The "agent decides which tool to use" step: the plant database
            // is only searched for plant/food/medicine questions; everything
            // else searches the rest of the library. Identify always uses it.
            val earlier = earlierExchange()
            val retrievalQuestion = RagRetriever.retrievalQuestion(
                prompt,
                earlier?.first,
                earlier?.second,
            )
            val plantIntent = PlantIntent.isPlantQuestion(retrievalQuestion)
            val prior = if (retrievalQuestion == prompt || earlier == null) {
                null
            } else {
                buildString {
                    append("Earlier question: ").append(earlier.first.take(240))
                    if (earlier.second.isNotBlank()) {
                        append("\nEarlier answer: ").append(earlier.second.take(280))
                    }
                }
            }
            // One rank across documents, ZIM, and the Bible. Weak passages
            // stay out, duplicates collapse, and the list fits the context budget.
            val promptBudget = com.example.arkmobile.ai.resource.AIResourceManager.retrievalPromptChars(this)
            val hits = RagRetriever.mergeSources(
                RagRetriever.retrieve(applicationContext, storageManager.libraryDir, retrievalQuestion)
                    .filter { hit -> plantIntent || !hit.source.startsWith(PlantDatabase.FILE_NAME) },
                retrievalQuestion,
                maxPromptChars = promptBudget,
                priorExchange = prior,
            )
            val (builtPrompt, _) = RagRetriever.buildPrompt(
                prompt,
                hits,
                promptBudget,
                prior,
            )
            PreparedPrompt(builtPrompt, hits.firstOrNull { it.imagePath != null }, hits)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            PreparedPrompt(prompt, null, emptyList())
        } catch (_: LinkageError) {
            PreparedPrompt(prompt, null, emptyList())
        }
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
        modelDownloadJob?.cancel()
        generating = false
        // The chat model stays loaded after this screen closes. It was started
        // with the app and is released only under memory pressure.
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
        findViewById<ImageView>(R.id.iv_toggle_model_card)?.imageTintList = ColorStateList.valueOf(accentColor)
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

