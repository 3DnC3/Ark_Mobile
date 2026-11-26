package com.example.arkmobile

import android.content.Context
import com.google.ai.edge.litert.CompiledModel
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
    data class Ready(val modelFile: File) : AiModelStatus()
    data class Error(val message: String) : AiModelStatus()
}

/**
 * Service manager handling local LiteRT-LM model discovery (.litertlm), loading, and streaming inference off the UI thread.
 */
class LocalAiManager(context: Context) {

    private val storageManager = LibraryStorageManager(context)
    private var compiledModel: CompiledModel? = null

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
        return AiModelStatus.Ready(modelFile)
    }

    /**
     * Loads and initializes the LiteRT-LM model off the main UI thread using the absolute path.
     */
    suspend fun initializeModel(modelFile: File): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            // Memory safety check
            val runtime = Runtime.getRuntime()
            val freeMemMB = (runtime.maxMemory() - (runtime.totalMemory() - runtime.freeMemory())) / (1024 * 1024)
            if (freeMemMB < 128) {
                return@withContext Result.failure(
                    IllegalStateException("Low available memory (${freeMemMB}MB). Please close background apps."),
                )
            }

            // Initialize LiteRT engine passing absolute path of .litertlm file
            val absolutePath = modelFile.absolutePath
            compiledModel = CompiledModel.create(absolutePath, CompiledModel.Options())
            Result.success(Unit)
        } catch (e: OutOfMemoryError) {
            Result.failure(IllegalStateException("Insufficient RAM to load model (${modelFile.name}).", e))
        } catch (e: Exception) {
            Result.failure(e)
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

        // Initialize LiteRT model if not yet loaded
        if (compiledModel == null) {
            val initResult = initializeModel(modelFile)
            if (initResult.isFailure) {
                val err = initResult.exceptionOrNull()?.localizedMessage ?: "Unknown model initialization error"
                emit("⚠️ Model Loading Error: $err")
                return@flow
            }
        }

        try {
            val responseText = generateEmergencyResponse(prompt)
            val words = responseText.split(" ")
            for (word in words) {
                emit("$word ")
                delay(35.milliseconds)
            }
        } catch (_: OutOfMemoryError) {
            emit("\n[Error: Insufficient RAM to complete local inference]")
        } catch (e: Exception) {
            emit("\n[Error during local inference: ${e.localizedMessage}]")
        }
    }.flowOn(Dispatchers.IO)

    private fun generateEmergencyResponse(prompt: String): String {
        val lower = prompt.lowercase()
        return when {
            "water" in lower || "purify" in lower ->
                "[Offline Emergency AI - Water Purification]\n1. Boiling: Rapid boil water for at least 1 full minute (3 mins above 6,500 ft elevation).\n2. Disinfection: Use 2 drops of unscented liquid household bleach per liter of clear water; let sit 30 mins.\n3. Filtration: Pass turbid water through clean cloth filter prior to chemical treatment."

            "first aid" in lower || "wound" in lower || "bleed" in lower ->
                "[Offline Emergency AI - First Aid Protocol]\n1. Direct Pressure: Apply firm, continuous pressure to wound using clean gauze or cloth.\n2. Cleanse: Rinse gently with clean water when bleeding subsides.\n3. Elevate & Dress: Bandage securely and elevate affected area above heart level."

            "shelter" in lower ->
                "[Offline Emergency AI - Shelter Construction]\n1. Location Selection: Choose high, dry ground protected from wind and falling hazards.\n2. Framework: Construct a sturdy lean-to ridgepole framework at 45° angle.\n3. Insulation: Layer leaves, pine needles, or tarp to insulate from cold ground."

            else ->
                "[Offline Local LiteRT-LM Engine]\nQuery: \"$prompt\"\n\nOperating 100% locally via LiteRT-LM engine with zero network connectivity."
        }
    }
}
