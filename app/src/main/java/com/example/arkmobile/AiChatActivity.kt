package com.example.arkmobile

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class AiChatActivity : AppCompatActivity() {

    private lateinit var localAiManager: LocalAiManager
    private lateinit var storageManager: LibraryStorageManager
    private var isRedFilterActive = false
    private var generating = false

    private val messages = mutableListOf<ChatMessage>()
    private lateinit var chatAdapter: ChatAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_ai_chat)

        localAiManager = LocalAiManager(this)
        storageManager = LibraryStorageManager(this)
        isRedFilterActive = intent.getBooleanExtra(EXTRA_RED_FILTER_ACTIVE, false)

        setupUI()
        lifecycleScope.launch {
            localAiManager.statuses.collect { status ->
                if (!isDestroyed) showModelStatus(status)
            }
        }
        localAiManager.start()
        applyThemeColors()
        if (savedInstanceState == null) {
            intent.getStringExtra(EXTRA_IDENTIFY_PHOTO)?.let { photoPath ->
                sendIdentification(photoPath)
            }
        }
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

        btnSend.setOnClickListener {
            if (generating) {
                localAiManager.cancelGeneration()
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
    }

    private fun sendIdentification(photoPath: String) {
        messages.add(ChatMessage(MessageSender.USER, getString(R.string.identify_user_prompt), photoPath))
        val aiMessageIndex = messages.size
        val aiMessage = ChatMessage(MessageSender.AI, "...")
        messages.add(aiMessage)
        chatAdapter.notifyItemRangeInserted(aiMessageIndex - 1, 2)

        val recyclerView = findViewById<RecyclerView>(R.id.rv_chat_messages)
        recyclerView.scrollToPosition(aiMessageIndex)
        lifecycleScope.launch(Dispatchers.Main) {
            var fullResponse = ""
            localAiManager.identifyPhoto(photoPath).collect { token ->
                if (isDestroyed) return@collect
                fullResponse += token
                aiMessage.text = fullResponse
                chatAdapter.notifyItemChanged(aiMessageIndex)
                recyclerView.scrollToPosition(aiMessageIndex)
            }
        }
    }

    private fun sendPrompt(prompt: String) {
        if (generating) return
        // Add User Message
        messages.add(ChatMessage(MessageSender.USER, prompt))
        chatAdapter.notifyItemInserted(messages.size - 1)

        // Add Placeholder AI Message
        val aiMessageIndex = messages.size
        val aiMessage = ChatMessage(MessageSender.AI, "...")
        messages.add(aiMessage)
        chatAdapter.notifyItemInserted(aiMessageIndex)

        val recyclerView = findViewById<RecyclerView>(R.id.rv_chat_messages)
        recyclerView.smoothScrollToPosition(aiMessageIndex)

        setGenerating(true)
        lifecycleScope.launch(Dispatchers.Main) {
            val answer = StringBuilder()
            val channels = linkedMapOf<String, StringBuilder>()
            try {
                localAiManager.generateResponseStream(prompt).collect { event ->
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

        ScreenDisplay.apply(window, SettingsManager(this), isRedFilterActive, bgColor)
    }

    companion object {
        private const val EXTRA_RED_FILTER_ACTIVE = "extra_red_filter_active"
        private const val EXTRA_IDENTIFY_PHOTO = "extra_identify_photo"

        fun createIntent(
            context: Context,
            isRedFilterActive: Boolean,
            identifyPhotoPath: String? = null,
        ): Intent {
            return Intent(context, AiChatActivity::class.java).apply {
                putExtra(EXTRA_RED_FILTER_ACTIVE, isRedFilterActive)
                if (!identifyPhotoPath.isNullOrBlank()) {
                    putExtra(EXTRA_IDENTIFY_PHOTO, identifyPhotoPath)
                }
            }
        }
    }
}

