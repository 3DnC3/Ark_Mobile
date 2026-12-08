package com.example.arkmobile

import android.content.Context
import android.os.SystemClock
import android.util.Log
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.MessageCallback
import com.google.ai.edge.litertlm.ThinkingConfig
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.Dispatchers
import java.io.File
import java.util.concurrent.CancellationException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicBoolean

sealed class AiModelStatus {
    object NotInstalled : AiModelStatus()
    object Loading : AiModelStatus()
    data class Ready(val modelFile: File, val isLoaded: Boolean) : AiModelStatus()
    data class Error(val message: String, val cause: Throwable? = null) : AiModelStatus()
}

sealed class AiResponseEvent {
    data class Text(val text: String) : AiResponseEvent()
    data class Channel(val name: String, val text: String) : AiResponseEvent()
    data object ModelMissing : AiResponseEvent()
    data object Stopped : AiResponseEvent()
    data class Failed(val message: String) : AiResponseEvent()
}

/**
 * Owns one LiteRT-LM engine and one conversation for the AI Chat screen.
 * Engine creation, initialize, conversation creation, send, cancel, and both closes
 * run on a single thread. A failed initialize is never closed.
 */
class LocalAiManager(context: Context) {

    private val appContext = context.applicationContext
    private val storageManager = LibraryStorageManager(appContext)
    private val settingsManager = SettingsManager(appContext)

    private val executorLock = Any()
    private var executor: ExecutorService? = null
    private val disposed = AtomicBoolean(false)

    private var engine: Engine? = null
    private var conversation: Conversation? = null
    private var phase = Phase.Idle
    private var errorMessage: String? = null
    @Volatile
    private var activeGeneration = 0
    private var terminalSeen = false
    private var cancelRequested = false
    private var pendingSwitchModel: String? = null

    private val _statuses = MutableStateFlow(computeStatus())
    val statuses: StateFlow<AiModelStatus> = _statuses.asStateFlow()

    fun findAvailableModelFile(): File? {
        val modelsDir = storageManager.modelsDir
        val selectedName = settingsManager.selectedAiModelFilename
        if (selectedName.isNotBlank()) {
            val selected = File(modelsDir, selectedName)
            if (selected.isFile && selected.length() > 0L) return selected
        }
        val preferred = File(modelsDir, AppConstants.AI_MODEL_FILENAME)
        if (preferred.isFile && preferred.length() > 0L) return preferred
        return modelsDir.listFiles()?.firstOrNull { file ->
            file.isFile && file.length() > 0L && file.extension.equals("litertlm", ignoreCase = true)
        }
    }

    fun getModelStatus(): AiModelStatus = _statuses.value

    /** Starts engine initialization on the LiteRT thread when a model file is present. */
    fun start() {
        if (disposed.get()) return
        worker().execute {
            if (disposed.get()) return@execute
            if (phase == Phase.Idle || phase == Phase.Failed) {
                openEngineIfPresent()
            }
        }
    }

    /** Unloads any active model and loads [modelFileName] if present on disk. */
    fun switchModel(modelFileName: String) {
        if (disposed.get()) return
        worker().execute {
            if (disposed.get()) return@execute
            if (phase == Phase.Generating) {
                // Finish the switch once the in-flight generation has stopped.
                pendingSwitchModel = modelFileName
                requestCancel(activeGeneration)
                return@execute
            }
            performModelSwitch(modelFileName)
        }
    }

    private fun performModelSwitch(modelFileName: String) {
        settingsManager.selectedAiModelFilename = modelFileName
        closeConversationOnce()
        closeEngineOnce()
        phase = Phase.Idle
        errorMessage = null
        openEngineIfPresent()
    }

    /**
     * Unloads the active conversation and engine so an installed model file can be deleted safely,
     * runs [action] on the LiteRT worker, and refreshes status (loading any remaining model if present).
     */
    fun unloadAndRun(action: () -> Unit) {
        if (disposed.get()) return
        worker().execute {
            if (disposed.get()) return@execute
            if (phase == Phase.Generating) return@execute
            closeConversationOnce()
            closeEngineOnce()
            phase = Phase.Idle
            errorMessage = null
            action()
            openEngineIfPresent()
        }
    }

