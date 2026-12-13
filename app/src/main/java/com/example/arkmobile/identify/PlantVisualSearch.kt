package com.example.arkmobile.identify

import android.content.Context
import android.graphics.BitmapFactory
import com.example.arkmobile.PhotoBitmaps
import com.example.arkmobile.ai.resource.AIResourceManager
import com.example.arkmobile.library.ZimArchive
import com.example.arkmobile.library.ZimImageParsing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.BufferedOutputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.RandomAccessFile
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

    /** Genus token of an article title ("Tradescantia virginiana - Spiderwort" → "tradescantia"). */
    fun genusOf(title: String): String =
        title.trim().substringBefore(' ').trim().lowercase()

    /**
     * Ranks candidates by genus: the best species similarity decides where
     * a genus places, and at most two species per genus are returned, so a
     * correct genus with a wrong species cannot crowd out better genera.
     */
    fun rankByGenus(candidates: List<VisualCandidate>, topK: Int): List<VisualCandidate> {
        if (candidates.isEmpty() || topK <= 0) return emptyList()
        val byGenus = LinkedHashMap<String, MutableList<VisualCandidate>>()
        for (candidate in candidates.sortedByDescending { it.similarity }) {
            byGenus.getOrPut(genusOf(candidate.title)) { mutableListOf() } += candidate
        }
        val out = ArrayList<VisualCandidate>(topK)
        for (group in byGenus.values.sortedByDescending { it.first().similarity }) {
            for (candidate in group.take(2)) {
                out += candidate
                if (out.size >= topK) return out
            }
        }
        return out
    }
}

/**
 * Visual similarity search over the plant database's own photos.
 *
 * A one-time background index embeds the first displayable photo of every
 * plant article with the same BioCLIP 2.5 Mobile encoder the identifier
 * uses, so article-photo and user-photo similarities live in one space.
 * The index is an append stream of (articlePath, title, dim, floats) records
 * in internal files. Builds are written to `plant-image-index-v2.bin.tmp`
 * and renamed into place only after the last record is on disk, so an
 * interrupted build can resume from its temp file without ever leaving a
 * torn live index. Queries embed the user's photo the same way (averaged
 * over centered crops) and scan the index by cosine similarity.
 */
object PlantVisualSearch {

    private const val TAG = "ArkIdentify"
    private const val INDEX_FILE = "plant-image-index-v2.bin"
    private const val DONE_MARKER = "plant-image-index-v2.done"
    private const val MAX_ARTICLE_BYTES = 2_000_000
    private const val MAX_IMAGE_BYTES = 2_000_000

    // Single-flight build guard + one shared BioCLIP embedder. Two
    // concurrent builds could interleave appends into the index file, and
    // the identifier and the index must use the same encoder. Builds are
    // single-flight, and build/search share one embedder whose embed()
    // calls are serialized on [embedderLock] inside the ONNX session.
    private val building = java.util.concurrent.atomic.AtomicBoolean(false)
    private val embedderLock = Any()

    @Volatile
    private var sharedEmbedder: BioClipPlantDescriber? = null

    fun indexFile(context: Context): File = File(context.applicationContext.filesDir, INDEX_FILE)

    /**
     * Deletes the pre-BioCLIP (MediaPipe MobileNet) index, its resumable temp
     * file and marker. Vectors from two different encoders must never mix,
     * and the stale temp file can be hundreds of MB.
     */
    private fun deleteLegacyIndex(context: Context) {
        val dir = context.applicationContext.filesDir
        listOf(
            "plant-image-index.bin",
            "plant-image-index.bin.tmp",
            "plant-image-index.bin.tmp.meta",
            "plant-image-index.done",
        ).forEach { name -> runCatching { File(dir, name).delete() } }
    }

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

