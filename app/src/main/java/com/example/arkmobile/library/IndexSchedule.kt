package com.example.arkmobile.library

import com.example.arkmobile.storage.StorageCapacity
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

/**
 * Decides which index work a verified library source still needs.
 *
 * Keyword extraction, passages, and FTS run before any embedding step.
 * A finished keyword index whose embedding version is behind is embedded
 * by PassageEmbeddingIndexer, not extracted again. ZIM archives stay out
 * of the document batch. Their articles are not enumerated here.
 */
internal object IndexSchedule {

    const val CHARGING_BATCH = 200
    const val BATTERY_BATCH = 40

    /**
     * Work for one source. [IndexJob.PAUSED] means the keyword step is required
     * and background processing is waiting for storage or memory.
     */
    fun plan(request: IndexRequest): IndexJob {
        val decision = classify(request)
        val blocked = request.background && (request.storageLow || request.memoryBlocked)
        if (blocked && (decision == IndexJob.KEYWORD || decision == IndexJob.EMBEDDING_RECORD)) {
            return IndexJob.PAUSED
        }
        return decision
    }

    /**
     * Sources a startup pass should act on. Completed sources are left out.
     * A low-storage or low-memory pass schedules no keyword work and does
     * not drop deferred archives or absent paths from the report.
     */
    fun reconcile(
        sources: List<ObservedSource>,
        charging: Boolean,
        storageLow: Boolean,
        memoryBlocked: Boolean,
    ): Reconciliation {
        val limit = batchLimit(charging, storageLow, memoryBlocked)
        val keyword = ArrayList<String>()
        val embedding = ArrayList<String>()
        val deferred = ArrayList<String>()
        val absent = ArrayList<String>()
        var unchanged = 0
        for (source in sources.sortedBy { it.relativePath }) {
            if (!source.present) {
                absent += source.relativePath
                continue
            }
            val decision = plan(
                IndexRequest(
                    extension = source.extension,
                    verified = true,
                    readable = source.readable,
                    byteCount = source.byteCount,
                    expectedBytes = source.byteCount,
                    snapshot = source.snapshot ?: InventorySnapshot(
                        extension = source.extension,
                        registered = false,
                        extractionStatus = null,
                    ),
                    background = true,
                    storageLow = false,
                    memoryBlocked = false,
                ),
            )
            when (decision) {
                IndexJob.KEYWORD -> keyword += source.relativePath
                IndexJob.EMBEDDING_RECORD -> embedding += source.relativePath
                IndexJob.DEFER_ARCHIVE -> deferred += source.relativePath
                IndexJob.NONE, IndexJob.SKIP, IndexJob.PAUSED, IndexJob.CONTINUE -> unchanged += 1
            }
        }
        val scheduled = if (limit == 0) emptyList() else keyword.take(limit)
        return Reconciliation(
            keywordPaths = scheduled,
            withheldPaths = keyword.drop(scheduled.size),
            embeddingPaths = embedding,
            deferredArchives = deferred,
            absentPaths = absent,
            unchanged = unchanged,
            paused = limit == 0 && keyword.isNotEmpty(),
        )
    }

    fun batchLimit(charging: Boolean, storageLow: Boolean, memoryBlocked: Boolean): Int = when {
        storageLow || memoryBlocked -> 0
        charging -> CHARGING_BATCH
        else -> BATTERY_BATCH
    }

    /** Profile-aware limit driven by the shared Power Options decision. */
    fun batchLimit(decision: com.example.arkmobile.ai.resource.PowerDecision, storageLow: Boolean): Int =
        when {
            storageLow || !decision.backgroundIndexingAllowed -> 0
            else -> decision.batchLimits.documents
        }

    /** True when free space is already under the download reserve. Unknown sizes do not pause. */
    fun storageLow(availableBytes: Long, totalBytes: Long): Boolean {
        if (totalBytes <= 0L || availableBytes < 0L) return false
        return StorageCapacity.of(totalBytes, availableBytes).belowReserve
    }

    /**
     * Stable WorkManager name for one library-relative path.
     * Two files with the same name in different folders do not share a job.
     * Returns null for a blank, absolute, or parent-segment path.
     */
    fun workName(relativePath: String): String? {
        val trimmed = relativePath.trim()
        if (trimmed.isEmpty() || trimmed.startsWith("/") || trimmed.startsWith("\\")) return null
        val normalized = trimmed.replace('\\', '/')
        val segments = normalized.split('/')
        if (segments.any { it.isBlank() || it == "." || it == ".." }) return null
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(normalized.toByteArray(StandardCharsets.UTF_8))
        val hex = digest.joinToString("") { byte -> "%02x".format(byte) }
        return "library-index-$hex"
    }

    private fun classify(request: IndexRequest): IndexJob {
        if (!request.verified || !request.readable || request.byteCount <= 0L) return IndexJob.SKIP
        if (request.expectedBytes > 0L && request.byteCount != request.expectedBytes) return IndexJob.SKIP
        val extension = request.extension.lowercase().trim().trimStart('.')
        if (extension == "zim") return IndexJob.DEFER_ARCHIVE
        if (KnowledgeInventory.isUnsupported(extension) || !PassageText.isPassageSource(extension)) {
            return IndexJob.NONE
        }
        return when (KnowledgeInventory.status(request.snapshot)) {
            IndexingStatus.EMBEDDING_PENDING,
            IndexingStatus.EMBEDDING_PROCESSING,
            -> IndexJob.EMBEDDING_RECORD
            IndexingStatus.QUEUED,
            IndexingStatus.NEEDS_REINDEXING,
            IndexingStatus.EXTRACTING,
            IndexingStatus.KEYWORD_INDEXING,
            IndexingStatus.FAILED,
            -> IndexJob.KEYWORD
            IndexingStatus.NOT_INDEXED ->
                if (request.snapshot.registered) IndexJob.NONE else IndexJob.KEYWORD
            IndexingStatus.KEYWORD_INDEXED,
            IndexingStatus.FULLY_INDEXED,
            IndexingStatus.UNSUPPORTED,
            -> IndexJob.NONE
        }
    }
}

enum class IndexJob {
    /** Verified text source still needs extraction, passages, or FTS. */
    KEYWORD,

    /** Keyword coverage is complete and the embedding version is behind. */
    EMBEDDING_RECORD,

    /** Readable ZIM. Articles are indexed by IndexCoordinator, not by the document batch. */
    DEFER_ARCHIVE,

    /** Nothing to do. */
    NONE,

    /** Incomplete, unreadable, or the byte count does not match the verified size. */
    SKIP,

    /** Keyword work is waiting for storage or memory. */
    PAUSED,

    /** A ZIM article batch finished and later articles are still unread. */
    CONTINUE,
}

internal data class IndexRequest(
    val extension: String,
    val verified: Boolean,
    val readable: Boolean,
    val byteCount: Long,
    val expectedBytes: Long,
    val snapshot: InventorySnapshot,
    val background: Boolean,
    val storageLow: Boolean,
    val memoryBlocked: Boolean,
)

internal data class ObservedSource(
    val relativePath: String,
    val extension: String,
    val byteCount: Long,
    val readable: Boolean,
    val present: Boolean,
    val snapshot: InventorySnapshot? = null,
)

internal data class Reconciliation(
    val keywordPaths: List<String>,
    val withheldPaths: List<String>,
    val embeddingPaths: List<String>,
    val deferredArchives: List<String>,
    val absentPaths: List<String>,
    val unchanged: Int,
    val paused: Boolean,
)
