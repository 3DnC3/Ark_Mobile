package com.example.arkmobile

import android.content.Context
import android.os.SystemClock
import timber.log.Timber
import com.example.arkmobile.ai.resource.AIResourceManager
import com.example.arkmobile.identify.IdentifyResult
import com.example.arkmobile.identify.IdentifyUseCase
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
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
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
    private var unloadRequested = false
    private var pendingSwitchModel: String? = null

    /**
     * Resolved on first use and reused: the model file does not change unless
     * a switch/download/delete invalidates it, so status refreshes must not
     * stat the models directory on every publish.
     */
    @Volatile
    private var cachedModelFile: File? = null
    @Volatile
    private var modelFileResolved = false

    private val _statuses = MutableStateFlow<AiModelStatus>(AiModelStatus.Loading)
    val statuses: StateFlow<AiModelStatus> = _statuses.asStateFlow()

    init {
        // Resolve the installed-model state off the main thread; construction
        // happens from screens, and scanning the models directory here used to
        // block them.
        worker().execute {
            if (!disposed.get()) publish()
        }
    }

    /** Selected model file name from settings, without touching the filesystem. */
    val selectedModelFileName: String
        get() = settingsManager.selectedAiModelFilename

    fun findAvailableModelFile(): File? {
        if (modelFileResolved) return cachedModelFile
        return resolveModelFile()
    }

    private fun resolveModelFile(): File? {
        val modelsDir = storageManager.modelsDir
        val selectedName = settingsManager.selectedAiModelFilename
        val found = when {
            selectedName.isNotBlank() &&
                File(modelsDir, selectedName).let { it.isFile && it.length() > 0L } ->
                File(modelsDir, selectedName)
            File(modelsDir, AppConstants.AI_MODEL_FILENAME).let { it.isFile && it.length() > 0L } ->
                File(modelsDir, AppConstants.AI_MODEL_FILENAME)
            else -> modelsDir.listFiles()?.firstOrNull { file ->
                file.isFile && file.length() > 0L && file.extension.equals("litertlm", ignoreCase = true)
            }
        }
        cachedModelFile = found
        modelFileResolved = true
        return found
    }

    private fun invalidateModelFileCache() {
        modelFileResolved = false
        cachedModelFile = null
    }

    fun getModelStatus(): AiModelStatus = _statuses.value

    /** Starts engine initialization on the LiteRT thread when a model file is present. */
    fun start() {
        if (disposed.get()) return
        worker().execute {
            if (disposed.get()) return@execute
            if (
                phase == Phase.Initializing ||
                phase == Phase.Ready ||
                phase == Phase.Generating ||
                phase == Phase.Closing
            ) {
                return@execute
            }
            // A miss cached before the file was saved must not hide a finished download.
            invalidateModelFileCache()
            phase = Phase.Idle
            errorMessage = null
            openEngineIfPresent()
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

    fun refreshModel() {
        if (disposed.get()) return
        worker().execute {
            if (disposed.get()) return@execute
            invalidateModelFileCache()
            closeConversationOnce()
            closeEngineOnce()
            phase = Phase.Idle
            errorMessage = null
            openEngineIfPresent()
        }
    }

    private fun performModelSwitch(modelFileName: String) {
        settingsManager.selectedAiModelFilename = modelFileName
        invalidateModelFileCache()
        closeConversationOnce()
        closeEngineOnce()
        phase = Phase.Idle
        errorMessage = null
        openEngineIfPresent()
    }


    fun generateResponseStream(prompt: String): Flow<AiResponseEvent> = callbackFlow {
        if (disposed.get()) {
            close()
            return@callbackFlow
        }
        val producer = this
        fun emitEvent(event: AiResponseEvent) {
            // The flow uses an unbounded buffer (see buffer(Channel.UNLIMITED)
            // below), so this only fails after the collector has closed.
            // Never block the LiteRT callback thread waiting for a slow UI.
            producer.trySend(event)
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
            // Every question starts from a fresh conversation: a reused one
            // keeps the previous turns in its KV cache, which can steer a new
            // question toward the previous question's sources.
            if (!recreateConversation() || disposed.get()) {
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
            Timber.tag(TAG).i("phase=generate start generation=$generationId")
            val emittedContent = AtomicBoolean(false)
            val retriedEmpty = AtomicBoolean(false)
            fun sendAttempt() {
            try {
                val liveConversation = conversation
                    ?: throw IllegalStateException("The local model could not start.")
                liveConversation.sendMessageAsync(
                    prompt,
                    object : MessageCallback {
                        override fun onMessage(message: Message) {
                            if (generationId != activeGeneration) return
                            for ((name, text) in message.channels) {
                                if (text.isNotEmpty()) {
                                    emittedContent.set(true)
                                    emitEvent(AiResponseEvent.Channel(name, text))
                                }
                            }
                            val text = message.contents.contents
                                .asSequence()
                                .filterIsInstance<Content.Text>()
                                .joinToString(separator = "") { it.text }
                            if (text.isNotEmpty()) {
                                emittedContent.set(true)
                                emitEvent(AiResponseEvent.Text(text))
                            }
                        }

                        override fun onDone() {
                            Timber.tag(TAG).i(
                                "phase=generate done generation=$generationId elapsedMs=${SystemClock.elapsedRealtime() - startedAt}",
                            )
                            val empty = !emittedContent.get()
                            if (empty && !cancelRequested && generationId == activeGeneration &&
                                retriedEmpty.compareAndSet(false, true)
                            ) {
                                // Native side finished instantly with no output: the reused
                                // conversation's KV cache has filled the engine context size.
                                // Reset it and retry this prompt once on a fresh conversation
                                // instead of leaving the UI on an empty placeholder.
                                Timber.tag(TAG).w("phase=generate empty-retry generation=$generationId")
                                litertWorker.execute {
                                    closeConversationOnce()
                                    if (recreateConversation()) {
                                        sendAttempt()
                                    } else {
                                        emitEvent(AiResponseEvent.Failed(errorMessage ?: "The local model could not start."))
                                        finishGeneration(generationId, cancelled = false)
                                        producer.close()
                                    }
                                }
                                return
                            }
                            if (empty && generationId == activeGeneration) {
                                emitEvent(AiResponseEvent.Failed("The model returned no response. Please try again."))
                            }
                            litertWorker.execute { finishGeneration(generationId, cancelled = false) }
                            producer.close()
                        }

                        override fun onError(throwable: Throwable) {
                            Timber.tag(TAG).e(
                                throwable,
                                "phase=generate error generation=$generationId type=${throwable.javaClass.simpleName} elapsedMs=${SystemClock.elapsedRealtime() - startedAt}",
                            )
                            val cancelled = throwable is CancellationException
                            val empty = !emittedContent.get()
                            if (empty && !cancelled && !cancelRequested && generationId == activeGeneration &&
                                retriedEmpty.compareAndSet(false, true)
                            ) {
                                // Instant native failure with no output (e.g. prefill exceeding
                                // the remaining KV state). The conversation is poisoned from
                                // here on, so reset it and retry once on a fresh one.
                                Timber.tag(TAG).w("phase=generate empty-retry (error) generation=$generationId")
                                litertWorker.execute {
                                    closeConversationOnce()
                                    if (recreateConversation()) {
                                        sendAttempt()
                                    } else {
                                        emitEvent(AiResponseEvent.Failed(errorMessage ?: failureText(throwable)))
                                        finishGeneration(generationId, cancelled = false)
                                        producer.close()
                                    }
                                }
                                return
                            }
                            litertWorker.execute {
                                // Any error poisons the conversation for later turns (its
                                // native task state is failed), including mid-response ones.
                                finishGeneration(generationId, cancelled = cancelled || cancelRequested || !empty)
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
                Timber.tag(TAG).e(throwable, "phase=send failed type=${throwable.javaClass.simpleName}")
                terminalSeen = true
                cancelRequested = false
                // A synchronous send failure can leave the conversation poisoned
                // (e.g. KV state exhausted); always reset it for the next turn.
                closeConversationOnce()
                if (disposed.get()) {
                    closeEngineOnce()
                    phase = Phase.Closed
                    publish()
                    shutdownWorker()
                } else {
                    recreateConversation()
                }
                emitEvent(AiResponseEvent.Failed(failureText(throwable)))
                producer.close()
            }
            }
            sendAttempt()
        }
        awaitClose {
            // Collector cancellation does not stop native generation by itself.
            try {
                litertWorker.execute { requestCancel(activeGeneration) }
            } catch (rejected: RejectedExecutionException) {
                Timber.tag(TAG).i("phase=cancel skipped type=${rejected.javaClass.simpleName}")
            }
        }
    }.buffer(Channel.UNLIMITED)

    /** Asks the in-flight generation to stop. The conversation stays open until the terminal callback. */
    fun cancelGeneration() {
        if (disposed.get()) return
        val worker = synchronized(executorLock) { executor } ?: return
        worker.execute { requestCancel(activeGeneration) }
    }


    /**
     * Frees the engine when the system reports memory pressure, without
     * interrupting a running generation. The next [start] loads it again.
     */
    fun releaseIfIdle() {
        if (disposed.get()) return
        worker().execute {
            if (phase == Phase.Generating || phase == Phase.Initializing) return@execute
            closeConversationOnce()
            closeEngineOnce()
            phase = Phase.Idle
            errorMessage = null
            publish()
        }
    }

    /**
     * Closes the chat engine when the user leaves AI Chat. A reply that is
     * still generating is cancelled, and the engine closes when that turn ends.
     * The next [start] loads it again. Downloads are not touched.
     */
    fun unload() {
        if (disposed.get()) return
        worker().execute {
            if (disposed.get()) return@execute
            pendingSwitchModel = null
            if (phase == Phase.Generating) {
                unloadRequested = true
                requestCancel(activeGeneration)
                return@execute
            }
            unloadRequested = false
            closeConversationOnce()
            closeEngineOnce()
            phase = Phase.Idle
            errorMessage = null
            publish()
        }
    }

    private val identifyUseCase: IdentifyUseCase by lazy { IdentifyUseCase(appContext) }

    fun identifyPhoto(path: String, description: String? = null): Flow<IdentifyResult> = flow {
        emit(identifyUseCase.identifyPhoto(path, description))
    }.flowOn(Dispatchers.IO)

    /** Looks up a typed description in the offline library. Does not start the chat model. */
    fun answerExplanation(text: String): Flow<IdentifyResult> = flow {
        emit(identifyUseCase.identifyWithText(text))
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

    private fun ensureReady(): Boolean = when {
        disposed.get() -> false
        phase == Phase.Failed -> false
        (phase == Phase.Ready) && (engine?.isInitialized() == true) && (conversation?.isAlive == true) -> true
        else -> openEngine()
    }

    private fun openEngine(): Boolean {
        phase = Phase.Initializing
        errorMessage = null
        publish()
        // Never hold two engines: on this path the previous engine/conversation
        // is unusable, and leaking it would strand ~3GB of native memory.
        closeConversationOnce()
        closeEngineOnce()
        val opened = createInitializedEngine(AIResourceManager.contextTokenBudget(appContext)) ?: return false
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
            Timber.tag(TAG).i(
                "phase=initialize maxNumTokens=$maxNumTokens elapsedMs=${SystemClock.elapsedRealtime() - startedAt}",
            )
            if (created.isInitialized()) {
                created
            } else {
                noteFailure("Engine.initialize() returned without a live handle.")
                null
            }
        } catch (throwable: Throwable) {
            Timber.tag(TAG).e(
                throwable,
                "phase=initialize failed type=${throwable.javaClass.simpleName} maxNumTokens=$maxNumTokens",
            )
            val halved = maxNumTokens / 2
            if (halved >= 1024 && isOutOfMemory(throwable) && !disposed.get()) {
                Timber.tag(TAG).i("phase=initialize retry maxNumTokens=$halved")
                createInitializedEngine(halved)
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
        // Drop the previous conversation before allocating the new one so two
        // KV caches never coexist on a memory-tight device.
        closeConversationOnce()
        return try {
            conversation = liveEngine.createConversation(conversationConfig())
            phase = Phase.Ready
            errorMessage = null
            publish()
            true
        } catch (throwable: Throwable) {
            Timber.tag(TAG).e(throwable, "phase=conversation failed type=${throwable.javaClass.simpleName}")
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
                Timber.tag(TAG).i("phase=cancel generation=$generationId")
            } catch (throwable: Throwable) {
                Timber.tag(TAG).e(throwable, "phase=cancel failed type=${throwable.javaClass.simpleName}")
            }
        }
    }

    private fun finishGeneration(generationId: Int, cancelled: Boolean) {
        if (generationId != activeGeneration || terminalSeen) return
        terminalSeen = true
        val poisoned = cancelled || cancelRequested
        cancelRequested = false
        if (unloadRequested || disposed.get()) {
            closeConversationOnce()
            closeEngineOnce()
            pendingSwitchModel = null
            unloadRequested = false
            if (disposed.get()) {
                phase = Phase.Closed
                publish()
                shutdownWorker()
            } else {
                phase = Phase.Idle
                errorMessage = null
                publish()
            }
            return
        }
        if (poisoned) {
            // CancelProcess poisons the conversation. Close it once, only after generation ends.
            closeConversationOnce()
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
            systemInstruction = Contents.of(
                "Answer the user's question directly and truthfully. Give the single best answer, " +
                    "not a catalogue: do not enumerate every possibility or add unrelated material. " +
                    "Retrieved library sources may be unrelated to the question: use only what is " +
                    "relevant, and never force plant, edible or medicinal categories unless the " +
                    "question is about plants, food or medicine. " +
                    "Do not quote the Bible, scripture, or a verse reference unless the user asked about the Bible or a specific verse.",
            ),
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
        @Volatile
        private var sharedInstance: LocalAiManager? = null

        /**
         * The one process-wide manager. [ArkMobileApp] starts it so the last
         * selected model is already loading when the process starts. AI Chat
         * reuses that engine. The shared instance is never disposed by screens.
         */
        fun shared(context: Context): LocalAiManager =
            sharedInstance ?: synchronized(this) {
                sharedInstance ?: LocalAiManager(context.applicationContext).also { sharedInstance = it }
            }

        private const val TAG = "LocalAiManager"
        private const val THINKING_TOKEN_BUDGET = 256
        // Long answers used to stop mid-sentence at 512 tokens.
        private const val MAX_OUTPUT_TOKENS = 1024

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
