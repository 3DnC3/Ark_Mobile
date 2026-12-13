package com.example.arkmobile.identify

import android.content.Context
import android.graphics.BitmapFactory
import com.example.arkmobile.PhotoBitmaps
import com.example.arkmobile.ai.resource.AIResourceManager
import com.example.arkmobile.library.ZimArchive
import com.example.arkmobile.library.ZimImageParsing
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.imageembedder.ImageEmbedder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import kotlin.coroutines.coroutineContext
import kotlin.math.sqrt

/** One plant-database article linked to its representative photo embedding. */
data class VisualCandidate(
    val articlePath: String,
    val title: String,
    val similarity: Double,
)

/** Pure vector helpers (unit-tested). */
object VisualMath {

    fun cosine(a: FloatArray, b: FloatArray): Double {
        if (a.isEmpty() || b.isEmpty() || a.size != b.size) return 0.0
        var dot = 0.0
        var normA = 0.0
        var normB = 0.0
        for (i in a.indices) {
            val x = a[i].toDouble()
            val y = b[i].toDouble()
            dot += x * y
            normA += x * x
            normB += y * y
        }
        if (normA == 0.0 || normB == 0.0) return 0.0
        return dot / (sqrt(normA) * sqrt(normB))
    }
}

/**
 * Visual similarity search over the plant database's own photos.
 *
 * A one-time background index embeds the first displayable photo of every
 * plant article with the bundled MediaPipe MobileNetV3 embedder (10.9 MB
 * asset, Apache-2.0, no Play Services needed). Index format is an append
 * stream of (articlePath, title, dim, floats) records in internal files,
 * so an interrupted build resumes by skipping recorded paths. Queries
 * embed the user's photo the same way and scan the index by cosine
 * similarity — sequential dot products over ~15k×1024 floats, no big RAM.
 */
object PlantVisualSearch {

    private const val TAG = "ArkIdentify"
    private const val INDEX_FILE = "plant-image-index.bin"
    private const val DONE_MARKER = "plant-image-index.done"
    private const val MODEL_ASSET = "mobilenet_v3_large.tflite"
    private const val MAX_ARTICLE_BYTES = 2_000_000
    private const val MAX_IMAGE_BYTES = 2_000_000

    // Single-flight build guard + one shared embedder. MediaPipe's native
    // createFromOptions crashed (tombstone) when an identify search ran
    // while a background build was starting its own embedder, and two
    // concurrent builds could interleave appends into the index file.
    // Builds are now single-flight, and build/search share one embedder
    // whose creation and embed() calls are serialized on [embedderLock].
    private val building = java.util.concurrent.atomic.AtomicBoolean(false)
    private val embedderLock = Any()

    @Volatile
    private var sharedEmbedder: ImageEmbedder? = null

    fun indexFile(context: Context): File = File(context.applicationContext.filesDir, INDEX_FILE)

    private fun doneMarker(context: Context): File =
        File(context.applicationContext.filesDir, DONE_MARKER)

    fun isIndexComplete(context: Context, zimFile: File): Boolean {
        val marker = doneMarker(context)
        if (!marker.isFile) return false
        val recorded = runCatching { marker.readText().trim() }.getOrNull() ?: return false
        val parts = recorded.split("|")
        // v2 marker: path|size|mtime|articleCount (v1 three-field markers
        // came from the capped enumeration and count as incomplete).
        if (parts.size != 4) return false
        return parts[0] == zimFile.absolutePath &&
            parts[1] == zimFile.length().toString() &&
            parts[2] == zimFile.lastModified().toString() &&
            (parts[3].toIntOrNull() ?: 0) > 0
    }

    /** Launches a background build if the plant DB exists and the index is stale. */
    fun maybeBuildAsync(context: Context) {
        val appContext = context.applicationContext
        val zimFile = PlantDatabase.destination(appContext) ?: return
        if (!zimFile.isFile) return
        if (isIndexComplete(appContext, zimFile)) return
        if (!building.compareAndSet(false, true)) return
        CoroutineScope(Dispatchers.IO).launch {
            try {
                runCatching { buildIndex(appContext, zimFile) }
                    .onFailure { error ->
                        if (error !is CancellationException) {
                            Timber.tag(TAG).w(error, "plant image index build failed")
                        }
                    }
            } finally {
                building.set(false)
            }
        }
    }

