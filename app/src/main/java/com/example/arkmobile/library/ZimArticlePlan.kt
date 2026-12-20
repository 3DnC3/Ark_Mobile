package com.example.arkmobile.library

import java.net.URLDecoder
import java.net.URLEncoder

/**
 * Identity, filters, and resume math for one ZIM article batch.
 *
 * An article is the archive id plus its path. The title is not an id:
 * two archives may use the same title. The passage key is one relative
 * path the document index can store, and it is never opened as a file.
 * Enumeration order is the archive path order. The next batch starts
 * strictly after the last stored path, so a repeated run does not insert
 * a second copy.
 */
internal object ZimArticlePlan {

    const val CHARGING_ARTICLES = 80
    const val BATTERY_ARTICLES = 20
    const val TITLE_LIMIT = 300

    /** SQL LIKE pattern for a passage key. Underscores match the 32 hex id. */
    const val PASSAGE_KEY_LIKE = "zim/________________________________/%"

    enum class Phase {
        INDEXING,
        COMPLETE,
        FAILED,
    }

    fun articleLimit(charging: Boolean): Int =
        if (charging) CHARGING_ARTICLES else BATTERY_ARTICLES

    /** Lowercase 32 hex characters. Dashes from the libzim text form are removed. */
    fun normalizeArchiveId(raw: String): String? {
        val hex = raw.trim().lowercase().replace("-", "")
        if (hex.length != 32 || hex.any { it !in HEX }) return null
        return hex
    }

    fun passagePrefix(archiveId: String): String? {
        val id = normalizeArchiveId(archiveId) ?: return null
        return "zim/$id/"
    }

    /**
     * Passage path for one article. Null when the id or the path cannot be
     * stored without looking like a library file traversal.
     */
    fun articleKey(archiveId: String, articlePath: String): String? {
        val prefix = passagePrefix(archiveId) ?: return null
        if (!acceptsArticlePath(articlePath)) return null
        val encoded = URLEncoder.encode(articlePath, Charsets.UTF_8.name()).replace("+", "%20")
        if (encoded.isEmpty() || encoded.indexOf('/') >= 0) return null
        val key = prefix + encoded
        val normalized = runCatching { DocumentIndexRules.normalizeRelativePath(key) }.getOrNull()
        return normalized?.takeIf { it == key }
    }

    fun archiveIdOf(articleKey: String): String? {
        val parts = articleKey.split('/')
        if (parts.size != 3 || parts[0] != "zim") return null
        return normalizeArchiveId(parts[1])?.takeIf { it == parts[1] }
    }

    fun articlePathOf(articleKey: String): String? {
        val id = archiveIdOf(articleKey) ?: return null
        val encoded = articleKey.substringAfter("zim/$id/")
        if (encoded.isEmpty() || encoded.indexOf('/') >= 0) return null
        return runCatching { URLDecoder.decode(encoded, Charsets.UTF_8.name()) }.getOrNull()
    }

    fun isArticleKey(path: String): Boolean {
        val id = archiveIdOf(path) ?: return false
        val article = articlePathOf(path) ?: return false
        return articleKey(id, article) == path
    }

    fun citation(passage: StoredPassage): ArticleCitation? {
        val url = articlePathOf(passage.relativePath) ?: return null
        val title = passage.fileName.trim()
        if (title.isEmpty()) return null
        return ArticleCitation(title, url, passage.sectionTitle?.trim()?.takeIf { it.isNotEmpty() })
    }

    /**
     * Drops assets, old metadata namespaces, and empty paths.
     * `A/` and `C/` stay. The caller still checks the entry mime.
     */
    fun acceptsArticlePath(path: String): Boolean {
        if (path.isEmpty() || path.indexOf('\u0000') >= 0 || path.indexOf('\\') >= 0) return false
        val bare = path.substringBefore('?').substringBefore('#')
        if (bare.isEmpty()) return false
        val segments = bare.split('/')
        if (segments.dropLast(1).any { it.isEmpty() }) return false
        if (segments.any { it == "." || it == ".." }) return false
        val head = segments.first()
        if (head.length == 1 && head[0] in BLOCKED_NAMESPACE) return false
        if (head.lowercase() in BLOCKED_ROOTS) return false
        val last = segments.lastOrNull { it.isNotEmpty() } ?: return false
        val extension = if ('.' in last) last.substringAfterLast('.').lowercase() else ""
        if (extension in BLOCKED_EXTENSIONS) return false
        return true
    }

