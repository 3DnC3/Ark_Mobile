package com.example.arkmobile

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

class AiChatActivity : AppCompatActivity() {

    private lateinit var localAiManager: LocalAiManager
    private lateinit var storageManager: LibraryStorageManager
    private var isRedFilterActive = false
    private var generating = false
    private var zimExcerpt: String? = null
    private var zimSource: String? = null
    private var zimExcerptUsed = false
    private var identifyMode = false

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
        val path = bitmap?.let { saveIdentifyBitmap(it) }
        if (path == null) showPhotoMissing() else sendIdentification(path)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_ai_chat)

        localAiManager = LocalAiManager(this)
        storageManager = LibraryStorageManager(this)
        isRedFilterActive = intent.getBooleanExtra(EXTRA_RED_FILTER_ACTIVE, false)
        zimExcerpt = intent.getStringExtra(EXTRA_ZIM_EXCERPT)?.takeIf { it.isNotBlank() }
        zimSource = intent.getStringExtra(EXTRA_ZIM_SOURCE)?.takeIf { it.isNotBlank() }
        identifyMode = savedInstanceState?.getBoolean(STATE_IDENTIFY_MODE) == true ||
            intent.getBooleanExtra(EXTRA_IDENTIFY_MODE, false) ||
            !intent.getStringExtra(EXTRA_IDENTIFY_PHOTO).isNullOrBlank()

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
    }

    private fun setupUI() {
        val btnBack = findViewById<ImageButton>(R.id.btn_back)
        btnBack.setOnClickListener { finish() }

        val recyclerView = findViewById<RecyclerView>(R.id.rv_chat_messages)
        chatAdapter = ChatAdapter(messages)
        recyclerView.layoutManager = LinearLayoutManager(this).apply {
            stackFromEnd = true
        }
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

        findViewById<MaterialButton>(R.id.btn_quick_water).setOnClickListener {
            sendPrompt("How do I purify water in an emergency?")
        }

        findViewById<MaterialButton>(R.id.btn_quick_first_aid).setOnClickListener {
            sendPrompt("What are the basic first aid steps for severe bleeding?")
        }

        findViewById<MaterialButton>(R.id.btn_quick_shelter).setOnClickListener {
            sendPrompt("How do I build an emergency outdoor shelter?")
        }
    }

    private fun showModelStatus(status: AiModelStatus) {
        val tvStatus = findViewById<TextView>(R.id.tv_model_status)
        if (identifyMode) {
            tvStatus.text = getString(R.string.identify_library_status)
            return
        }

        when (status) {
            is AiModelStatus.NotInstalled -> {
                val modelsPath = storageManager.modelsDir.absolutePath
                val defaultName = AppConstants.AI_MODEL_FILENAME
                tvStatus.text = "Status: No .litertlm Model Installed\nExpected: $defaultName\nPath: $modelsPath"
            }
            is AiModelStatus.Ready -> {
                val modelFile = status.modelFile
                val sizeMB = modelFile.length() / (1024 * 1024)
                val loadState = if (status.isLoaded) "Loaded" else "Ready (${modelFile.name}, ${sizeMB}MB)"
                tvStatus.text = "Status: $loadState\nPath: ${modelFile.absolutePath}"
            }
            is AiModelStatus.Loading -> {
                val file = localAiManager.findAvailableModelFile()
                val fileName = file?.name ?: AppConstants.AI_MODEL_FILENAME
                tvStatus.text = "Status: Loading Engine (${fileName})..."
            }
            is AiModelStatus.Error -> {
                val file = localAiManager.findAvailableModelFile()
                val pathStr = file?.absolutePath ?: storageManager.modelsDir.absolutePath
                tvStatus.text = "Status: Model Initialization Error\nPath: $pathStr\nDetails: ${status.message}"
            }
        }
    }

    private fun setGenerating(active: Boolean) {
        generating = active
        findViewById<EditText>(R.id.et_prompt_input).isEnabled = !active
        findViewById<MaterialButton>(R.id.btn_quick_water).isEnabled = !active
        findViewById<MaterialButton>(R.id.btn_quick_first_aid).isEnabled = !active
        findViewById<MaterialButton>(R.id.btn_quick_shelter).isEnabled = !active
        findViewById<MaterialButton>(R.id.btn_send_prompt).text = getString(
            if (active) R.string.btn_stop else R.string.btn_send,
        )
        findViewById<MaterialButton>(R.id.btn_identify_camera).isEnabled = !active
    }

    private fun sendIdentification(photoPath: String) {
        messages.add(ChatMessage(MessageSender.USER, getString(R.string.identify_user_prompt), photoPath))
        val aiMessageIndex = messages.size
        val aiMessage = ChatMessage(MessageSender.AI, "...")
        messages.add(aiMessage)
        chatAdapter.notifyItemRangeInserted(aiMessageIndex - 1, 2)

        val recyclerView = findViewById<RecyclerView>(R.id.rv_chat_messages)
        recyclerView.scrollToPosition(aiMessageIndex)
        setSearching(true)
        lifecycleScope.launch(Dispatchers.Main) {
            try {
                localAiManager.identifyPhoto(photoPath).collect { token ->
                    if (isDestroyed) return@collect
                    aiMessage.text = token
                    chatAdapter.notifyItemChanged(aiMessageIndex)
                    recyclerView.scrollToPosition(aiMessageIndex)
                }
                if (!isDestroyed && (aiMessage.text.isBlank() || aiMessage.text == "...")) {
                    aiMessage.text = LibraryIdentifySearch.COULD_NOT_IDENTIFY
                    chatAdapter.notifyItemChanged(aiMessageIndex)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (!isDestroyed) {
                    aiMessage.text = LibraryIdentifySearch.COULD_NOT_IDENTIFY
                    chatAdapter.notifyItemChanged(aiMessageIndex)
                }
            } finally {
                if (!isDestroyed) setSearching(false)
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
        recyclerView.smoothScrollToPosition(aiMessageIndex)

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
                    chatAdapter.notifyItemChanged(aiMessageIndex)
                    recyclerView.smoothScrollToPosition(aiMessageIndex)
                }
            } finally {
                if (!isDestroyed) setGenerating(false)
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
        setSearching(true)
        lifecycleScope.launch(Dispatchers.Main) {
            try {
                localAiManager.answerExplanation(prompt).collect { token ->
                    if (isDestroyed) return@collect
                    aiMessage.text = token
                    chatAdapter.notifyItemChanged(aiMessageIndex)
                    recyclerView.scrollToPosition(aiMessageIndex)
                }
                if (!isDestroyed && (aiMessage.text.isBlank() || aiMessage.text == "...")) {
                    aiMessage.text = LibraryIdentifySearch.COULD_NOT_IDENTIFY
                    chatAdapter.notifyItemChanged(aiMessageIndex)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (!isDestroyed) {
                    aiMessage.text = LibraryIdentifySearch.COULD_NOT_IDENTIFY
                    chatAdapter.notifyItemChanged(aiMessageIndex)
                }
            } finally {
                if (!isDestroyed) setSearching(false)
            }
        }
    }

    private fun setSearching(active: Boolean) {
        generating = active
        findViewById<EditText>(R.id.et_prompt_input).isEnabled = !active
        findViewById<MaterialButton>(R.id.btn_quick_water).isEnabled = !active
        findViewById<MaterialButton>(R.id.btn_quick_first_aid).isEnabled = !active
        findViewById<MaterialButton>(R.id.btn_quick_shelter).isEnabled = !active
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
        try {
            if (!attached.isNullOrBlank()) {
                val source = zimSource ?: getString(R.string.library_branch_zim)
                return ZimText.prompt(attached, prompt) to getString(R.string.ai_archive_note, source)
            }
            val found = ZimReference.excerpt(this, storageManager.libraryDir, prompt) ?: return prompt to null
            return ZimText.prompt(found.text, prompt) to getString(R.string.ai_archive_note, found.source)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return prompt to null
        } catch (_: LinkageError) {
            return prompt to null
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

    override fun onDestroy() {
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
        findViewById<TextView>(R.id.tv_chat_header).setTextColor(accentColor)
        findViewById<TextView>(R.id.tv_model_status).setTextColor(accentColor)

        val cardStatus = findViewById<MaterialCardView>(R.id.card_model_status)
        cardStatus.setCardBackgroundColor(cardBgColor)
        cardStatus.strokeColor = cardStrokeColor

        val quickBtns = listOf(
            findViewById<MaterialButton>(R.id.btn_quick_water),
            findViewById<MaterialButton>(R.id.btn_quick_first_aid),
            findViewById<MaterialButton>(R.id.btn_quick_shelter),
        )
        for (btn in quickBtns) {
            btn.setTextColor(accentColor)
            btn.strokeColor = ColorStateList.valueOf(accentColor)
        }

        val btnSend = findViewById<MaterialButton>(R.id.btn_send_prompt)
        btnSend.setBackgroundColor(cardBgColor)
        btnSend.setTextColor(accentColor)
        btnSend.strokeColor = ColorStateList.valueOf(accentColor)

        val btnCamera = findViewById<MaterialButton>(R.id.btn_identify_camera)
        btnCamera.setBackgroundColor(cardBgColor)
        btnCamera.setTextColor(accentColor)
        btnCamera.strokeColor = ColorStateList.valueOf(accentColor)

        ScreenDisplay.apply(window, SettingsManager(this), isRedFilterActive, bgColor)
    }

    companion object {
        private const val EXTRA_RED_FILTER_ACTIVE = "extra_red_filter_active"
        private const val EXTRA_IDENTIFY_PHOTO = "extra_identify_photo"
        private const val EXTRA_IDENTIFY_MODE = "extra_identify_mode"
        private const val STATE_IDENTIFY_MODE = "state_identify_mode"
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

