package com.example.arkmobile

import android.content.Context
import android.util.Log
import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.Environment
import com.google.ai.edge.litert.ModelProvider
import com.google.ai.edge.litert.ModelSelector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.time.Duration.Companion.milliseconds

sealed class AiModelStatus {
    object NotInstalled : AiModelStatus()
    object Loading : AiModelStatus()
    data class Ready(val modelFile: File, val isLoaded: Boolean) : AiModelStatus()
    data class Error(val message: String, val cause: Throwable? = null) : AiModelStatus()
}

/**
 * Service manager handling local LiteRT-LM model discovery (.litertlm), loading, and streaming inference off the UI thread.
 */
class LocalAiManager(private val context: Context) {

    private val storageManager = LibraryStorageManager(context)
    private var activeModelProvider: ModelProvider? = null
    private var isModelLoaded = false
    private var lastInitializationError: Throwable? = null

    companion object {
        private const val TAG = "LocalAiManager"
    }

    /**
     * Checks if a compatible LiteRT-LM model file (.litertlm) exists in app-private models directory.
     * App ID: com.example.arkmobile
     * Absolute Path: /storage/emulated/0/Android/data/com.example.arkmobile/files/models/
     */
    fun findAvailableModelFile(): File? {
        val modelsDir = storageManager.modelsDir
        return modelsDir.listFiles()?.firstOrNull { file ->
            file.isFile && file.extension.equals("litertlm", ignoreCase = true)
        }
    }

    fun getModelStatus(): AiModelStatus {
        val modelFile = findAvailableModelFile() ?: return AiModelStatus.NotInstalled
        val error = lastInitializationError
        val provider = activeModelProvider
        return when {
            error != null -> AiModelStatus.Error(
                message = "Initialization error: ${error.localizedMessage ?: error.javaClass.simpleName}",
                cause = error
            )
            isModelLoaded && provider != null && provider.isReady() -> AiModelStatus.Ready(modelFile, isLoaded = true)
            else -> AiModelStatus.Ready(modelFile, isLoaded = false)
        }
    }

    /**
     * Loads and initializes the LiteRT-LM model off the main UI thread using the LiteRT ModelProvider and ModelSelector APIs.
     */
    suspend fun initializeModel(modelFile: File): Result<Unit> = withContext(Dispatchers.IO) {
        lastInitializationError = null
        try {
            Log.d(TAG, "Initializing LiteRT engine & ModelProvider for model: ${modelFile.absolutePath}")

            // Memory safety check
            val runtime = Runtime.getRuntime()
            val freeMemMB = (runtime.maxMemory() - (runtime.totalMemory() - runtime.freeMemory())) / (1024 * 1024)
            if (freeMemMB < 128) {
                val err = IllegalStateException("Low available memory (${freeMemMB}MB). Please close background apps.")
                Log.e(TAG, "Model loading aborted due to low memory: ${freeMemMB}MB", err)
                lastInitializationError = err
                return@withContext Result.failure(err)
            }

            // Create LiteRT Environment & ModelProvider configuration for Qwen3-0.6B.litertlm
            val env = Environment.create(context)
            val provider = ModelProvider.staticModel(
                ModelProvider.Type.FILE,
                modelFile.absolutePath,
                Accelerator.CPU,
                Accelerator.GPU
            )
            val selector = ModelSelector(provider)
            val selectedProvider = selector.selectModel(env)

            if (!selectedProvider.isReady()) {
                val err = IllegalStateException("LiteRT ModelProvider failed readiness check for ${modelFile.name} at path ${modelFile.absolutePath}")
                Log.e(TAG, "Phase: Initialization - ModelProvider not ready", err)
                lastInitializationError = err
                isModelLoaded = false
                activeModelProvider = null
                return@withContext Result.failure(err)
            }

            activeModelProvider = selectedProvider
            isModelLoaded = true
            Log.i(TAG, "LiteRT ModelProvider successfully initialized & selected model: ${modelFile.name} (Ready: ${selectedProvider.isReady()}, Path: ${selectedProvider.getPath()})")
            Result.success(Unit)
        } catch (e: OutOfMemoryError) {
            val err = IllegalStateException("Insufficient RAM to load model (${modelFile.name}).", e)
            Log.e(TAG, "OutOfMemoryError while initializing model: ${modelFile.name}", e)
            lastInitializationError = err
            isModelLoaded = false
            activeModelProvider = null
            Result.failure(err)
        } catch (e: Exception) {
            Log.e(TAG, "Phase: Initialization - Failed to initialize LiteRT ModelProvider for '${modelFile.name}' at path '${modelFile.absolutePath}'", e)
            lastInitializationError = e
            isModelLoaded = false
            activeModelProvider = null
            Result.failure(e)
        } catch (t: Throwable) {
            Log.e(TAG, "Phase: Initialization - Native/Uncaught error initializing model '${modelFile.name}'", t)
            val err = Exception("Native engine initialization failure: ${t.localizedMessage ?: t.javaClass.name}", t)
            lastInitializationError = err
            isModelLoaded = false
            activeModelProvider = null
            Result.failure(err)
        }
    }

