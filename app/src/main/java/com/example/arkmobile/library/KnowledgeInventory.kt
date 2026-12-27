package com.example.arkmobile.library

/**
 * Inventory status for one library source. This is derived from the document
 * row, the live file stamp, and the passage checkpoint. It does not replace
 * [DocumentExtractionStatus].
 *
 * [EMBEDDING_VERSION] is the bge-small-en-v1.5 vector set. A finished keyword
 * index whose stored embedding version is behind that number is
 * [IndexingStatus.EMBEDDING_PENDING]. This object does not load the model.
 *
 * A passage cap stores a keyword result with [InventorySnapshot.indexComplete]
 * false. That source is not fully indexed, not failed, and not queued for the
 * same capped pass again.
 *
 * Passage completion is not inferred from row flags alone. A source is
 * keyword-complete only when the passage store has current rows for the live
 * file ([InventorySnapshot.passageIndexCurrent]) and the stored passage index
 * version is current. A READY row with nonempty sidecar and misleading flags
 * but no passage rows is still queued for passage generation.
 */
internal object KnowledgeInventory {

    const val EXTRACTION_VERSION = 1
    const val PASSAGE_INDEX_VERSION = 1

    /** Required embedding version. One is bge-small-en-v1.5, 384 dimensions. */
    const val EMBEDDING_VERSION = 1

    const val ERROR_LIMIT = 500

    const val INTERRUPTED_NOTE = "Indexing was interrupted before it finished."

    /**
     * Formats the import gate refuses. ZIM and map packs are omitted: they are
     * real library sources whose article index is a later phase.
     */
    private val unsupportedExtensions = setOf(
        "pmtiles", "gpkg", "osm", "pbf", "kmz", "geojson", "shp", "tif", "tiff",
        "dem", "hgt", "gguf", "litertlm", "onnx", "tflite", "bin", "apk", "so",
    )

    /** Clock time a row is registered. File modification time is not the added date. */
    fun addedAtMillis(nowMillis: Long): Long = nowMillis

    /** Category folder of a library-relative path, or null when the file is not in one. */
    fun categoryOf(relativePath: String): String? = LibraryPaths.categoryId(relativePath)

    fun storedError(message: String?): String? {
        val trimmed = message?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        return trimmed.take(ERROR_LIMIT)
    }

    fun isUnsupported(extension: String): Boolean {
        val normalized = extension.lowercase().trim().trimStart('.')
        return normalized in unsupportedExtensions
    }

    /**
     * The previous sidecar is still the bytes recorded on the row.
     * An update that has not published may keep that index.
     */
    fun previousIndexIntact(extractedSizeBytes: Long, sidecarBytes: Long): Boolean =
        extractedSizeBytes > 0L && sidecarBytes == extractedSizeBytes

    fun recoverInterrupt(extractedSizeBytes: Long, sidecarBytes: Long): InterruptRecovery =
        if (previousIndexIntact(extractedSizeBytes, sidecarBytes)) {
            InterruptRecovery.RESTORE_PREVIOUS
        } else {
            InterruptRecovery.REQUEUE
        }

    /** A restored interrupt keeps the completeness bit. A requeue does not. */
    fun indexCompleteAfterInterrupt(
        indexComplete: Boolean,
        recovery: InterruptRecovery,
    ): Boolean = recovery == InterruptRecovery.RESTORE_PREVIOUS && indexComplete

    /**
     * What to do with a sidecar left behind by a process that died mid-update.
     * [passagesMatchNewFile] means the passage checkpoint already names the live file.
     */
    fun checkpoint(
        extracting: Boolean,
        extractedSizeBytes: Long,
        finalBytes: Long,
        backupBytes: Long,
        passagesMatchNewFile: Boolean,
    ): CheckpointAction {
        val finalMatchesStored = previousIndexIntact(extractedSizeBytes, finalBytes)
        val backupMatchesStored = previousIndexIntact(extractedSizeBytes, backupBytes)
        if (!extracting) return CheckpointAction.KEEP
        if (passagesMatchNewFile && finalBytes > 0L && !finalMatchesStored) {
            return CheckpointAction.COMMIT_NEW
        }
        if (backupMatchesStored && !passagesMatchNewFile) return CheckpointAction.RESTORE_PREVIOUS
        if (finalMatchesStored) return CheckpointAction.KEEP
        return CheckpointAction.REQUEUE
    }

    /** Generated index rows for an upkeep action. The user's file is never the target. */
    fun generatedIndex(action: LibraryIndexUpkeep.Action): GeneratedIndex = when (action) {
        LibraryIndexUpkeep.Action.REMOVE,
        LibraryIndexUpkeep.Action.DUPLICATE,
        -> GeneratedIndex.DROP
        LibraryIndexUpkeep.Action.REINDEX,
        LibraryIndexUpkeep.Action.UNCHANGED,
        -> GeneratedIndex.KEEP
    }