    private val buildScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Launches a background build if the plant DB exists and the index is stale. */
    fun maybeBuildAsync(context: Context) {
        val appContext = context.applicationContext
        deleteLegacyIndex(appContext)
        val zimFile = PlantDatabase.destination(appContext) ?: return
        if (!zimFile.isFile) return
        if (isIndexComplete(appContext, zimFile)) return
        if (!building.compareAndSet(false, true)) return
        buildScope.launch {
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
        val embedder = sharedEmbedder(appContext)
        val index = indexFile(appContext)
        val buildFile = File(index.parentFile, "$INDEX_FILE.tmp")
        val buildMeta = File(index.parentFile, "$INDEX_FILE.tmp.meta")
        val sourceKey = "${zimFile.absolutePath}|${zimFile.length()}|${zimFile.lastModified()}"
        val previousKey = runCatching { buildMeta.readText().trim() }.getOrNull()
        if (buildFile.isFile && previousKey != sourceKey) {
            // The temp file belongs to a different archive; never mix vectors.
            buildFile.delete()
        }
        if (!buildFile.isFile) {
            runCatching { buildMeta.writeText(sourceKey) }
        }
        val (donePaths, validBytes) = readIndexPaths(buildFile)
        // A previous build may have been killed mid-record. Drop the torn
        // tail so appends resume at the last complete entry rather than
        // landing after garbage that readers would stop at.
        if (buildFile.isFile && buildFile.length() > validBytes) {
            runCatching { RandomAccessFile(buildFile, "rw").use { it.setLength(validBytes) } }
        }
        val archive = ZimArchive.open(appContext, zimFile)
        try {
            val articlePaths = archive.allArticlePaths(MAX_ARTICLES)
            if (articlePaths.isEmpty()) return@withContext 0
            var written = 0
            val stream = java.io.FileOutputStream(buildFile, true)
            val out = DataOutputStream(BufferedOutputStream(stream))
            try {
                articlePaths.forEachIndexed { position, articlePath ->
                    coroutineContext.ensureActive()
                    if (position % 50 == 0 && position > 0 &&
                        !AIResourceManager.shouldIndexNow(appContext, deferrable = true)
                    ) {
                        Timber.tag(TAG).i("plant image index paused by resource policy at %s", position)
                        out.flush()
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
                stream.fd.sync()
            } finally {
                runCatching { out.close() }
            }
            onProgress(articlePaths.size, articlePaths.size)
            // Publish atomically: searches only ever see a fully written index.
            val replaced = !index.exists() || index.delete()
            if (replaced && buildFile.renameTo(index)) {
                buildMeta.delete()
                doneMarker(appContext).writeText(
                    "${zimFile.absolutePath}|${zimFile.length()}|${zimFile.lastModified()}|${articlePaths.size}",
                )
            } else {
                Timber.tag(TAG).w("plant image index publish failed; keeping %s for resume", buildFile.name)
                return@withContext written
            }
            Timber.tag(TAG).i("plant image index complete: %s entries", donePaths.size)
            written
        } finally {
            archive.close()
        }
    }

    // The parsed index (path, title, vector per entry) kept once per index
    // file version: every identify used to re-read and re-parse the whole
    // file, which is a multi-second disk read. A rebuild renames a new file
    // into place, changing length/mtime and invalidating this cache.
    private data class IndexedVector(val articlePath: String, val title: String, val vector: FloatArray)
    private data class CachedIndex(val key: String, val entries: List<IndexedVector>)

    private val indexCacheLock = Any()
    @Volatile
    private var cachedIndex: CachedIndex? = null

    /** Embeds the photo and returns the most similar plant articles. */
    suspend fun search(
        context: Context,
        photoPath: String,
        topK: Int = 5,
    ): List<VisualCandidate> = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val index = indexFile(appContext)
        if (!index.isFile || index.length() == 0L) return@withContext emptyList()
        val embedder = sharedEmbedder(appContext)
        run {
            val bitmap = PhotoBitmaps.decodeUpright(photoPath, 512) ?: return@withContext emptyList()
            val query = try {
                embedder.embedMultiCrop(bitmap)
            } finally {
                bitmap.recycle()
            } ?: return@withContext emptyList()
            val entries = cachedEntries(index)
            val scored = mutableListOf<VisualCandidate>()
            for (entry in entries) {
                val similarity = VisualMath.cosine(query, entry.vector)
                if (similarity >= IdentifyConfig.VISUAL_MIN_SIMILARITY) {
                    scored += VisualCandidate(entry.articlePath, entry.title, similarity)
                }
            }
            VisualMath.rankByGenus(scored, topK)
        }
    }

    private fun cachedEntries(index: File): List<IndexedVector> {
        val key = "${index.absolutePath}|${index.length()}|${index.lastModified()}"
        cachedIndex?.let { if (it.key == key) return it.entries }
        synchronized(indexCacheLock) {
            cachedIndex?.let { if (it.key == key) return it.entries }
            val entries = ArrayList<IndexedVector>()
            readEntries(index) { articlePath, title, vector ->
                entries += IndexedVector(articlePath, title, vector)
            }
            val loaded = CachedIndex(key, entries)
            cachedIndex = loaded
            return loaded.entries
        }
    }

    private fun embedArticleImage(
        context: Context,
        embedder: BioClipPlantDescriber,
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
                embedder.embedBitmap(bitmap)
            } finally {
                bitmap.recycle()
            }
            if (vector != null) return item.title.ifBlank { articlePath } to vector
        }
        return null
    }

    /** The one process-wide BioCLIP embedder (created once, never closed). */
    private fun sharedEmbedder(context: Context): BioClipPlantDescriber {
        sharedEmbedder?.let { return it }
        return synchronized(embedderLock) {
            sharedEmbedder ?: BioClipPlantDescriber(context.applicationContext)
                .also { sharedEmbedder = it }
        }
    }

    private fun readIndexPaths(index: File): Pair<MutableSet<String>, Long> {
        val paths = mutableSetOf<String>()
        val validBytes = readEntriesQuiet(index) { articlePath, _, _ -> paths += articlePath }
        return paths to validBytes
    }

    internal fun readEntries(
        index: File,
        onEntry: (articlePath: String, title: String, vector: FloatArray) -> Unit,
    ) = readEntriesQuiet(index, onEntry)

    /**
     * Streams complete records and returns the byte offset just past the last
     * one. A torn tail (interrupted append) is ignored; callers that append
     * can truncate to the returned offset first.
     */
    private fun readEntriesQuiet(
        index: File,
        onEntry: (articlePath: String, title: String, vector: FloatArray) -> Unit,
    ): Long {
        if (!index.isFile) return 0L
        var validBytes = 0L
        try {
            RandomAccessFile(index, "r").use { input ->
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
                    validBytes = input.filePointer
                }
            }
        } catch (_: Exception) {
            // Truncated tail from an interrupted append: keep what read cleanly.
        }
        return validBytes
    }

    private const val MAX_ARTICLES = 300_000
}
