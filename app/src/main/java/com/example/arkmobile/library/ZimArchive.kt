package com.example.arkmobile.library

import android.content.Context
import android.system.ErrnoException
import android.system.Os
import java.io.File
import java.io.IOException

class ZimItem(
    val path: String,
    val title: String,
    val mime: String,
    val bytes: ByteArray,
    val tooLarge: Boolean,
)

data class ZimHit(
    val path: String,
    val title: String,
    val snippet: String,
)

/** One path-ordered slice of article paths. [reachedEnd] is the end of the archive. */
data class ZimArticleBatch(
    val paths: List<String>,
    val reachedEnd: Boolean,
)

/**
 * One open libzim archive. The same object serves the reader and chat.
 * ICU data is installed before the native library loads.
 */
class ZimArchive private constructor(private var handle: Long) : AutoCloseable {

    @Synchronized
    fun mainPath(): String {
        if (handle == 0L) return ""
        return nativeMainPath(handle)
    }

    @Synchronized
    fun archiveTitle(): String {
        if (handle == 0L) return ""
        return nativeArchiveTitle(handle)
    }

    /** Title, description, tags, and the other text metadata fields, joined by newlines. */
    @Synchronized
    fun metadataText(): String {
        if (handle == 0L) return ""
        return nativeMetadataText(handle)
    }

    /** Paths of text articles, main entry first, capped by the caller. */
    @Synchronized
    fun textPaths(limit: Int): List<String> {
        if (handle == 0L) return emptyList()
        return nativeTextPaths(handle, limit)?.toList().orEmpty()
    }

    /** Every text-article path in the archive (full enumeration for indexing). */
    @Synchronized
    fun allArticlePaths(limit: Int = 300_000): List<String> {
        if (handle == 0L) return emptyList()
        return nativeArticlePaths(handle, limit)?.toList().orEmpty()
    }

    @Synchronized
    fun get(path: String): ZimItem? {
        if (handle == 0L || path.isEmpty()) return null
        return itemFrom(nativeGet(handle, path))
    }

    /**
     * The leading bytes of one article, capped by [ZimArticleBudget].
     * The title is the title libzim stored. A full article above the
     * 4 MB heap cap is not loaded.
     */
    @Synchronized
    fun readPrefix(path: String, maxBytes: Int = ZimArticleBudget.PREFIX_BYTES): ZimItem? {
        if (handle == 0L || path.isEmpty()) return null
        val plan = ZimArticleBudget.prefixRequest(maxBytes)
        if (plan <= 0) return null
        return itemFrom(nativeReadPrefix(handle, path, plan))
    }

    /**
     * The stored path when this archive contains [path], including a redirect target.
     * Also tries the same path with the opposite trailing slash.
     */
    @Synchronized
    fun find(path: String): String? {
        if (handle == 0L || path.isEmpty()) return null
        found(path)?.let { return it }
        val alternate = if (path.endsWith("/")) path.trimEnd('/') else "$path/"
        if (alternate.isEmpty() || alternate == path) return null
        return found(alternate)
    }

    /**
     * Null when this archive has neither a full-text index nor title suggestions.
     * An empty list means the index was searched and nothing matched.
     */
    @Synchronized
    fun search(query: String, limit: Int): List<ZimHit>? {
        if (handle == 0L) return emptyList()
        val raw = nativeSearch(handle, query, limit) ?: return null
        return raw.toList().chunked(3).mapNotNull { triple ->
            if (triple.size < 3) null else ZimHit(triple[0], triple[1], triple[2])
        }
    }

    /**
     * Titles that start with [prefix], from the archive's sorted title index.
     * The match is case-sensitive. An empty list means the index has no such
     * title. This does not read article bodies.
     */
    @Synchronized
    fun findByTitle(prefix: String, limit: Int = 8): List<ZimHit> {
        if (handle == 0L || prefix.isBlank()) return emptyList()
        val raw = nativeFindByTitle(handle, prefix, limit) ?: return emptyList()
        return raw.toList().chunked(3).mapNotNull { triple ->
            if (triple.size < 3) null else ZimHit(triple[0], triple[1], triple[2])
        }
    }

    /** UUID text from libzim. Empty when the archive is closed or has no id. */
    @Synchronized
    fun archiveUuid(): String {
        if (handle == 0L) return ""
        return nativeArchiveUuid(handle)
    }

    /** Language metadata. Empty when the archive does not store one. */
    @Synchronized
    fun archiveLanguage(): String {
        if (handle == 0L) return ""
        return nativeArchiveLanguage(handle)
    }

    /**
     * Article paths in path order, strictly after [afterPath].
     * An empty [afterPath] starts at the first entry. Bodies are not read.
     */
    @Synchronized
    fun articleBatch(afterPath: String, limit: Int): ZimArticleBatch {
        if (handle == 0L || limit <= 0) return ZimArticleBatch(emptyList(), reachedEnd = true)
        val raw = nativeArticleBatch(handle, afterPath, limit)
            ?: throw IOException("Could not list ZIM articles.")
        if (raw.size < 2) throw IOException("Could not list ZIM articles.")
        val paths = (raw[0] as? Array<*>)?.mapNotNull { it as? String }.orEmpty()
        val reachedEnd = raw[1] as? Boolean ?: false
        return ZimArticleBatch(paths, reachedEnd)
    }

    @Synchronized
    override fun close() {
        val open = handle
        handle = 0L
        if (open != 0L) nativeClose(open)
    }

