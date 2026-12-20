package com.example.arkmobile.library

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import com.example.arkmobile.sqlite.SearchDb
import android.webkit.MimeTypeMap
import java.io.Closeable
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

internal object DocumentIndexRules {
    fun newDocumentId(): String = UUID.randomUUID().toString()

    fun normalizeRelativePath(path: String): String {
        val slashPath = path.replace('\\', '/')
        require(!slashPath.startsWith('/') && !slashPath.matches(Regex("^[A-Za-z]:/.*"))) {
            "Path must be relative to the library directory."
        }
        val normalized = slashPath.trim('/')
        require(normalized.isNotBlank()) { "Relative path cannot be blank." }
        val parts = normalized.split('/')
        require(parts.none { (it.isBlank() || (it == ".") || (it == "..")) }) {
            "Relative path must be normalized and remain inside the library directory."
        }
        return parts.joinToString("/")
    }

    fun canTransition(
        from: DocumentExtractionStatus,
        to: DocumentExtractionStatus,
    ): Boolean = when (from) {
        DocumentExtractionStatus.PENDING ->
            to == DocumentExtractionStatus.EXTRACTING
        DocumentExtractionStatus.EXTRACTING ->
            to == DocumentExtractionStatus.READY ||
                to == DocumentExtractionStatus.FAILED ||
                to == DocumentExtractionStatus.PENDING
        DocumentExtractionStatus.FAILED ->
            to == DocumentExtractionStatus.EXTRACTING
        DocumentExtractionStatus.READY -> false
    }
}

enum class DocumentExtractionStatus {
    PENDING,
    EXTRACTING,
    READY,
    FAILED,
}

data class IndexedDocument(
    val documentId: String,
    val relativePath: String,
    val displayName: String,
    val extension: String,
    val mimeType: String?,
    val sizeBytes: Long,
    val lastModifiedMs: Long,
    val extractionStatus: DocumentExtractionStatus,
    val sidecarName: String,
    val extractedSizeBytes: Long,
    val extractedAtMs: Long?,
    val errorMessage: String?,
    val contentSha256: String? = null,
    val indexComplete: Boolean = false,
    val indexNote: String? = null,
    val addedAtMs: Long = 0L,
    val extractionVersion: Int = 0,
    val passageIndexVersion: Int = 0,
    val embeddingVersion: Int = 0,
    val lastSuccessAtMs: Long? = null,
    val lastError: String? = null,
)

/**
 * Stores stable document identities and extraction state for files inside the library directory.
 * It does not create, move, or delete document or sidecar files.
 */