    fun generateResponseStream(prompt: String): Flow<AiResponseEvent> = callbackFlow {
        if (disposed.get()) {
            close()
            return@callbackFlow
        }
        val producer = this
        fun emitEvent(event: AiResponseEvent) {
            val result = producer.trySend(event)
            if (result.isClosed || result.isSuccess) return
            // A full buffer must not drop streamed text.
            runBlocking { producer.send(event) }
        }
        val litertWorker = worker()
        litertWorker.execute {
            if (disposed.get()) {
                producer.close()
                return@execute
            }
            if (findAvailableModelFile() == null) {
                emitEvent(AiResponseEvent.ModelMissing)
                producer.close()
                return@execute
            }
            if (phase == Phase.Generating) {
                emitEvent(AiResponseEvent.Failed("A response is already running."))
                producer.close()
                return@execute
            }
            if (!ensureReady() || disposed.get()) {
                if (!disposed.get()) {
                    emitEvent(AiResponseEvent.Failed(errorMessage ?: "The local model could not start."))
                }
                producer.close()
                return@execute
            }
            val liveConversation = conversation
            if (liveConversation == null || !liveConversation.isAlive) {
                if (!disposed.get()) {
                    emitEvent(AiResponseEvent.Failed(errorMessage ?: "The local model could not start."))
                }
                producer.close()
                return@execute
            }

            val generationId = beginGeneration()
            val startedAt = SystemClock.elapsedRealtime()
            Log.i(TAG, "phase=generate start generation=$generationId")
            try {
                liveConversation.sendMessageAsync(
                    prompt,
                    object : MessageCallback {
                        override fun onMessage(message: Message) {
                            if (generationId != activeGeneration) return
                            for ((name, text) in message.channels) {
                                if (text.isNotEmpty()) emitEvent(AiResponseEvent.Channel(name, text))
                            }
                            val text = message.contents.contents
                                .filterIsInstance<Content.Text>()
                                .joinToString(separator = "") { it.text }
                            if (text.isNotEmpty()) emitEvent(AiResponseEvent.Text(text))
                        }

                        override fun onDone() {
                            Log.i(
                                TAG,
                                "phase=generate done generation=$generationId elapsedMs=${SystemClock.elapsedRealtime() - startedAt}",
                            )
                            litertWorker.execute { finishGeneration(generationId, cancelled = false) }
                            producer.close()
                        }

                        override fun onError(throwable: Throwable) {
                            Log.e(
                                TAG,
                                "phase=generate error generation=$generationId type=${throwable.javaClass.simpleName} elapsedMs=${SystemClock.elapsedRealtime() - startedAt}",
                                throwable,
                            )
                            val cancelled = throwable is CancellationException
                            litertWorker.execute {
                                finishGeneration(generationId, cancelled = cancelled || cancelRequested)
                            }
                            if (cancelled) {
                                emitEvent(AiResponseEvent.Stopped)
                            } else {
                                emitEvent(AiResponseEvent.Failed(failureText(throwable)))
                            }
                            producer.close()
                        }
                    },
                )
            } catch (throwable: Throwable) {
                Log.e(TAG, "phase=send failed type=${throwable.javaClass.simpleName}", throwable)
                terminalSeen = true
                cancelRequested = false
                if (conversation?.isAlive == true) {
                    phase = Phase.Ready
                    publish()
                } else {
                    closeConversationOnce()
                    if (disposed.get()) {
                        closeEngineOnce()
                        phase = Phase.Closed
                        publish()
                        shutdownWorker()
                    } else {
                        recreateConversation()
                    }
                }
                emitEvent(AiResponseEvent.Failed(failureText(throwable)))
                producer.close()
            }
        }
        awaitClose {
            // Collector cancellation does not stop native generation by itself.
            try {
                litertWorker.execute { requestCancel(activeGeneration) }
            } catch (rejected: RejectedExecutionException) {
                Log.i(TAG, "phase=cancel skipped type=${rejected.javaClass.simpleName}")
            }
        }
    }

    /** Asks the in-flight generation to stop. The conversation stays open until the terminal callback. */
    fun cancelGeneration() {
        if (disposed.get()) return
        val worker = synchronized(executorLock) { executor } ?: return
        worker.execute { requestCancel(activeGeneration) }
    }