    suspend fun buildIndex(
        context: Context,
        zimFile: File,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): Int = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val embedder = sharedEmbedder(appContext) ?: return@withContext 0
        run {
            val index = indexFile(appContext)
            val donePaths = readIndexPaths(index)
            val archive = ZimArchive.open(appContext, zimFile)
            try {
                val articlePaths = archive.allArticlePaths(MAX_ARTICLES)
                if (articlePaths.isEmpty()) return@withContext 0
                var written = 0
                DataOutputStream(java.io.FileOutputStream(index, true).buffered()).use { out ->
                    articlePaths.forEachIndexed { position, articlePath ->
                        coroutineContext.ensureActive()
                        if (position % 50 == 0 && position > 0 &&
                            !AIResourceManager.shouldIndexNow(appContext, deferrable = true)
                        ) {
                            Timber.tag(TAG).i("plant image index paused by resource policy at %s", position)
                            return@withContext written
                        }
                        if (articlePath !in donePaths) {
                            val embedded = embedArticleImage(appContext, embedder, archive, articlePath)
                            if (embedded != null) {
                                out.writeUTF(articlePath)
                                out.writeUTF(embedded.first)
                                out.writeInt(embedded.second.size)
                                for (value in embedded.second) out.writeFloat(value)
                                written += 1
                                donePaths += articlePath
                            }
                        }
                        if (position % 100 == 0) {
                            out.flush()
                            onProgress(position, articlePaths.size)
                        }
                    }
                    out.flush()
                }
                onProgress(articlePaths.size, articlePaths.size)
                doneMarker(appContext).writeText(
                    "${zimFile.absolutePath}|${zimFile.length()}|${zimFile.lastModified()}|${articlePaths.size}",
                )
                Timber.tag(TAG).i("plant image index complete: %s entries", donePaths.size)
                written
            } finally {
                archive.close()
            }
        }
    }

    /** Embeds the photo and returns the most similar plant articles. */
    suspend fun search(
        context: Context,
        photoPath: String,
        topK: Int = 5,
    ): List<VisualCandidate> = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val index = indexFile(appContext)
        if (!index.isFile || index.length() == 0L) return@withContext emptyList()
        val embedder = sharedEmbedder(appContext) ?: return@withContext emptyList()
        run {
            val bitmap = PhotoBitmaps.decodeUpright(photoPath, 512) ?: return@withContext emptyList()
            val query = try {
                embedBitmap(embedder, bitmap)
            } finally {
                bitmap.recycle()
            } ?: return@withContext emptyList()
            val scored = mutableListOf<VisualCandidate>()
            readEntries(index) { articlePath, title, vector ->
                val similarity = VisualMath.cosine(query, vector)
                if (similarity >= IdentifyConfig.VISUAL_MIN_SIMILARITY) {
                    scored += VisualCandidate(articlePath, title, similarity)
                }
            }
            scored.sortedByDescending { it.similarity }.take(topK)
        }
    }

    private fun embedArticleImage(
        context: Context,
        embedder: ImageEmbedder,
        archive: ZimArchive,
        articlePath: String,
    ): Pair<String, FloatArray>? {
        val item = runCatching { archive.get(articlePath) }.getOrNull() ?: return null
        if (item.tooLarge || item.bytes.isEmpty() || item.bytes.size > MAX_ARTICLE_BYTES) return null
        for (src in ZimImageParsing.extractImageSources(item.bytes)) {
            val resolved = ZimImageParsing.resolveImagePath(articlePath, src) ?: continue
            val image = runCatching { archive.get(resolved) }.getOrNull() ?: continue
            if (image.tooLarge || image.bytes.isEmpty() || image.bytes.size > MAX_IMAGE_BYTES) continue
            if (!ZimImageParsing.isDisplayableImageMime(image.mime)) continue
            val bitmap = BitmapFactory.decodeByteArray(image.bytes, 0, image.bytes.size) ?: continue
            val vector = try {
                embedBitmap(embedder, bitmap)
            } finally {
                bitmap.recycle()
            }
            if (vector != null) return item.title.ifBlank { articlePath } to vector
        }
        return null
    }

    /** The one process-wide embedder (created once, under lock; never
     *  closed — build and search share it for the process lifetime). */
    private fun sharedEmbedder(context: Context): ImageEmbedder? {
        sharedEmbedder?.let { return it }
        return synchronized(embedderLock) {
            sharedEmbedder ?: createEmbedder(context).also { sharedEmbedder = it }
        }
    }

    private fun createEmbedder(context: Context): ImageEmbedder? = runCatching {
        val baseOptions = BaseOptions.builder()
            .setModelAssetPath(MODEL_ASSET)
            .build()
        val options = ImageEmbedder.ImageEmbedderOptions.builder()
            .setBaseOptions(baseOptions)
            .setRunningMode(RunningMode.IMAGE)
            .setL2Normalize(true)
            .setQuantize(false)
            .build()
        ImageEmbedder.createFromOptions(context, options)
    }.getOrElse { error ->
        Timber.tag(TAG).w(error, "image embedder unavailable")
        IdentifyLog.write(context, "embedder unavailable ${error.javaClass.simpleName}: ${error.message}")
        null
    }

    private fun embedBitmap(embedder: ImageEmbedder, bitmap: android.graphics.Bitmap): FloatArray? =
        runCatching {
            // Serialize native embed() calls on the shared instance so a
            // background build and a user search never enter MediaPipe
            // concurrently.
            synchronized(embedderLock) {
                val image = BitmapImageBuilder(bitmap).build()
                val result = embedder.embed(image)
                result.embeddingResult().embeddings().firstOrNull()?.floatEmbedding()
            }
        }.getOrNull()

    private fun readIndexPaths(index: File): MutableSet<String> {
        val paths = mutableSetOf<String>()
        if (!index.isFile) return paths
        readEntriesQuiet(index) { articlePath, _, _ -> paths += articlePath }
        return paths
    }

    internal fun readEntries(
        index: File,
        onEntry: (articlePath: String, title: String, vector: FloatArray) -> Unit,
    ) = readEntriesQuiet(index, onEntry)

    private fun readEntriesQuiet(
        index: File,
        onEntry: (articlePath: String, title: String, vector: FloatArray) -> Unit,
    ) {
        try {
            DataInputStream(index.inputStream().buffered()).use { input ->
                while (true) {
                    val articlePath = try {
                        input.readUTF()
                    } catch (_: EOFException) {
                        break
                    }
                    val title = input.readUTF()
                    val dim = input.readInt()
                    if (dim <= 0 || dim > 8192) break
                    val vector = FloatArray(dim)
                    for (i in 0 until dim) vector[i] = input.readFloat()
                    onEntry(articlePath, title, vector)
                }
            }
        } catch (_: Exception) {
            // Truncated tail from an interrupted append: keep what read cleanly.
        }
    }

    private const val MAX_ARTICLES = 300_000
}
