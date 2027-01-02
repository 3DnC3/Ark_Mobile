package com.example.arkmobile

import android.content.Context
import android.os.SystemClock
import timber.log.Timber
import com.example.arkmobile.ai.LiteRtChatCatalog
import com.example.arkmobile.ai.LiteRtModelRegistry
import com.example.arkmobile.ai.VisionCompanion
import com.example.arkmobile.ai.resource.AIResourceManager
import com.example.arkmobile.ai.resource.DeviceCapabilityDetector
import com.example.arkmobile.ai.resource.PowerResourceManager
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
import java.util.concurrent.atomic.AtomicInteger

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

enum class VisionStage {
    SWITCHING,
    ANALYZING,
    RESTORING,
}

data class VisionHandoffResult(
    val analysis: String?,
    /** True when the chat engine is loaded again, or when it was never unloaded. */
    val primaryRestored: Boolean,
    /** True after the chat engine was closed for this attempt. */
    val unloadedPrimary: Boolean,
    val failure: String?,
)

sealed class VisionEvent {
    data class Stage(val stage: VisionStage) : VisionEvent()
    data class Done(val result: VisionHandoffResult) : VisionEvent()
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
    /** File whose engine is actually in memory. Null when nothing is loaded. */
    private var engineFileName: String? = null
    @Volatile
    private var visionActive = false
    private val visionCancel = AtomicBoolean(false)
    private val visionSession = AtomicInteger(0)
    private val _visionLoaded = MutableStateFlow(false)
    val visionLoaded: StateFlow<Boolean> = _visionLoaded.asStateFlow()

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
    private val _switchMessage = MutableStateFlow<String?>(null)
    val switchMessage: StateFlow<String?> = _switchMessage.asStateFlow()