    private fun found(path: String): String? {
        return try {
            nativeFind(handle, path)?.takeIf { it.isNotEmpty() }
        } catch (_: Exception) {
            null
        }
    }

    private fun itemFrom(raw: Array<Any>?): ZimItem? {
        if (raw == null || raw.size < 5) return null
        return ZimItem(
            path = raw[0] as? String ?: return null,
            title = raw[1] as? String ?: "",
            mime = raw[2] as? String ?: "application/octet-stream",
            bytes = raw[3] as? ByteArray ?: ByteArray(0),
            tooLarge = raw[4] as? Boolean ?: false,
        )
    }

    companion object {
        private const val ICU_FILE = "icudt73l.dat"

        @Volatile
        private var loaded = false

        fun open(context: Context, file: File): ZimArchive {
            ensureLoaded(context.applicationContext)
            if (!file.isFile) throw IOException("The ZIM archive is missing.")
            val handle = nativeOpen(file.canonicalPath)
            if (handle == 0L) throw IOException("Could not open ${file.name}.")
            return ZimArchive(handle)
        }

        /**
         * Opens [file] and reads its core metadata, for rejecting a corrupt
         * or truncated archive before it is marked installed. Throws with a
         * diagnostic message when the archive cannot be opened/read.
         */
        fun validate(context: Context, file: File) {
            open(context, file).use { archive ->
                val main = archive.mainPath()
                val title = archive.archiveTitle()
                val metadata = archive.metadataText()
                if (main.isBlank() && title.isBlank() && metadata.isBlank()) {
                    throw IOException("The archive has no readable main page or metadata: ${file.name}")
                }
                val item = archive.get(main.ifBlank { archive.textPaths(1).firstOrNull().orEmpty() })
                if (main.isNotBlank() && item == null) {
                    throw IOException("The archive's main page could not be read: ${file.name}")
                }
            }
        }

        fun ensureLoaded(context: Context) {
            if (loaded) return
            synchronized(this) {
                if (loaded) return
                installIcu(context.applicationContext)
                System.loadLibrary("ark_zim")
                loaded = true
            }
        }

        private fun installIcu(context: Context) {
            val dir = File(context.filesDir, "icu")
            val dest = File(dir, ICU_FILE)
            if (!dest.isFile || dest.length() == 0L) {
                if (!dir.isDirectory && !dir.mkdirs()) {
                    throw IOException("Could not prepare ZIM text data.")
                }
                val partial = File(dir, "$ICU_FILE.partial")
                context.assets.open("icu/$ICU_FILE").use { input ->
                    partial.outputStream().use { output -> input.copyTo(output) }
                }
                if (dest.exists() && !dest.delete()) {
                    throw IOException("Could not replace ZIM text data.")
                }
                if (!partial.renameTo(dest)) {
                    throw IOException("Could not install ZIM text data.")
                }
            }
            try {
                Os.setenv("ICU_DATA", dir.absolutePath, true)
            } catch (error: ErrnoException) {
                throw IOException("Could not set the ZIM text data location.", error)
            }
        }

        @JvmStatic
        private external fun nativeOpen(path: String): Long

        @JvmStatic
        private external fun nativeClose(handle: Long)

        @JvmStatic
        private external fun nativeMainPath(handle: Long): String

        @JvmStatic
        private external fun nativeArchiveTitle(handle: Long): String

        @JvmStatic
        private external fun nativeMetadataText(handle: Long): String

        @JvmStatic
        private external fun nativeTextPaths(handle: Long, limit: Int): Array<String>?

        @JvmStatic
        private external fun nativeArticlePaths(handle: Long, limit: Int): Array<String>?

        @JvmStatic
        private external fun nativeFind(handle: Long, path: String): String?

        @JvmStatic
        private external fun nativeGet(handle: Long, path: String): Array<Any>?

        @JvmStatic
        private external fun nativeReadPrefix(handle: Long, path: String, maxBytes: Int): Array<Any>?

        @JvmStatic
        private external fun nativeSearch(handle: Long, query: String, limit: Int): Array<String>?

        @JvmStatic
        private external fun nativeFindByTitle(handle: Long, prefix: String, limit: Int): Array<String>?

        @JvmStatic
        private external fun nativeArchiveUuid(handle: Long): String

        @JvmStatic
        private external fun nativeArchiveLanguage(handle: Long): String

        @JvmStatic
        private external fun nativeArticleBatch(handle: Long, afterPath: String, limit: Int): Array<Any>?
    }
}

/**
 * How much of a ZIM article may be copied into the Java heap.
 *
 * [FULL_BYTES] is the reader and chat limit: the whole article becomes one
 * byte array, so a larger page is refused instead of risking an OOM beside
 * a loaded model. Plant identification can still read [PREFIX_BYTES] from
 * the front of a larger article. libzim supplies that slice; the rest of
 * the article stays in the archive.
 */
object ZimArticleBudget {
    const val FULL_BYTES = 4 * 1024 * 1024
    const val PREFIX_BYTES = 512 * 1024

    sealed class Plan {
        data object Unavailable : Plan()
        data object Full : Plan()
        data class Prefix(val bytes: Int) : Plan()
    }

    fun planFor(articleBytes: Long): Plan = when {
        articleBytes <= 0L -> Plan.Unavailable
        articleBytes <= FULL_BYTES -> Plan.Full
        else -> Plan.Prefix(PREFIX_BYTES)
    }

    /** Bytes actually requested from libzim. Never above [PREFIX_BYTES]. */
    fun prefixRequest(requested: Int): Int = requested.coerceIn(0, PREFIX_BYTES)
}