    /**
     * Leaves AI Chat. Cancels an in-flight generation, then closes the conversation and engine
     * once the generation has stopped. An engine whose initialize() failed is not closed.
     */
    fun dispose() {
        if (!disposed.compareAndSet(false, true)) return
        val worker = synchronized(executorLock) { executor } ?: return
        worker.execute {
            if (phase == Phase.Generating) {
                requestCancel(activeGeneration)
                return@execute
            }
            closeConversationOnce()
            closeEngineOnce()
            phase = Phase.Closed
            publish()
            shutdownWorker()
        }
    }

    fun identifyPhoto(path: String): Flow<String> = flow {
        emit(OfflineIdentify(appContext).identify(path))
    }.flowOn(Dispatchers.IO)

    /** Looks up a typed description in the offline library. Does not start the chat model. */
    fun answerExplanation(text: String): Flow<String> = flow {
        emit(OfflineIdentify(appContext).answerExplanation(text))
    }.flowOn(Dispatchers.IO)

    private fun worker(): ExecutorService {
        synchronized(executorLock) {
            val existing = executor
            if (existing != null && !existing.isShutdown) return existing
            val created = Executors.newSingleThreadExecutor { runnable ->
                Thread(runnable, "litert-lm").apply { isDaemon = true }
            }
            executor = created
            return created
        }
    }

    private fun openEngineIfPresent() {
        if (findAvailableModelFile() == null) {
            phase = Phase.Idle
            errorMessage = null
            publish()
            return
        }
        openEngine()
    }

    private fun ensureReady(): Boolean {
        if (disposed.get()) return false
        if (phase == Phase.Failed) return false
        if (phase == Phase.Ready && engine?.isInitialized() == true && conversation?.isAlive == true) {
            return true
        }
        return openEngine()
    }

    private fun openEngine(): Boolean {
        phase = Phase.Initializing
        errorMessage = null
        publish()
        val opened = createInitializedEngine(MAX_NUM_TOKENS) ?: return false
        if (disposed.get()) {
            // initialize() succeeded, then the screen was destroyed.
            if (opened.isInitialized()) opened.close()
            phase = Phase.Closed
            publish()
            shutdownWorker()
            return false
        }
        engine = opened
        return recreateConversation()
    }

    /**
     * Returns an engine only after initialize() has stored a native handle.
     * On failure the local engine is discarded without close(), because close()
     * throws when no handle exists.
     */
    private fun createInitializedEngine(maxNumTokens: Int): Engine? {
        val modelFile = findAvailableModelFile() ?: return null
        val created = Engine(
            EngineConfig(
                modelPath = modelFile.absolutePath,
                backend = Backend.CPU(),
                maxNumTokens = maxNumTokens,
                cacheDir = appContext.cacheDir.absolutePath,
            ),
        )
        return try {
            val startedAt = SystemClock.elapsedRealtime()
            created.initialize()
            Log.i(
                TAG,
                "phase=initialize maxNumTokens=$maxNumTokens elapsedMs=${SystemClock.elapsedRealtime() - startedAt}",
            )
            if (created.isInitialized()) {
                created
            } else {
                noteFailure("Engine.initialize() returned without a live handle.")
                null
            }
        } catch (throwable: Throwable) {
            Log.e(
                TAG,
                "phase=initialize failed type=${throwable.javaClass.simpleName} maxNumTokens=$maxNumTokens",
                throwable,
            )
            if (maxNumTokens == MAX_NUM_TOKENS && isOutOfMemory(throwable) && !disposed.get()) {
                Log.i(TAG, "phase=initialize retry maxNumTokens=$RETRY_NUM_TOKENS")
                createInitializedEngine(RETRY_NUM_TOKENS)
            } else {
                noteFailure(failureText(throwable))
                null
            }
        }
    }

    private fun recreateConversation(): Boolean {
        val liveEngine = engine
        if (liveEngine == null || !liveEngine.isInitialized()) {
            noteFailure("The local model is not initialized.")
            return false
        }
        return try {
            conversation = liveEngine.createConversation(conversationConfig())
            phase = Phase.Ready
            errorMessage = null
            publish()
            true
        } catch (throwable: Throwable) {
            Log.e(TAG, "phase=conversation failed type=${throwable.javaClass.simpleName}", throwable)
            closeEngineOnce()
            noteFailure(failureText(throwable))
            false
        }
    }

    private fun beginGeneration(): Int {
        activeGeneration += 1
        terminalSeen = false
        cancelRequested = false
        phase = Phase.Generating
        publish()
        return activeGeneration
    }