    fun consumeSwitchMessage() {
        _switchMessage.value = null
    }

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
        if (LiteRtChatCatalog.byFileName(selectedName)?.specialist == true) {
            // An older menu could select the vision file as the chat model.
            settingsManager.selectedAiModelFilename = ""
        }
        val effectiveName = settingsManager.selectedAiModelFilename
        val found = when {
            effectiveName.isNotBlank() &&
                File(modelsDir, effectiveName).let { it.isFile && it.length() > 0L } &&
                LiteRtChatCatalog.byFileName(effectiveName)?.specialist != true ->
                File(modelsDir, effectiveName)
            File(modelsDir, AppConstants.AI_MODEL_FILENAME).let { it.isFile && it.length() > 0L } ->
                File(modelsDir, AppConstants.AI_MODEL_FILENAME)
            else -> modelsDir.listFiles()?.firstOrNull { file ->
                file.isFile && file.length() > 0L &&
                    file.extension.equals("litertlm", ignoreCase = true) &&
                    LiteRtChatCatalog.byFileName(file.name)?.specialist != true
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
        val catalogModel = LiteRtChatCatalog.byFileName(modelFileName)
        if (catalogModel?.specialist == true) {
            _switchMessage.value = "${catalogModel.displayName} is the shared vision model. It loads only while a photograph is analyzed."
            publish()
            return
        }
        val modelsDir = storageManager.modelsDir
        val target = File(modelsDir, modelFileName)
        if (!target.isFile || target.length() <= 0L) {
            _switchMessage.value = "$modelFileName is not on this phone."
            publish()
            return
        }
        val loadedName = (computeStatus() as? AiModelStatus.Ready)
            ?.takeIf { it.isLoaded }
            ?.modelFile
            ?.name
        if (loadedName == modelFileName && phase == Phase.Ready) {
            publish()
            return
        }
        val block = memoryBlock(target)
        if (block != null) {
            _switchMessage.value = block
            publish()
            return
        }
        val previousLoaded = loadedName?.takeIf { it != modelFileName }
        settingsManager.selectedAiModelFilename = modelFileName
        invalidateModelFileCache()
        closeConversationOnce()
        closeEngineOnce()
        if (!previousLoaded.isNullOrBlank()) clearModelCache(previousLoaded)
        phase = Phase.Idle
        errorMessage = null
        if (openEngine()) {
            _switchMessage.value = null
            return
        }
        val reason = errorMessage ?: "The model could not start."
        clearModelCache(modelFileName)
        val restoreName = previousLoaded?.takeIf { name ->
            File(modelsDir, name).let { it.isFile && it.length() > 0L }
        }
        if (restoreName == null) {
            _switchMessage.value = reason
            return
        }
        settingsManager.selectedAiModelFilename = restoreName
        invalidateModelFileCache()
        closeConversationOnce()
        closeEngineOnce()
        phase = Phase.Idle
        errorMessage = null
        val restored = openEngine()
        _switchMessage.value = if (restored) {
            "Could not load $modelFileName. $reason The previous model is loaded again."
        } else {
            "Could not load $modelFileName. $reason No local model is loaded."
        }
    }

    /**
     * Unloads the chat model, runs one image question on Qwen2-VL, then loads
     * the same chat model again. The selected filename is not changed.
     * A memory block returns before anything is unloaded.
     */
    fun analyzePhotograph(imagePath: String, question: String): Flow<VisionEvent> = callbackFlow {
        if (disposed.get()) {
            close()
            return@callbackFlow
        }
        val producer = this
        fun emitEvent(event: VisionEvent) {
            producer.trySend(event)
        }
        val session = visionSession.incrementAndGet()
        visionCancel.set(false)
        val litertWorker = worker()
        litertWorker.execute {
            if (disposed.get()) {
                producer.close()
                return@execute
            }
            val result = runVisionHandoff(session, imagePath, question) { stage ->
                emitEvent(VisionEvent.Stage(stage))
            }
            emitEvent(VisionEvent.Done(result))
            producer.close()
        }
        awaitClose {
            if (visionSession.get() == session) visionCancel.set(true)
        }
    }.buffer(Channel.UNLIMITED)

    /** Closes the active conversation session to reset multi-turn chat memory. */
    fun clearConversation() {
        if (disposed.get()) return
        worker().execute {
            closeConversationOnce()
        }
    }

    /** Closes a stuck vision engine and reloads the selected chat model. */
    fun unloadVisionIfIdle() {
        if (disposed.get()) return
        visionCancel.set(true)
        visionSession.incrementAndGet()
        worker().execute {
            visionCancel.set(false)
            if (visionActive) return@execute
            if (engineFileName != LiteRtChatCatalog.visionModel().fileName) {
                publish()
                return@execute
            }
            closeConversationOnce()
            closeEngineOnce()
            clearModelCache(LiteRtChatCatalog.visionModel().fileName)
            phase = Phase.Idle
            errorMessage = null
            val restored = restoreSelectedPrimary()
            if (!restored) {
                _switchMessage.value = "The vision model was unloaded. The chat model could not be restored."
            }
        }
    }

    /**
     * Deletes only the shared vision file, its partial download, its registry
     * row, and its cache. Primary models are left in place. Turns vision off.
     */
    fun deleteVisionModel(onResult: ((Boolean) -> Unit)? = null) {
        if (disposed.get()) {
            onResult?.invoke(false)
            return
        }
        worker().execute {
            val model = LiteRtChatCatalog.visionModel()
            if (visionActive || engineFileName == model.fileName) {
                _switchMessage.value = "Unload the vision model before deleting it."
                publish()
                onResult?.invoke(false)
                return@execute
            }
            val dir = storageManager.modelsDir
            val file = File(dir, model.fileName)
            val partial = File(dir, "${model.fileName}.partial")
            if (file.exists() && !file.delete()) {
                _switchMessage.value = "The vision model could not be deleted."
                publish()
                onResult?.invoke(false)
                return@execute
            }
            partial.delete()
            LiteRtModelRegistry.remove(dir, model.fileName)
            clearModelCache(model.fileName)
            if (settingsManager.selectedAiModelFilename == model.fileName) {
                settingsManager.selectedAiModelFilename = ""
                invalidateModelFileCache()
            }
            settingsManager.visionEnabled = false
            publish()
            onResult?.invoke(true)
        }
    }

    /**
     * Deletes one chat model file, its partial download, registry row, and
     * cache. If it was the loaded or selected model, the engine is closed and
     * another installed chat model is opened when one is available.
     */
    fun deleteChatModel(modelFileName: String, onResult: ((Boolean) -> Unit)? = null) {
        if (disposed.get() || modelFileName.isBlank()) {
            onResult?.invoke(false)
            return
        }
        worker().execute {
            val model = LiteRtChatCatalog.byFileName(modelFileName)
            if (model?.specialist == true) {
                _switchMessage.value = "Use the vision controls to delete the vision model."
                publish()
                onResult?.invoke(false)
                return@execute
            }
            if (visionActive) {
                _switchMessage.value = "Wait for the image analysis to finish before deleting a model."
                publish()
                onResult?.invoke(false)
                return@execute
            }
            if (phase == Phase.Generating || phase == Phase.Initializing || phase == Phase.Closing) {
                _switchMessage.value = "Wait for the model to finish before deleting it."
                publish()
                onResult?.invoke(false)
                return@execute
            }
            val dir = storageManager.modelsDir
            val file = File(dir, modelFileName)
            val partial = File(dir, "$modelFileName.partial")
            val wasSelected = settingsManager.selectedAiModelFilename == modelFileName
            val wasActive = wasSelected || engineFileName == modelFileName ||
                findAvailableModelFile()?.name == modelFileName
            if (wasActive) {
                closeConversationOnce()
                closeEngineOnce()
                phase = Phase.Idle
                errorMessage = null
            }
            val existed = file.exists() || partial.exists()
            if (file.exists() && !file.delete()) {
                _switchMessage.value = "$modelFileName could not be deleted."
                publish()
                onResult?.invoke(false)
                return@execute
            }
            partial.delete()
            LiteRtModelRegistry.remove(dir, modelFileName)
            clearModelCache(modelFileName)
            if (wasSelected) {
                settingsManager.selectedAiModelFilename = ""
            }
            if (wasActive) {
                invalidateModelFileCache()
                closeConversationOnce()
                closeEngineOnce()
                phase = Phase.Idle
                errorMessage = null
                openEngineIfPresent()
            }
            publish()
            onResult?.invoke(existed)
        }
    }

    private fun runVisionHandoff(
        session: Int,
        imagePath: String,
        question: String,
        stage: (VisionStage) -> Unit,
    ): VisionHandoffResult {
        fun cancelled(): Boolean = visionCancel.get() || visionSession.get() != session
        if (
            phase == Phase.Generating ||
            phase == Phase.Initializing ||
            phase == Phase.Closing ||
            pendingSwitchModel != null ||
            visionActive
        ) {
            return VisionHandoffResult(
                analysis = null,
                primaryRestored = true,
                unloadedPrimary = false,
                failure = "The local model is still busy.",
            )
        }
        val vision = LiteRtChatCatalog.visionModel()
        val modelsDir = storageManager.modelsDir
        if (!LiteRtModelRegistry.isVerified(modelsDir, vision)) {
            return VisionHandoffResult(null, primaryRestored = true, unloadedPrimary = false, failure = "The vision model is not installed.")
        }
        val image = File(imagePath)
        if (!image.isFile || image.length() <= 0L) {
            return VisionHandoffResult(null, primaryRestored = true, unloadedPrimary = false, failure = "The photo is not on this phone.")
        }
        val visionFile = File(modelsDir, vision.fileName)
        val block = memoryBlock(visionFile)
        if (block != null) {
            return VisionHandoffResult(null, primaryRestored = true, unloadedPrimary = false, failure = block)
        }
        if (cancelled() || disposed.get()) {
            return VisionHandoffResult(null, primaryRestored = true, unloadedPrimary = false, failure = "Image analysis was stopped.")
        }
        val selectedBefore = settingsManager.selectedAiModelFilename
        visionActive = true
        var unloaded = false
        try {
            stage(VisionStage.SWITCHING)
            val loadedName = engineFileName
            unloaded = true
            closeConversationOnce()
            closeEngineOnce()
            if (!loadedName.isNullOrBlank()) clearModelCache(loadedName)
            phase = Phase.Idle
            errorMessage = null
            publish()
            if (cancelled() || disposed.get()) {
                val restored = restoreSelectedPrimary()
                return stoppedOrFailed(restored, "Image analysis was stopped.")
            }
            stage(VisionStage.ANALYZING)
            Timber.tag(TAG).i("phase=vision load file=${vision.fileName}")
            val opened = createInitializedEngine(visionFile, tokenBudgetFor(visionFile), vision = true)
            if (opened == null || disposed.get()) {
                if (opened != null && opened.isInitialized()) opened.close()
                clearModelCache(vision.fileName)
                val restored = restoreSelectedPrimary()
                val reason = errorMessage ?: "The vision model could not start."
                return VisionHandoffResult(null, restored, unloadedPrimary = true, failure = reason)
            }
            engine = opened
            engineFileName = vision.fileName
            _visionLoaded.value = true
            var analysis: String? = null
            try {
                val live = opened.createConversation(visionConversationConfig())
                conversation = live
                phase = Phase.Generating
                publish()
                if (!cancelled()) {
                    val message = live.sendMessage(
                        Contents.of(
                            Content.ImageFile(image.absolutePath),
                            Content.Text(VisionCompanion.analysisRequest(question)),
                        ),
                    )
                    analysis = message.contents.contents
                        .asSequence()
                        .filterIsInstance<Content.Text>()
                        .joinToString(separator = "") { it.text }
                        .trim()
                        .ifBlank { null }
                }
            } catch (throwable: Throwable) {
                Timber.tag(TAG).e(throwable, "phase=vision failed type=${throwable.javaClass.simpleName}")
                errorMessage = failureText(throwable)
                analysis = null
            } finally {
                closeConversationOnce()
                closeEngineOnce()
                clearModelCache(vision.fileName)
                phase = Phase.Idle
            }
            stage(VisionStage.RESTORING)
            val restored = restoreSelectedPrimary()
            if (settingsManager.selectedAiModelFilename != selectedBefore &&
                LiteRtChatCatalog.byFileName(selectedBefore)?.specialist != true
            ) {
                settingsManager.selectedAiModelFilename = selectedBefore
                invalidateModelFileCache()
            }
            if (cancelled()) {
                return stoppedOrFailed(restored, "Image analysis was stopped.")
            }
            if (analysis.isNullOrBlank()) {
                val reason = errorMessage ?: "The vision model returned no analysis."
                return VisionHandoffResult(null, restored, unloadedPrimary = true, failure = reason)
            }
            if (!restored) {
                return VisionHandoffResult(
                    analysis = analysis,
                    primaryRestored = false,
                    unloadedPrimary = true,
                    failure = "The photograph was analyzed, but the chat model could not be restored.",
                )
            }
            return VisionHandoffResult(analysis, primaryRestored = true, unloadedPrimary = true, failure = null)
        } catch (throwable: Throwable) {
            Timber.tag(TAG).e(throwable, "phase=vision handoff failed type=${throwable.javaClass.simpleName}")
            val restored = if (unloaded) {
                runCatching { restoreSelectedPrimary() }.getOrDefault(false)
            } else {
                true
            }
            return VisionHandoffResult(
                analysis = null,
                primaryRestored = restored,
                unloadedPrimary = unloaded,
                failure = failureText(throwable),
            )
        } finally {
            visionActive = false
            visionCancel.set(false)
        }
    }

    private fun stoppedOrFailed(restored: Boolean, failure: String): VisionHandoffResult {
        return VisionHandoffResult(
            analysis = null,
            primaryRestored = restored,
            unloadedPrimary = true,
            failure = failure,
        )
    }

    private fun restoreSelectedPrimary(): Boolean {
        closeConversationOnce()
        closeEngineOnce()
        phase = Phase.Idle
        errorMessage = null
        invalidateModelFileCache()
        if (findAvailableModelFile() == null) {
            publish()
            return false
        }
        return openEngine()
    }

    fun generateResponseStream(prompt: String, imagePath: String? = null): Flow<AiResponseEvent> = callbackFlow {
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
            if (
                phase == Phase.Initializing ||
                phase == Phase.Closing ||
                pendingSwitchModel != null ||
                visionActive
            ) {
                emitEvent(AiResponseEvent.Failed("The local model is still loading."))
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
            // Reuse active conversation to maintain multi-turn chat history context
            // until cleared or restarted.
            var liveConversation = conversation
            if (liveConversation == null || !liveConversation.isAlive) {
                if (!recreateConversation() || disposed.get()) {
                    if (!disposed.get()) {
                        emitEvent(AiResponseEvent.Failed(errorMessage ?: "The local model could not start."))
                    }
                    producer.close()
                    return@execute
                }
                liveConversation = conversation
            }
            if (liveConversation == null || !liveConversation.isAlive) {
                if (!disposed.get()) {
                    emitEvent(AiResponseEvent.Failed(errorMessage ?: "The local model could not start."))
                }
                producer.close()
                return@execute
            }

            if (!imagePath.isNullOrBlank()) {
                val acceptsImages = LiteRtChatCatalog.byFileName(
                    findAvailableModelFile()?.name.orEmpty(),
                )?.acceptsImages == true
                val image = File(imagePath)
                if (!acceptsImages) {
                    emitEvent(AiResponseEvent.Failed("The loaded model does not accept images."))
                    producer.close()
                    return@execute
                }
                if (!image.isFile || image.length() <= 0L) {
                    emitEvent(AiResponseEvent.Failed("The photo is not on this phone."))
                    producer.close()
                    return@execute
                }
                val generationId = beginGeneration()
                try {
                    val message = liveConversation.sendMessage(
                        Contents.of(
                            Content.ImageFile(image.absolutePath),
                            Content.Text(prompt),
                        ),
                    )
                    val text = message.contents.contents
                        .asSequence()
                        .filterIsInstance<Content.Text>()
                        .joinToString(separator = "") { it.text }
                    if (text.isBlank()) {
                        emitEvent(AiResponseEvent.Failed("The model returned no response. Please try again."))
                    } else {
                        emitEvent(AiResponseEvent.Text(text))
                    }
                    finishGeneration(generationId, cancelled = false)
                } catch (throwable: Throwable) {
                    Timber.tag(TAG).e(throwable, "phase=image failed type=${throwable.javaClass.simpleName}")
                    val cancelled = throwable is CancellationException
                    finishGeneration(generationId, cancelled = cancelled || cancelRequested)
                    if (cancelled) emitEvent(AiResponseEvent.Stopped) else emitEvent(AiResponseEvent.Failed(failureText(throwable)))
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
        visionCancel.set(true)
        visionSession.incrementAndGet()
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

    fun identifyPhoto(
        path: String,
        description: String? = null,
        context: com.example.arkmobile.identify.PlantContext? = null,
    ): Flow<IdentifyResult> = flow {
        emit(identifyUseCase.identifyPhoto(path, description, context))
    }.flowOn(Dispatchers.IO)

    fun identifySession(
        photos: List<com.example.arkmobile.identify.CapturedPlantPhoto>,
        description: String? = null,
        context: com.example.arkmobile.identify.PlantContext? = null,
    ): Flow<IdentifyResult> = flow {
        emit(identifyUseCase.identifySession(photos, description, context))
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
        val modelFile = findAvailableModelFile()
        if (modelFile == null) {
            phase = Phase.Idle
            errorMessage = null
            publish()
            return false
        }
        if (LiteRtChatCatalog.byFileName(modelFile.name)?.specialist == true) {
            noteFailure("${modelFile.name} is the shared vision model, not a chat model.")
            return false
        }
        val block = memoryBlock(modelFile)
        if (block != null) {
            closeConversationOnce()
            closeEngineOnce()
            noteFailure(block)
            return false
        }
        phase = Phase.Initializing
        errorMessage = null
        publish()
        // Never hold two engines: on this path the previous engine/conversation
        // is unusable, and leaking it would strand several GB of native memory.
        closeConversationOnce()
        closeEngineOnce()
        val tokens = tokenBudgetFor(modelFile)
        val opened = createInitializedEngine(modelFile, tokens) ?: return false
        if (disposed.get()) {
            // initialize() succeeded, then the screen was destroyed.
            if (opened.isInitialized()) opened.close()
            phase = Phase.Closed
            publish()
            shutdownWorker()
            return false
        }
        engine = opened
        engineFileName = modelFile.name
        _visionLoaded.value = false
        val ready = recreateConversation()
        if (ready) {
            Timber.tag(TAG).i(
                "phase=smoke conversation-ready file=${modelFile.name} maxNumTokens=$tokens",
            )
        }
        return ready
    }

    /**
     * Returns an engine only after initialize() has stored a native handle.
     * On failure the local engine is discarded without close(), because close()
     * throws when no handle exists.
     */
    private fun createInitializedEngine(
        modelFile: File,
        maxNumTokens: Int,
        vision: Boolean = false,
    ): Engine? {
        val created = if (vision) {
            Engine(
                EngineConfig(
                    modelPath = modelFile.absolutePath,
                    backend = Backend.CPU(),
                    visionBackend = Backend.CPU(),
                    maxNumTokens = maxNumTokens,
                    maxNumImages = 1,
                    cacheDir = modelCachePath(modelFile),
                ),
            )
        } else {
            Engine(
                EngineConfig(
                    modelPath = modelFile.absolutePath,
                    backend = Backend.CPU(),
                    maxNumTokens = maxNumTokens,
                    cacheDir = modelCachePath(modelFile),
                ),
            )
        }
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
                createInitializedEngine(modelFile, halved, vision)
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
        PowerResourceManager.setAiGenerating(true)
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
        PowerResourceManager.setAiGenerating(false)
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
        engineFileName = null
        _visionLoaded.value = false
        if (liveEngine != null && liveEngine.isInitialized()) {
            liveEngine.close()
        }
    }

    private fun shutdownWorker() {
        synchronized(executorLock) {
            executor?.shutdown()
        }
    }

    private fun tokenBudgetFor(modelFile: File): Int {
        val deviceBudget = AIResourceManager.contextTokenBudget(appContext)
        val modelBudget = LiteRtChatCatalog.byFileName(modelFile.name)?.contextTokens ?: deviceBudget
        return minOf(deviceBudget, modelBudget).coerceAtLeast(1024)
    }

    private fun memoryBlock(modelFile: File): String? {
        val model = LiteRtChatCatalog.byFileName(modelFile.name) ?: return null
        val snapshot = DeviceCapabilityDetector.snapshot(appContext)
        return LiteRtChatCatalog.blockReason(
            model,
            snapshot.availableRamBytes,
            snapshot.lowMemory,
        )
    }

    private fun modelCachePath(modelFile: File): String {
        val dir = File(appContext.cacheDir, "litert-lm/${modelFile.name}")
        dir.mkdirs()
        return dir.absolutePath
    }

    private fun clearModelCache(fileName: String) {
        if (fileName.isBlank()) return
        File(appContext.cacheDir, "litert-lm/$fileName").deleteRecursively()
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
                    AiModelStatus.Ready(modelFile, isLoaded = engineFileName == modelFile.name)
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

    private fun visionConversationConfig(): ConversationConfig {
        return ConversationConfig(
            systemInstruction = Contents.of(
                "You describe photographs for another assistant. " +
                    VisionCompanion.UNCERTAINTY +
                    " Use only what is visible.",
            ),
            thinkingConfig = ThinkingConfig(
                enableThinking = false,
                thinkingTokenBudget = THINKING_TOKEN_BUDGET,
            ),
            maxOutputToken = LiteRtChatCatalog.visionModel().maxOutputTokens,
        )
    }

    private fun conversationConfig(): ConversationConfig {
        val modelFile = findAvailableModelFile()
        val model = LiteRtChatCatalog.byFileName(modelFile?.name.orEmpty())
        val contextTokens = modelFile?.let { tokenBudgetFor(it) }
            ?: AIResourceManager.contextTokenBudget(appContext)
        val length = settingsManager.aiAnswerLength
        return ConversationConfig(
            systemInstruction = Contents.of(
                AiSettingsPolicy.systemInstructionForModel(
                    modelFile?.name,
                    settingsManager.aiAnswerStyle,
                    settingsManager.aiSafetyCaution,
                ),
            ),
            thinkingConfig = ThinkingConfig(
                enableThinking = false,
                thinkingTokenBudget = length.thinkingTokens,
            ),
            maxOutputToken = AiSettingsPolicy.outputTokenLimit(length, contextTokens),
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
                    "failed to allocate" in message ||
                    "resource_exhausted" in message
                ) {
                    return true
                }
                current = current.cause
            }
            return false
        }
    }
}
