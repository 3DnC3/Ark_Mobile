package com.example.arkmobile.identify

import android.content.Context
import android.graphics.Bitmap
import android.os.SystemClock
import com.example.arkmobile.PhotoBitmaps
import com.example.arkmobile.ai.resource.AIResourceManager
import com.example.arkmobile.ai.resource.OperatingMode
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import java.io.File
import java.io.FileOutputStream

/**
 * Describes a photo with the on-device Gemma vision model (downloaded once
 * at runtime, then fully offline). Returns null when the model is not
 * installed, fails to load, times out, or returns nothing usable — callers
 * fall back to the cheaper ML Kit labels.
 *
 * Loading the ~2.6 GB engine takes tens of seconds on CPU, so the loaded
 * engine is kept in [VisionEngineCache] and reused for later photos. It is
 * closed when the screen releases it or when a new description starts after
 * an idle period, instead of paying the cold-load cost on every tap.
 */
class GemmaVisionDescriber(context: Context) {

    private val appContext = context.applicationContext

    suspend fun describe(photoPath: String): VisionDescription? =
        withTimeoutOrNull(IdentifyConfig.DESCRIBE_TIMEOUT_MS) {
            describeCatching(photoPath)
        }

    private suspend fun describeCatching(photoPath: String): VisionDescription? =
        withContext(Dispatchers.IO) {
            // Never load the multi-gigabyte vision engine under memory
            // pressure: the cheaper BioCLIP/ML Kit stages already ran and
            // their result is returned instead.
            val mode = AIResourceManager.mode(appContext)
            if (mode == OperatingMode.LOW_MEMORY || mode == OperatingMode.EMERGENCY) {
                IdentifyLog.write(appContext, "vision skipped under $mode")
                return@withContext null
            }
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
            try {
                VisionEngineCache.withEngine(appContext, modelFile) { engine ->
                    IdentifyLog.write(appContext, "engine initialized=${engine.isInitialized()}")
                    if (!engine.isInitialized()) {
                        Timber.tag(TAG).w("vision engine initialize() left no live handle")
                        return@withEngine null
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
                            return@withEngine null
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

    companion object {
        private const val TAG = "ArkIdentify"

        /**
         * Drops the cached vision engine, e.g. when the screen is destroyed.
         * Safe to call from the main thread; an in-flight description closes
         * the engine itself once it finishes.
         */
        fun releaseEngine() = VisionEngineCache.release()
    }
}

/**
 * Process-wide holder for the large vision engine. Serializes descriptions
 * (an [Engine] runs one conversation at a time), keeps the engine between
 * photos, and closes it after [IDLE_TIMEOUT_MS] without use or when
 * [release] is requested.
 */
private object VisionEngineCache {

    private const val IDLE_TIMEOUT_MS = 4 * 60 * 1000L
    private const val TAG = "ArkIdentify"

    private val useMutex = Mutex()
    private val lock = Any()
    private var engine: Engine? = null
    private var creating = false
    private var inUse = 0
    private var releasePending = false
    private var lastUsedAt = 0L

    suspend fun <T> withEngine(
        context: Context,
        modelFile: File,
        block: suspend (Engine) -> T?,
    ): T? = useMutex.withLock {
        val acquired = acquire(context, modelFile) ?: return@withLock null
        try {
            block(acquired)
        } finally {
            releaseUse(acquired)
        }
    }

    private fun acquire(context: Context, modelFile: File): Engine? {
        synchronized(lock) {
            if (!modelFile.isFile || modelFile.length() != IdentifyConfig.VISION_MODEL_SIZE_BYTES) {
                closeLocked()
                return null
            }
            val idle = engine != null &&
                SystemClock.elapsedRealtime() - lastUsedAt > IDLE_TIMEOUT_MS
            if (idle || releasePending) closeLocked()
            engine?.let {
                inUse += 1
                return it
            }
            creating = true
        }

        val created = createEngine(context, modelFile)
        var discard: Engine? = null
        val result = synchronized(lock) {
            creating = false
            when {
                created == null -> null
                releasePending -> {
                    releasePending = false
                    discard = created
                    null
                }
                else -> {
                    engine = created
                    inUse += 1
                    lastUsedAt = SystemClock.elapsedRealtime()
                    created
                }
            }
        }
        discard?.let { runCatching { it.close() } }
        return result
    }

    private fun releaseUse(used: Engine) {
        var toClose: Engine? = null
        synchronized(lock) {
            inUse = (inUse - 1).coerceAtLeast(0)
            lastUsedAt = SystemClock.elapsedRealtime()
            if (engine === used && releasePending) {
                releasePending = false
                toClose = engine
                engine = null
            }
        }
        toClose?.let { runCatching { it.close() } }
    }

    fun release() {
        var toClose: Engine? = null
        synchronized(lock) {
            if (inUse > 0 || creating) {
                releasePending = true
            } else {
                toClose = engine
                engine = null
            }
        }
        toClose?.let { runCatching { it.close() } }
    }

    private fun closeLocked() {
        val live = engine
        engine = null
        live?.let { runCatching { it.close() } }
    }

    private fun createEngine(context: Context, modelFile: File): Engine? {
        val engine = runCatching {
            Engine(
                EngineConfig(
                    modelPath = modelFile.absolutePath,
                    backend = Backend.CPU(),
                    visionBackend = Backend.CPU(),
                    maxNumTokens = 2048,
                    maxNumImages = 1,
                    cacheDir = context.cacheDir.absolutePath,
                ),
            )
        }.getOrElse { error ->
            Timber.tag(TAG).w(error, "vision engine construction failed")
            IdentifyLog.write(context, "vision engine construction failed ${error.javaClass.simpleName}: ${error.message}")
            return null
        }
        return try {
            engine.initialize()
            engine
        } catch (throwable: Throwable) {
            runCatching { engine.close() }
            Timber.tag(TAG).w(throwable, "vision engine initialize failed")
            IdentifyLog.write(
                context,
                "vision engine initialize failed ${throwable.javaClass.simpleName}: ${throwable.message}",
            )
            null
        }
    }
}