    private fun requestCancel(generationId: Int) {
        if (generationId != activeGeneration || terminalSeen || phase != Phase.Generating) return
        if (cancelRequested) return
        val liveConversation = conversation
        if (liveConversation != null && liveConversation.isAlive) {
            cancelRequested = true
            try {
                liveConversation.cancelProcess()
                Log.i(TAG, "phase=cancel generation=$generationId")
            } catch (throwable: Throwable) {
                Log.e(TAG, "phase=cancel failed type=${throwable.javaClass.simpleName}", throwable)
            }
        }
    }

    private fun finishGeneration(generationId: Int, cancelled: Boolean) {
        if (generationId != activeGeneration || terminalSeen) return
        terminalSeen = true
        val poisoned = cancelled || cancelRequested
        cancelRequested = false
        if (poisoned || disposed.get()) {
            // CancelProcess poisons the conversation. Close it once, only after generation ends.
            closeConversationOnce()
        }
        if (disposed.get()) {
            closeEngineOnce()
            phase = Phase.Closed
            publish()
            shutdownWorker()
            return
        }
        val pendingSwitch = pendingSwitchModel
        pendingSwitchModel = null
        if (pendingSwitch != null) {
            performModelSwitch(pendingSwitch)
            return
        }
        if (poisoned) {
            recreateConversation()
        } else {
            phase = Phase.Ready
            publish()
        }
    }

    private fun closeConversationOnce() {
        val liveConversation = conversation
        conversation = null
        if (liveConversation != null && liveConversation.isAlive) {
            liveConversation.close()
        }
    }

    private fun closeEngineOnce() {
        val liveEngine = engine
        engine = null
        if (liveEngine != null && liveEngine.isInitialized()) {
            liveEngine.close()
        }
    }

    private fun shutdownWorker() {
        synchronized(executorLock) {
            executor?.shutdown()
        }
    }

    private fun noteFailure(message: String) {
        phase = Phase.Failed
        errorMessage = message
        publish()
    }

    private fun publish() {
        _statuses.value = computeStatus()
    }

    private fun computeStatus(): AiModelStatus {
        val modelFile = findAvailableModelFile()
        return when (phase) {
            Phase.Initializing, Phase.Closing -> AiModelStatus.Loading
            Phase.Failed -> AiModelStatus.Error(errorMessage ?: "The local model could not start.")
            Phase.Ready, Phase.Generating -> {
                if (modelFile == null) {
                    AiModelStatus.NotInstalled
                } else {
                    AiModelStatus.Ready(modelFile, isLoaded = true)
                }
            }
            Phase.Idle, Phase.Closed -> {
                if (modelFile == null) {
                    AiModelStatus.NotInstalled
                } else {
                    AiModelStatus.Ready(modelFile, isLoaded = false)
                }
            }
        }
    }

    private fun conversationConfig(): ConversationConfig {
        return ConversationConfig(
            systemInstruction = Contents.of("Answer the user's question directly."),
            thinkingConfig = ThinkingConfig(
                enableThinking = false,
                thinkingTokenBudget = THINKING_TOKEN_BUDGET,
            ),
            maxOutputToken = MAX_OUTPUT_TOKENS,
        )
    }

    private enum class Phase {
        Idle,
        Initializing,
        Ready,
        Generating,
        Closing,
        Closed,
        Failed,
    }

    companion object {
        private const val TAG = "LocalAiManager"
        private const val MAX_NUM_TOKENS = 1024
        private const val RETRY_NUM_TOKENS = 512
        private const val THINKING_TOKEN_BUDGET = 256
        private const val MAX_OUTPUT_TOKENS = 512

        private fun failureText(throwable: Throwable): String {
            val detail = throwable.message?.takeIf { it.isNotBlank() } ?: throwable.javaClass.simpleName
            return "${throwable.javaClass.simpleName}: $detail"
        }

        private fun isOutOfMemory(throwable: Throwable): Boolean {
            var current: Throwable? = throwable
            while (current != null) {
                if (current is OutOfMemoryError) return true
                val message = current.message?.lowercase().orEmpty()
                if (
                    "outofmemory" in message ||
                    "out of memory" in message ||
                    "failed to allocate" in message
                ) {
                    return true
                }
                current = current.cause
            }
            return false
        }
    }
}