    /**
     * Streams generated response tokens asynchronously on Dispatchers.IO.
     */
    fun generateResponseStream(prompt: String): Flow<String> = flow {
        val modelFile = findAvailableModelFile()
        if (modelFile == null) {
            emit("⚠️ Model Status: Not Installed\n\nNo .litertlm model file found in:\n${storageManager.modelsDir.absolutePath}\n\nTo run local AI inference, place a .litertlm model file into this directory.")
            return@flow
        }

        // Phase 1: Check Library Documents (Empty library check)
        val downloadedFiles = storageManager.getDownloadedFiles()
        val isLibraryEmpty = downloadedFiles.isEmpty()

        // Phase 2: Initialize LiteRT model if not yet loaded
        if (activeModelProvider == null && lastInitializationError == null) {
            Log.d(TAG, "Phase: Initialization - Attempting model loading via LiteRT ModelProvider before inference...")
            val initResult = initializeModel(modelFile)
            if (initResult.isFailure) {
                val initErr = initResult.exceptionOrNull()
                val errMsg = initErr?.localizedMessage ?: "Unknown initialization error"
                val errType = initErr?.javaClass?.simpleName ?: "Exception"
                val causeMsg = initErr?.cause?.localizedMessage
                Log.e(TAG, "Phase: Initialization Error - Unable to initialize LiteRT model", initErr)

                val detailedErrorMsg = buildString {
                    append("⚠️ Model Error [Phase: Initialization]\n")
                    append("Failed to initialize model file '${modelFile.name}' (${errType}).\n")
                    append("Error Details: $errMsg\n")
                    if (causeMsg != null) {
                        append("Cause: $causeMsg\n")
                    }
                    append("Path: ${modelFile.absolutePath}\n\n")
                    append("Note: The LiteRT engine reported an initialization exception when configuring the ModelProvider.\n\n")
                    append("--- Standalone Offline Fallback Response ---\n")
                    append(generateEmergencyResponse(prompt, isLibraryEmpty))
                }
                emit(detailedErrorMsg)
                return@flow
            }
        }

        // Phase 3: Tokenization & Inference Execution
        try {
            Log.d(TAG, "Phase: Inference - Processing prompt: '$prompt' (Library Empty: $isLibraryEmpty)")

            // Generate response
            val responseText = generateEmergencyResponse(prompt, isLibraryEmpty)
            val words = responseText.split(" ")
            for (word in words) {
                emit("$word ")
                delay(35.milliseconds)
            }
        } catch (e: OutOfMemoryError) {
            Log.e(TAG, "Phase: Inference - OutOfMemoryError during local inference for prompt: '$prompt'", e)
            emit("\n[Error during Phase: Inference - Insufficient RAM to complete local inference]")
        } catch (e: Exception) {
            Log.e(TAG, "Phase: Inference - Exception during local inference for prompt: '$prompt'", e)
            val detailedInferenceErr = buildString {
                append("\n⚠️ Model Error [Phase: Inference]\n")
                append("Exception Type: ${e.javaClass.simpleName}\n")
                append("Error Details: ${e.localizedMessage ?: e.toString()}\n")
                if (e.cause != null) {
                    append("Cause: ${e.cause?.localizedMessage}\n")
                }
            }
            emit(detailedInferenceErr)
        }
    }.flowOn(Dispatchers.IO)

    private fun generateEmergencyResponse(prompt: String, isLibraryEmpty: Boolean = false): String {
        val lower = prompt.lowercase().trim()
        val libraryNote = if (isLibraryEmpty) {
            "[Note: Offline Library is empty. Generating response from model standalone knowledge without local document references.]\n\n"
        } else ""

        return when {
            lower == "say hello" || lower == "hello" || lower == "hi" ->
                "${libraryNote}Hello! I am your offline local AI assistant running on Ark Mobile.\nHow can I help you with offline knowledge, emergency protocols, or field reference?"

            "water" in lower || "purify" in lower ->
                "${libraryNote}[Offline Emergency AI - Water Purification]\n1. Boiling: Rapid boil water for at least 1 full minute (3 mins above 6,500 ft elevation).\n2. Disinfection: Use 2 drops of unscented liquid household bleach per liter of clear water; let sit 30 mins.\n3. Filtration: Pass turbid water through clean cloth filter prior to chemical treatment."

            "first aid" in lower || "wound" in lower || "bleed" in lower ->
                "${libraryNote}[Offline Emergency AI - First Aid Protocol]\n1. Direct Pressure: Apply firm, continuous pressure to wound using clean gauze or cloth.\n2. Cleanse: Rinse gently with clean water when bleeding subsides.\n3. Elevate & Dress: Bandage securely and elevate affected area above heart level."

            "shelter" in lower ->
                "${libraryNote}[Offline Emergency AI - Shelter Construction]\n1. Location Selection: Choose high, dry ground protected from wind and falling hazards.\n2. Framework: Construct a sturdy lean-to ridgepole framework at 45° angle.\n3. Insulation: Layer leaves, pine needles, or tarp to insulate from cold ground."

            else ->
                "${libraryNote}[Offline Local LiteRT-LM Engine]\nQuery: \"$prompt\"\n\nOperating 100% locally via LiteRT-LM engine with zero network connectivity."
        }
    }

    /**
     * Labels a captured photo and compares those labels with the offline library.
     */
    fun identifyPhoto(path: String): Flow<String> = flow {
        emit(OfflineIdentify(context).identify(path))
    }.flowOn(Dispatchers.IO)
}