    /**
     * The next path-ordered slice after [last]. [paths] is already in path order.
     * [ZimPathBatch.reachedEnd] is true only when nothing accepted remains.
     */
    fun batch(paths: List<String>, last: String?, limit: Int): ZimPathBatch {
        val accepted = paths.filter { acceptsArticlePath(it) }
        val start = if (last.isNullOrEmpty()) {
            0
        } else {
            val index = accepted.indexOfFirst { it > last }
            if (index < 0) accepted.size else index
        }
        val taken = if (limit <= 0) {
            emptyList()
        } else {
            accepted.subList(start, minOf(accepted.size, start + limit))
        }
        return ZimPathBatch(taken, start + taken.size >= accepted.size)
    }

    fun needsWork(row: ZimCheckpoint?, sizeBytes: Long, modifiedMs: Long): Boolean {
        if (row == null) return true
        val changed = row.sourceSizeBytes != sizeBytes || row.sourceModifiedMs != modifiedMs
        return when (row.phase) {
            Phase.INDEXING -> true
            Phase.COMPLETE -> changed || row.embeddingPending
            Phase.FAILED -> changed
        }
    }

    /** Prefer an archive that already started, then the earliest path. */
    fun chooseArchive(candidates: List<ZimArchiveCandidate>): String? {
        return candidates
            .filter { needsWork(it.checkpoint, it.sizeBytes, it.modifiedMs) }
            .sortedWith(
                compareBy<ZimArchiveCandidate> {
                    if (it.checkpoint?.phase == Phase.INDEXING) 0 else 1
                }.thenBy { it.relativePath },
            )
            .firstOrNull()
            ?.relativePath
    }

    /**
     * Moves the checkpoint only when [storedLastPath] is still the path this
     * batch started from. A slower overlapping batch loses and must not rewind.
     */
    fun advance(
        storedLastPath: String?,
        expectedLastPath: String?,
        articlesProcessed: Int,
        failureCount: Int,
        passagesGenerated: Int,
        batchLastPath: String?,
        batchArticles: Int,
        batchFailures: Int,
        batchPassages: Int,
        reachedEnd: Boolean,
        capped: Boolean,
        storedEmbeddingVersion: Int,
        requiredEmbeddingVersion: Int,
        previousNote: String?,
    ): ZimAdvance? {
        if (storedLastPath != expectedLastPath) return null
        val note = if (capped || previousNote == PassageText.PASSAGE_CAP_NOTE) {
            PassageText.PASSAGE_CAP_NOTE
        } else {
            previousNote?.trim()?.takeIf { it.isNotEmpty() }
        }
        val phase = if (reachedEnd) Phase.COMPLETE else Phase.INDEXING
        val pending = phase == Phase.COMPLETE && storedEmbeddingVersion < requiredEmbeddingVersion
        return ZimAdvance(
            lastArticlePath = batchLastPath ?: storedLastPath,
            articlesProcessed = articlesProcessed + batchArticles.coerceAtLeast(0),
            failureCount = failureCount + batchFailures.coerceAtLeast(0),
            passagesGenerated = passagesGenerated + batchPassages.coerceAtLeast(0),
            phase = phase,
            embeddingPending = pending,
            indexNote = note,
        )
    }

    private val HEX = ('0'..'9').toSet() + ('a'..'f').toSet()
    private val BLOCKED_NAMESPACE = setOf('M', 'X', 'W', 'I', 'U', 'V', '-')
    private val BLOCKED_ROOTS = setOf("meta", "skin")
    private val BLOCKED_EXTENSIONS = setOf(
        "css", "js", "mjs", "png", "jpg", "jpeg", "gif", "webp", "svg", "ico",
        "bmp", "tif", "tiff", "woff", "woff2", "ttf", "otf", "eot",
        "mp3", "ogg", "oga", "mp4", "webm", "wav", "flac", "pdf", "bin", "zip", "gz", "wasm",
    )
}

internal data class ZimPathBatch(
    val paths: List<String>,
    val reachedEnd: Boolean,
)

internal data class ArticleCitation(
    val title: String,
    val url: String,
    val sectionTitle: String?,
)

internal data class ZimCheckpoint(
    val archiveId: String,
    val relativePath: String,
    val contentSha256: String,
    val phase: ZimArticlePlan.Phase,
    val lastArticlePath: String?,
    val articlesProcessed: Int,
    val failureCount: Int,
    val passagesGenerated: Int,
    val embeddingVersion: Int,
    val embeddingPending: Boolean,
    val sourceSizeBytes: Long,
    val sourceModifiedMs: Long,
    val language: String?,
    val indexNote: String?,
    val updatedAtMs: Long,
)

internal data class ZimAdvance(
    val lastArticlePath: String?,
    val articlesProcessed: Int,
    val failureCount: Int,
    val passagesGenerated: Int,
    val phase: ZimArticlePlan.Phase,
    val embeddingPending: Boolean,
    val indexNote: String?,
)

internal data class ZimArchiveCandidate(
    val relativePath: String,
    val sizeBytes: Long,
    val modifiedMs: Long,
    val checkpoint: ZimCheckpoint?,
)
