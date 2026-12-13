package com.example.arkmobile.identify

import android.content.Context
import android.graphics.Bitmap
import com.example.arkmobile.PhotoBitmaps
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import java.io.File
import java.io.FileOutputStream

/**
 * Describes a photo with the on-device Gemma vision model (downloaded once
 * at runtime, then fully offline). Returns null when the model is not
 * installed, fails to load, times out, or returns nothing usable — callers
 * fall back to [LabelFallbackDescriber].
 *
 * The engine is created per description and closed immediately afterwards:
 * keeping a second ~3 GB engine resident alongside the chat model risks
 * OOM on 8 GB phones. Load takes tens of seconds on CPU; acceptable for an
 * explicit user-initiated identification.
 */
class GemmaVisionDescriber(context: Context) {

    private val appContext = context.applicationContext

    suspend fun describe(photoPath: String): VisionDescription? =
        withTimeoutOrNull(IdentifyConfig.DESCRIBE_TIMEOUT_MS) {
            describeCatching(photoPath)
        }

    private suspend fun describeCatching(photoPath: String): VisionDescription? =
        withContext(Dispatchers.IO) {
            val modelFile = IdentifyConfig.visionModelFile(appContext)
            IdentifyLog.write(
                appContext,
                "describe start model=${modelFile.absolutePath} exists=${modelFile.isFile} " +
                    "len=${modelFile.length()} expected=${IdentifyConfig.VISION_MODEL_SIZE_BYTES} photo=$photoPath",
            )
            if (!modelFile.isFile || modelFile.length() != IdentifyConfig.VISION_MODEL_SIZE_BYTES) {
                Timber.tag(TAG).d("vision model not installed; skipping vision description")
                IdentifyLog.write(appContext, "vision model missing/wrong size; skipping")
                return@withContext null
            }
            val imageFile = prepareImage(photoPath)
            IdentifyLog.write(appContext, "prepareImage -> $imageFile")
            if (imageFile == null) return@withContext null
            var engine: Engine? = null
            try {
                engine = Engine(
                    EngineConfig(
                        modelPath = modelFile.absolutePath,
                        backend = Backend.CPU(),
                        visionBackend = Backend.CPU(),
                        maxNumTokens = 2048,
                        maxNumImages = 1,
                        cacheDir = appContext.cacheDir.absolutePath,
                    ),
                )
                engine.initialize()
                IdentifyLog.write(appContext, "engine initialized=${engine.isInitialized()}")
                if (!engine.isInitialized()) {
                    Timber.tag(TAG).w("vision engine initialize() left no live handle")
                    return@withContext null
                }
                val conversation = engine.createConversation(
                    ConversationConfig(systemInstruction = Contents.of(IdentifyConfig.DESCRIBE_SYSTEM_INSTRUCTION)),
                )
                try {
                    val message = conversation.sendMessage(
                        Contents.of(
                            Content.ImageFile(imageFile.absolutePath),
                            Content.Text(IdentifyConfig.DESCRIBE_PROMPT),
                        ),
                    )
                    val raw = message.contents.contents
                        .asSequence()
                        .filterIsInstance<Content.Text>()
                        .joinToString("") { it.text }
                    if (raw.isBlank()) {
                        Timber.tag(TAG).w("vision model returned empty text")
                        return@withContext null
                    }
                    val parsed = VisionDescriptionParser.parse(raw)
                    Timber.tag(TAG).i(
                        "described kind=%s name=%s unclear=%s",
                        parsed.kind, parsed.name, parsed.unclear,
                    )
                    IdentifyLog.write(
                        appContext,
                        "described kind=${parsed.kind} name=${parsed.name} " +
                            "color=${parsed.color} markings=${parsed.markings} unclear=${parsed.unclear}",
                    )
                    parsed.takeIf { !it.isBlank() || it.kind == SubjectKind.UNCLEAR }
                } finally {
                    runCatching { conversation.close() }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (throwable: Throwable) {
                Timber.tag(TAG).w(
                    throwable,
                    "vision description failed type=%s",
                    throwable.javaClass.simpleName,
                )
                IdentifyLog.write(
                    appContext,
                    "vision failed ${throwable.javaClass.simpleName}: ${throwable.message}",
                )
                null
            } finally {
                engine?.let { runCatching { it.close() } }
            }
        }

    /** Downscales the photo to a JPEG the vision encoder can consume. */
    private fun prepareImage(photoPath: String): File? {
        val bitmap: Bitmap = PhotoBitmaps.decodeUpright(photoPath, IdentifyConfig.MAX_VISION_IMAGE_SIDE)
            ?: return null
        val dir = File(appContext.filesDir, "identify").apply { mkdirs() }
        val out = File(dir, "vision_input.jpg")
        return try {
            FileOutputStream(out).use { stream ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 88, stream)
            }
            if (out.isFile && out.length() > 0L) out else null
        } catch (throwable: Throwable) {
            Timber.tag(TAG).w(throwable, "vision input preparation failed")
            null
        } finally {
            bitmap.recycle()
        }
    }

    private companion object {
        const val TAG = "ArkIdentify"
    }
}