class DocumentIndexRepository(
    context: Context,
    private val libraryDir: File = File(context.getExternalFilesDir(null), "library"),
    databaseFile: File? = null,
) : Closeable, LibraryDocumentIndex {
    private val dbHelper = DocumentIndexDatabase(
        context.applicationContext,
        databaseFile ?: File(File(libraryDir, "databases"), DocumentIndexDatabase.DATABASE_NAME),
    )
    private val root = libraryDir.canonicalFile
    private val locallyActiveDocumentIds = ConcurrentHashMap.newKeySet<String>()

    @Synchronized
    fun registerDocument(file: File, mimeType: String? = null): IndexedDocument {
        val canonical = requireLibraryFile(file)
        val relativePath = DocumentIndexRules.normalizeRelativePath(canonical.relativeTo(root).path)
        val id = DocumentIndexRules.newDocumentId()
        val values = ContentValues().apply {
            put(DocumentIndexDatabase.COL_DOCUMENT_ID, id)
            put(DocumentIndexDatabase.COL_RELATIVE_PATH, relativePath)
            put(DocumentIndexDatabase.COL_DISPLAY_NAME, canonical.name)
            put(DocumentIndexDatabase.COL_EXTENSION, canonical.extension.lowercase())
            put(DocumentIndexDatabase.COL_MIME_TYPE, mimeType ?: mimeTypeFor(canonical.extension))
            put(DocumentIndexDatabase.COL_SIZE_BYTES, canonical.length())
            put(DocumentIndexDatabase.COL_LAST_MODIFIED_MS, canonical.lastModified())
            put(DocumentIndexDatabase.COL_EXTRACTION_STATUS, DocumentExtractionStatus.PENDING.name)
            put(DocumentIndexDatabase.COL_SIDECAR_NAME, "$id.txt")
            put(DocumentIndexDatabase.COL_EXTRACTED_SIZE_BYTES, 0L)
            putNull(DocumentIndexDatabase.COL_EXTRACTED_AT_MS)
            putNull(DocumentIndexDatabase.COL_ERROR_MESSAGE)
            putNull(DocumentIndexDatabase.COL_CONTENT_SHA256)
            put(DocumentIndexDatabase.COL_INDEX_COMPLETE, 0)
            putNull(DocumentIndexDatabase.COL_INDEX_NOTE)
            put(
                DocumentIndexDatabase.COL_ADDED_AT_MS,
                KnowledgeInventory.addedAtMillis(System.currentTimeMillis()),
            )
            put(DocumentIndexDatabase.COL_EXTRACTION_VERSION, 0)
            put(DocumentIndexDatabase.COL_PASSAGE_INDEX_VERSION, 0)
            put(DocumentIndexDatabase.COL_EMBEDDING_VERSION, 0)
            putNull(DocumentIndexDatabase.COL_LAST_SUCCESS_AT_MS)
            putNull(DocumentIndexDatabase.COL_LAST_ERROR)
        }
        return inTransaction { db ->
            db.insertOrThrow(DocumentIndexDatabase.TABLE_DOCUMENTS, null, values)
            queryById(db, id) ?: error("The registered document could not be read.")
        }
    }

    @Synchronized
    override fun findByPath(path: String): IndexedDocument? {
        val normalized = DocumentIndexRules.normalizeRelativePath(path)
        return queryOne(
            "${DocumentIndexDatabase.COL_RELATIVE_PATH} = ?",
            arrayOf(normalized),
        )
    }

    @Synchronized
    fun findById(documentId: String): IndexedDocument? = queryById(documentId)

    @Synchronized
    fun listDocuments(): List<IndexedDocument> {
        val db = dbHelper.readableDatabase
        db.query(
            DocumentIndexDatabase.TABLE_DOCUMENTS,
            null,
            null,
            null,
            null,
            null,
            null,
        ).use { cursor ->
            val rows = ArrayList<IndexedDocument>(cursor.count)
            while (cursor.moveToNext()) rows += parse(cursor)
            return rows
        }
    }

    /**
     * A READY document whose file changed. Returns it to PENDING so extraction
     * can run again. The previous sidecar, passages, hash, and completeness
     * stay until a new extract is published. An extraction that is already
     * running is left alone.
     */
    fun markChanged(documentId: String): Boolean = withExtractionDeletion {
        synchronized(this) {
            if (isExtractionActive(documentId)) return@synchronized false
            inTransaction { db ->
                val values = ContentValues().apply {
                    put(DocumentIndexDatabase.COL_EXTRACTION_STATUS, DocumentExtractionStatus.PENDING.name)
                    putNull(DocumentIndexDatabase.COL_ERROR_MESSAGE)
                }
                db.update(
                    DocumentIndexDatabase.TABLE_DOCUMENTS,
                    values,
                    "${DocumentIndexDatabase.COL_DOCUMENT_ID} = ? AND ${DocumentIndexDatabase.COL_EXTRACTION_STATUS} = ?",
                    arrayOf(documentId, DocumentExtractionStatus.READY.name),
                ) > 0
            }
        }
    }

    /**
     * Records the file size and time that the current extraction represents.
     * [resetCompleteness] clears a success flag that belonged to the previous bytes.
     */
    @Synchronized
    fun updateFileStamp(
        documentId: String,
        sizeBytes: Long,
        lastModifiedMs: Long,
        resetCompleteness: Boolean = false,
    ): Boolean {
        val values = ContentValues().apply {
            put(DocumentIndexDatabase.COL_SIZE_BYTES, sizeBytes)
            put(DocumentIndexDatabase.COL_LAST_MODIFIED_MS, lastModifiedMs)
            if (resetCompleteness) {
                put(DocumentIndexDatabase.COL_INDEX_COMPLETE, 0)
                putNull(DocumentIndexDatabase.COL_INDEX_NOTE)
                putNull(DocumentIndexDatabase.COL_CONTENT_SHA256)
            }
        }
        return dbHelper.writableDatabase.update(
            DocumentIndexDatabase.TABLE_DOCUMENTS,
            values,
            "${DocumentIndexDatabase.COL_DOCUMENT_ID} = ?",
            arrayOf(documentId),
        ) > 0
    }

    @Synchronized
    fun updatePath(documentId: String, newFile: File): IndexedDocument? {
        val canonical = requireLibraryFile(newFile)
        val relativePath = DocumentIndexRules.normalizeRelativePath(canonical.relativeTo(root).path)
        val values = ContentValues().apply {
            put(DocumentIndexDatabase.COL_RELATIVE_PATH, relativePath)
            put(DocumentIndexDatabase.COL_DISPLAY_NAME, canonical.name)
            put(DocumentIndexDatabase.COL_EXTENSION, canonical.extension.lowercase())
            put(DocumentIndexDatabase.COL_MIME_TYPE, mimeTypeFor(canonical.extension))
            put(DocumentIndexDatabase.COL_SIZE_BYTES, canonical.length())
            put(DocumentIndexDatabase.COL_LAST_MODIFIED_MS, canonical.lastModified())
        }
        return inTransaction { db ->
            val changed = db.update(
                DocumentIndexDatabase.TABLE_DOCUMENTS,
                values,
                "${DocumentIndexDatabase.COL_DOCUMENT_ID} = ?",
                arrayOf(documentId),
            )
            if (changed == 0) null else queryById(db, documentId)
        }
    }

    /** Stores the SHA-256 of the source file. The file itself is not modified. */
    @Synchronized
    fun recordSourceHash(documentId: String, hash: String) {
        if (hash.isBlank()) return
        val values = ContentValues().apply {
            put(DocumentIndexDatabase.COL_CONTENT_SHA256, hash)
        }
        dbHelper.writableDatabase.update(
            DocumentIndexDatabase.TABLE_DOCUMENTS,
            values,
            "${DocumentIndexDatabase.COL_DOCUMENT_ID} = ?",
            arrayOf(documentId),
        )
    }

    /**
     * Records whether the passage index covers the sidecar.
     * A complete result clears the note. A partial result keeps a short note.
     */
    @Synchronized
    fun recordIndexResult(documentId: String, complete: Boolean, note: String?) {
        val values = ContentValues().apply {
            put(DocumentIndexDatabase.COL_INDEX_COMPLETE, if (complete) 1 else 0)
            val stored = PassageText.storedIndexNote(complete, note)
            if (stored == null) {
                putNull(DocumentIndexDatabase.COL_INDEX_NOTE)
            } else {
                put(DocumentIndexDatabase.COL_INDEX_NOTE, stored)
            }
            if (complete) {
                put(DocumentIndexDatabase.COL_EXTRACTION_VERSION, KnowledgeInventory.EXTRACTION_VERSION)
                put(
                    DocumentIndexDatabase.COL_PASSAGE_INDEX_VERSION,
                    KnowledgeInventory.PASSAGE_INDEX_VERSION,
                )
                // Keyword completion does not mean vectors exist. Embedding
                // writes the required version after the passages have vectors.
                put(DocumentIndexDatabase.COL_EMBEDDING_VERSION, 0)
                put(DocumentIndexDatabase.COL_LAST_SUCCESS_AT_MS, System.currentTimeMillis())
                putNull(DocumentIndexDatabase.COL_LAST_ERROR)
            }
        }
        dbHelper.writableDatabase.update(
            DocumentIndexDatabase.TABLE_DOCUMENTS,
            values,
            "${DocumentIndexDatabase.COL_DOCUMENT_ID} = ?",
            arrayOf(documentId),
        )
    }

    /** Records a failed attempt without clearing a previous successful index. */
    @Synchronized
    fun recordAttemptError(documentId: String, message: String?) {
        val stored = KnowledgeInventory.storedError(message) ?: return
        val values = ContentValues().apply {
            put(DocumentIndexDatabase.COL_LAST_ERROR, stored)
        }
        dbHelper.writableDatabase.update(
            DocumentIndexDatabase.TABLE_DOCUMENTS,
            values,
            "${DocumentIndexDatabase.COL_DOCUMENT_ID} = ?",
            arrayOf(documentId),
        )
    }

    /** Stored content hashes for duplicate detection. Missing files are reported and not treated as copies. */
    @Synchronized
    internal fun hashedCopies(): List<LibraryIndexUpkeep.HashedCopy> {
        return listDocuments().mapNotNull { row ->
            val hash = row.contentSha256?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            LibraryIndexUpkeep.HashedCopy(
                path = row.relativePath,
                hash = hash,
                exists = File(root, row.relativePath).isFile,
            )
        }
    }

    /** Starts extraction only from PENDING or FAILED. */
    fun markExtractionStarted(documentId: String): Boolean = withExtractionDeletion {
        synchronized(this) {
            val started = inTransaction { db ->
                val values = ContentValues().apply {
                    put(DocumentIndexDatabase.COL_EXTRACTION_STATUS, DocumentExtractionStatus.EXTRACTING.name)
                    putNull(DocumentIndexDatabase.COL_ERROR_MESSAGE)
                }
                db.update(
                    DocumentIndexDatabase.TABLE_DOCUMENTS,
                    values,
                    "${DocumentIndexDatabase.COL_DOCUMENT_ID} = ? AND ${DocumentIndexDatabase.COL_EXTRACTION_STATUS} IN (?, ?)",
                    arrayOf(
                        documentId,
                        DocumentExtractionStatus.PENDING.name,
                        DocumentExtractionStatus.FAILED.name,
                    ),
                ) > 0
            }
            if (started) {
                activeExtractions.add(documentId)
                locallyActiveDocumentIds.add(documentId)
            }
            started
        }
    }

    /**
     * Marks an EXTRACTING document ready only when its ID-associated sidecar is a completed,
     * non-empty regular file whose size matches [extractedSizeBytes].
     */
    fun markExtractionReady(documentId: String, extractedSizeBytes: Long): Boolean =
        extractedSizeBytes > 0L && withExtractionDeletion {
            synchronized(this) {
                markExtractionReadyLocked(documentId, extractedSizeBytes)
            }
        }

    private fun markExtractionReadyLocked(documentId: String, extractedSizeBytes: Long): Boolean {
        val ready = inTransaction { db ->
            val document = queryById(db, documentId) ?: return@inTransaction false
            if (document.extractionStatus != DocumentExtractionStatus.EXTRACTING) {
                return@inTransaction false
            }
            val sidecar = sidecarFile(document)
            if (!sidecar.isFile || sidecar.length() != extractedSizeBytes) {
                return@inTransaction false
            }
            val values = ContentValues().apply {
                put(DocumentIndexDatabase.COL_EXTRACTION_STATUS, DocumentExtractionStatus.READY.name)
                put(DocumentIndexDatabase.COL_EXTRACTED_SIZE_BYTES, extractedSizeBytes)
                put(DocumentIndexDatabase.COL_EXTRACTED_AT_MS, System.currentTimeMillis())
                putNull(DocumentIndexDatabase.COL_ERROR_MESSAGE)
                putNull(DocumentIndexDatabase.COL_LAST_ERROR)
                put(DocumentIndexDatabase.COL_EXTRACTION_VERSION, KnowledgeInventory.EXTRACTION_VERSION)
            }
            db.update(
                DocumentIndexDatabase.TABLE_DOCUMENTS,
                values,
                "${DocumentIndexDatabase.COL_DOCUMENT_ID} = ? AND ${DocumentIndexDatabase.COL_EXTRACTION_STATUS} = ?",
                arrayOf(documentId, DocumentExtractionStatus.EXTRACTING.name),
            ) > 0
        }
        if (ready) {
            activeExtractions.remove(documentId)
            locallyActiveDocumentIds.remove(documentId)
        }
        return ready
    }

    /**
     * Fails only an in-progress extraction. When the previous sidecar is still
     * intact, the row returns to READY and that index stays complete.
     */
    fun markExtractionFailed(documentId: String, errorMessage: String?): Boolean = withExtractionDeletion {
        synchronized(this) {
            val failed = inTransaction { db ->
                val document = queryById(db, documentId) ?: return@inTransaction false
                if (document.extractionStatus != DocumentExtractionStatus.EXTRACTING) {
                    return@inTransaction false
                }
                val sidecar = sidecarFile(document)
                val sidecarBytes = if (sidecar.isFile) sidecar.length() else -1L
                val keep = KnowledgeInventory.previousIndexIntact(
                    document.extractedSizeBytes,
                    sidecarBytes,
                )
                val stored = KnowledgeInventory.storedError(errorMessage)
                val values = if (keep) {
                    ContentValues().apply {
                        put(
                            DocumentIndexDatabase.COL_EXTRACTION_STATUS,
                            DocumentExtractionStatus.READY.name,
                        )
                        putNull(DocumentIndexDatabase.COL_ERROR_MESSAGE)
                        put(
                            DocumentIndexDatabase.COL_LAST_ERROR,
                            stored ?: "Text extraction failed.",
                        )
                    }
                } else {
                    ContentValues().apply {
                        put(
                            DocumentIndexDatabase.COL_EXTRACTION_STATUS,
                            DocumentExtractionStatus.FAILED.name,
                        )
                        put(DocumentIndexDatabase.COL_EXTRACTED_SIZE_BYTES, 0L)
                        putNull(DocumentIndexDatabase.COL_EXTRACTED_AT_MS)
                        if (stored == null) {
                            putNull(DocumentIndexDatabase.COL_ERROR_MESSAGE)
                        } else {
                            put(DocumentIndexDatabase.COL_ERROR_MESSAGE, stored)
                        }
                        put(
                            DocumentIndexDatabase.COL_LAST_ERROR,
                            stored ?: "Text extraction failed.",
                        )
                        put(DocumentIndexDatabase.COL_INDEX_COMPLETE, 0)
                        putNull(DocumentIndexDatabase.COL_INDEX_NOTE)
                    }
                }
                db.update(
                    DocumentIndexDatabase.TABLE_DOCUMENTS,
                    values,
                    "${DocumentIndexDatabase.COL_DOCUMENT_ID} = ? AND ${DocumentIndexDatabase.COL_EXTRACTION_STATUS} = ?",
                    arrayOf(documentId, DocumentExtractionStatus.EXTRACTING.name),
                ) > 0
            }
            if (failed) {
                activeExtractions.remove(documentId)
                locallyActiveDocumentIds.remove(documentId)
            }
            failed
        }
    }

    /**
     * Explicitly recovers work left in EXTRACTING after process interruption.
     * Active extraction is never reset implicitly by the query methods.
     */
    fun resetInterruptedExtractions(): Int = withExtractionDeletion {
        synchronized(this) {
            inTransaction { db ->
                val activeIds = activeExtractions.toList()
                val statusSelection = buildString {
                    append("${DocumentIndexDatabase.COL_EXTRACTION_STATUS} = ?")
                    if (activeIds.isNotEmpty()) {
                        append(" AND ${DocumentIndexDatabase.COL_DOCUMENT_ID} NOT IN (")
                        append(activeIds.joinToString(",") { "?" })
                        append(")")
                    }
                }
                val selectionArgs = arrayOf(DocumentExtractionStatus.EXTRACTING.name, *activeIds.toTypedArray())
                val stuck = ArrayList<IndexedDocument>()
                db.query(
                    DocumentIndexDatabase.TABLE_DOCUMENTS,
                    null,
                    statusSelection,
                    selectionArgs,
                    null,
                    null,
                    null,
                ).use { cursor ->
                    while (cursor.moveToNext()) stuck += parse(cursor)
                }
                var recovered = 0
                for (document in stuck) {
                    val sidecar = sidecarFile(document)
                    val sidecarBytes = if (sidecar.isFile) sidecar.length() else -1L
                    val restore = KnowledgeInventory.recoverInterrupt(
                        document.extractedSizeBytes,
                        sidecarBytes,
                    ) == InterruptRecovery.RESTORE_PREVIOUS
                    val values = if (restore) {
                        ContentValues().apply {
                            put(
                                DocumentIndexDatabase.COL_EXTRACTION_STATUS,
                                DocumentExtractionStatus.READY.name,
                            )
                            if (document.lastError.isNullOrBlank()) {
                                put(
                                    DocumentIndexDatabase.COL_LAST_ERROR,
                                    KnowledgeInventory.INTERRUPTED_NOTE,
                                )
                            }
                        }
                    } else {
                        ContentValues().apply {
                            put(
                                DocumentIndexDatabase.COL_EXTRACTION_STATUS,
                                DocumentExtractionStatus.PENDING.name,
                            )
                            put(DocumentIndexDatabase.COL_EXTRACTED_SIZE_BYTES, 0L)
                            putNull(DocumentIndexDatabase.COL_EXTRACTED_AT_MS)
                            putNull(DocumentIndexDatabase.COL_ERROR_MESSAGE)
                            put(DocumentIndexDatabase.COL_INDEX_COMPLETE, 0)
                            putNull(DocumentIndexDatabase.COL_INDEX_NOTE)
                        }
                    }
                    recovered += db.update(
                        DocumentIndexDatabase.TABLE_DOCUMENTS,
                        values,
                        "${DocumentIndexDatabase.COL_DOCUMENT_ID} = ? AND " +
                            "${DocumentIndexDatabase.COL_EXTRACTION_STATUS} = ?",
                        arrayOf(document.documentId, DocumentExtractionStatus.EXTRACTING.name),
                    )
                }
                recovered
            }
        }
    }

    @Synchronized
    override fun removeDocument(documentId: String): Boolean {
        if (isExtractionActive(documentId)) return false
        val removed = inTransaction { db ->
            db.delete(
                DocumentIndexDatabase.TABLE_DOCUMENTS,
                "${DocumentIndexDatabase.COL_DOCUMENT_ID} = ?",
                arrayOf(documentId),
            ) > 0
        }
        return removed
    }

    @Synchronized
    override fun isExtractionActive(documentId: String): Boolean = activeExtractions.contains(documentId)

    override fun close() {
        withExtractionDeletion {
            synchronized(this) {
                locallyActiveDocumentIds.forEach(activeExtractions::remove)
                locallyActiveDocumentIds.clear()
                dbHelper.close()
            }
        }
    }

    companion object {
        private val activeExtractions = ConcurrentHashMap.newKeySet<String>()

        /**
         * Serializes extraction status changes with deletion.
         * The same thread may enter again. Lock order is this gate, then
         * [LibraryCatalog.lock], then a repository monitor, then a SQLite transaction.
         */
        private val extractionDeletionGate = Any()

        internal fun <T> withExtractionDeletion(block: () -> T): T =
            synchronized(extractionDeletionGate) { block() }
    }

    private fun requireLibraryFile(file: File): File {
        val canonical = file.canonicalFile
        require(canonical != root && LibraryPaths.isInside(root, canonical)) {
            "Document path must be inside the library directory."
        }
        require(canonical.isFile) {
            "Document path must be an existing regular file."
        }
        return canonical
    }

    private fun mimeTypeFor(extension: String): String? =
        MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension.lowercase())

    private fun sidecarFile(document: IndexedDocument): File =
        File(File(File(libraryDir, "documents/extracted"), "by-id"), document.sidecarName)

    private fun queryById(id: String): IndexedDocument? = queryOne(
        "${DocumentIndexDatabase.COL_DOCUMENT_ID} = ?",
        arrayOf(id),
    )

    private fun queryById(
        db: SearchDb,
        id: String,
    ): IndexedDocument? {
        db.query(
            DocumentIndexDatabase.TABLE_DOCUMENTS,
            null,
            "${DocumentIndexDatabase.COL_DOCUMENT_ID} = ?",
            arrayOf(id),
            null,
            null,
            null,
            "1",
        ).use { cursor ->
            return if (cursor.moveToFirst()) parse(cursor) else null
        }
    }

    private fun queryOne(selection: String, args: Array<String>): IndexedDocument? {
        val db = dbHelper.readableDatabase
        db.query(
            DocumentIndexDatabase.TABLE_DOCUMENTS,
            null,
            selection,
            args,
            null,
            null,
            null,
            "1",
        ).use { cursor ->
            return if (cursor.moveToFirst()) parse(cursor) else null
        }
    }

    private fun parse(cursor: Cursor): IndexedDocument {
        fun string(column: String): String =
            cursor.getString(cursor.getColumnIndexOrThrow(column))
        fun nullableString(column: String): String? {
            val index = cursor.getColumnIndexOrThrow(column)
            return if (cursor.isNull(index)) null else cursor.getString(index)
        }
        fun nullableLong(column: String): Long? {
            val index = cursor.getColumnIndexOrThrow(column)
            return if (cursor.isNull(index)) null else cursor.getLong(index)
        }
        fun flag(column: String): Boolean {
            val index = cursor.getColumnIndexOrThrow(column)
            return !cursor.isNull(index) && cursor.getInt(index) != 0
        }

        return IndexedDocument(
            documentId = string(DocumentIndexDatabase.COL_DOCUMENT_ID),
            relativePath = string(DocumentIndexDatabase.COL_RELATIVE_PATH),
            displayName = string(DocumentIndexDatabase.COL_DISPLAY_NAME),
            extension = string(DocumentIndexDatabase.COL_EXTENSION),
            mimeType = nullableString(DocumentIndexDatabase.COL_MIME_TYPE),
            sizeBytes = cursor.getLong(cursor.getColumnIndexOrThrow(DocumentIndexDatabase.COL_SIZE_BYTES)),
            lastModifiedMs = cursor.getLong(cursor.getColumnIndexOrThrow(DocumentIndexDatabase.COL_LAST_MODIFIED_MS)),
            extractionStatus = DocumentExtractionStatus.valueOf(
                string(DocumentIndexDatabase.COL_EXTRACTION_STATUS),
            ),
            sidecarName = string(DocumentIndexDatabase.COL_SIDECAR_NAME),
            extractedSizeBytes = cursor.getLong(
                cursor.getColumnIndexOrThrow(DocumentIndexDatabase.COL_EXTRACTED_SIZE_BYTES),
            ),
            extractedAtMs = nullableLong(DocumentIndexDatabase.COL_EXTRACTED_AT_MS),
            errorMessage = nullableString(DocumentIndexDatabase.COL_ERROR_MESSAGE),
            contentSha256 = nullableString(DocumentIndexDatabase.COL_CONTENT_SHA256),
            indexComplete = flag(DocumentIndexDatabase.COL_INDEX_COMPLETE),
            indexNote = nullableString(DocumentIndexDatabase.COL_INDEX_NOTE),
            addedAtMs = cursor.getLong(cursor.getColumnIndexOrThrow(DocumentIndexDatabase.COL_ADDED_AT_MS)),
            extractionVersion = cursor.getInt(
                cursor.getColumnIndexOrThrow(DocumentIndexDatabase.COL_EXTRACTION_VERSION),
            ),
            passageIndexVersion = cursor.getInt(
                cursor.getColumnIndexOrThrow(DocumentIndexDatabase.COL_PASSAGE_INDEX_VERSION),
            ),
            embeddingVersion = cursor.getInt(
                cursor.getColumnIndexOrThrow(DocumentIndexDatabase.COL_EMBEDDING_VERSION),
            ),
            lastSuccessAtMs = nullableLong(DocumentIndexDatabase.COL_LAST_SUCCESS_AT_MS),
            lastError = nullableString(DocumentIndexDatabase.COL_LAST_ERROR),
        )
    }

    // No KTX transaction{} exists for the framework SQLiteDatabase (only Room's
    // SupportSQLiteDatabase has one); manual transaction handling is intentional.
    @android.annotation.SuppressLint("UseKtx")
    private fun <T> inTransaction(block: (SearchDb) -> T): T {
        val db = dbHelper.writableDatabase
        db.beginTransaction()
        val result = try {
            block(db).also { db.setTransactionSuccessful() }
        } finally {
            db.endTransaction()
        }
        return result
    }
}