    fun status(snapshot: InventorySnapshot): IndexingStatus {
        if (isUnsupported(snapshot.extension)) return IndexingStatus.UNSUPPORTED
        if (!PassageText.isPassageSource(snapshot.extension)) return IndexingStatus.NOT_INDEXED
        if (snapshot.extractionStatus == DocumentExtractionStatus.EXTRACTING) {
            return IndexingStatus.EXTRACTING
        }
        if (snapshot.activity == IndexActivity.KEYWORD_INDEXING) return IndexingStatus.KEYWORD_INDEXING
        if (snapshot.activity == IndexActivity.EMBEDDING_PROCESSING) {
            return IndexingStatus.EMBEDDING_PROCESSING
        }
        val previous = snapshot.indexComplete ||
            snapshot.extractionVersion > 0 ||
            snapshot.passageIndexVersion > 0 ||
            snapshot.passageIndexCurrent
        val versionStale = snapshot.extractionStatus == DocumentExtractionStatus.READY &&
            (
                snapshot.extractionVersion != EXTRACTION_VERSION ||
                    (
                        snapshot.indexComplete &&
                            snapshot.passageIndexVersion != PASSAGE_INDEX_VERSION
                        )
                )
        if ((snapshot.fileChanged || versionStale) && previous) return IndexingStatus.NEEDS_REINDEXING
        when (snapshot.extractionStatus) {
            null, DocumentExtractionStatus.PENDING ->
                return if (snapshot.registered) IndexingStatus.QUEUED else IndexingStatus.NOT_INDEXED
            DocumentExtractionStatus.FAILED -> return IndexingStatus.FAILED
            DocumentExtractionStatus.EXTRACTING -> return IndexingStatus.EXTRACTING
            DocumentExtractionStatus.READY -> Unit
        }
        val keywordComplete = snapshot.indexComplete &&
            snapshot.extractionVersion == EXTRACTION_VERSION &&
            passageIndexComplete(snapshot)
        if (!keywordComplete) {
            if (snapshot.passageIndexCurrent &&
                snapshot.indexNote == PassageText.PASSAGE_CAP_NOTE
            ) {
                return IndexingStatus.KEYWORD_INDEXED
            }
            return IndexingStatus.QUEUED
        }
        val embedding = snapshot.embeddingVersion
        if (embedding == null) return IndexingStatus.KEYWORD_INDEXED
        if (embedding < snapshot.requiredEmbeddingVersion) return IndexingStatus.EMBEDDING_PENDING
        return IndexingStatus.FULLY_INDEXED
    }

    /**
     * Work a later scan should pick up. A finished keyword index, a capped
     * store, an unsupported file, and a non-text pack are left alone.
     */
    fun needsProcessing(snapshot: InventorySnapshot): Boolean {
        if (isUnsupported(snapshot.extension) || !PassageText.isPassageSource(snapshot.extension)) {
            return false
        }
        return when (status(snapshot)) {
            IndexingStatus.QUEUED,
            IndexingStatus.NEEDS_REINDEXING,
            IndexingStatus.EXTRACTING,
            IndexingStatus.KEYWORD_INDEXING,
            IndexingStatus.EMBEDDING_PENDING,
            IndexingStatus.EMBEDDING_PROCESSING,
            IndexingStatus.FAILED,
            -> true
            IndexingStatus.NOT_INDEXED -> !snapshot.registered
            IndexingStatus.KEYWORD_INDEXED,
            IndexingStatus.FULLY_INDEXED,
            IndexingStatus.UNSUPPORTED,
            -> false
        }
    }

    /** Valid passage-index evidence: current rows for the live file and the current version. */
    fun passageIndexComplete(snapshot: InventorySnapshot): Boolean =
        snapshot.passageIndexCurrent &&
            snapshot.passageIndexVersion == PASSAGE_INDEX_VERSION

    /** Embeddings start only after the keyword index covers the whole source. */
    fun readyForEmbeddings(snapshot: InventorySnapshot): Boolean {
        val version = snapshot.embeddingVersion ?: return false
        return snapshot.indexComplete &&
            snapshot.extractionVersion == EXTRACTION_VERSION &&
            passageIndexComplete(snapshot) &&
            !snapshot.fileChanged &&
            snapshot.extractionStatus == DocumentExtractionStatus.READY &&
            version < snapshot.requiredEmbeddingVersion
    }
}

enum class IndexingStatus {
    NOT_INDEXED,
    QUEUED,
    EXTRACTING,
    KEYWORD_INDEXING,
    KEYWORD_INDEXED,
    EMBEDDING_PENDING,
    EMBEDDING_PROCESSING,
    FULLY_INDEXED,
    FAILED,
    UNSUPPORTED,
    NEEDS_REINDEXING,
}

/** In-progress work that the extraction status column does not represent. */
enum class IndexActivity {
    IDLE,
    KEYWORD_INDEXING,
    EMBEDDING_PROCESSING,
}

enum class InterruptRecovery {
    /** No committed sidecar. The row can be extracted again. */
    REQUEUE,

    /** The last published sidecar is still intact. */
    RESTORE_PREVIOUS,
}

enum class CheckpointAction {
    /** The published sidecar matches the row, or there is nothing to repair. */
    KEEP,

    /** Put the backup sidecar back. The new attempt did not commit passages. */
    RESTORE_PREVIOUS,

    /** Passages already name the new file. Finish the row from the new sidecar. */
    COMMIT_NEW,

    /** No committed sidecar. Leave the row to be extracted again. */
    REQUEUE,
}

enum class GeneratedIndex {
    KEEP,
    DROP,
}

/**
 * Facts the status function needs. Defaults describe a new registered source
 * so callers and tests set only the fields that matter.
 */
internal data class InventorySnapshot(
    val extension: String,
    val registered: Boolean = true,
    val extractionStatus: DocumentExtractionStatus? = DocumentExtractionStatus.PENDING,
    val indexComplete: Boolean = false,
    val extractionVersion: Int = 0,
    val passageIndexVersion: Int = 0,
    /** True when the passage store has current rows stamped for the live file. */
    val passageIndexCurrent: Boolean = false,
    val embeddingVersion: Int? = KnowledgeInventory.EMBEDDING_VERSION,
    val fileChanged: Boolean = false,
    val indexNote: String? = null,
    val activity: IndexActivity = IndexActivity.IDLE,
    val requiredEmbeddingVersion: Int = KnowledgeInventory.EMBEDDING_VERSION,
)
