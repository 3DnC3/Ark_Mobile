package com.example.arkmobile.library

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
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
     * can run again. An extraction that is already running is left alone.
     */
    fun markChanged(documentId: String): Boolean = withExtractionDeletion {
        synchronized(this) {
            if (isExtractionActive(documentId)) return@synchronized false
            inTransaction { db ->
                val values = ContentValues().apply {
                    put(DocumentIndexDatabase.COL_EXTRACTION_STATUS, DocumentExtractionStatus.PENDING.name)
                    put(DocumentIndexDatabase.COL_EXTRACTED_SIZE_BYTES, 0L)
                    putNull(DocumentIndexDatabase.COL_EXTRACTED_AT_MS)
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

    /** Records the file size and time that the current extraction represents. */
    @Synchronized
    fun updateFileStamp(documentId: String, sizeBytes: Long, lastModifiedMs: Long): Boolean {
        val values = ContentValues().apply {
            put(DocumentIndexDatabase.COL_SIZE_BYTES, sizeBytes)
            put(DocumentIndexDatabase.COL_LAST_MODIFIED_MS, lastModifiedMs)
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

    /** Starts extraction only from PENDING or FAILED. */
    fun markExtractionStarted(documentId: String): Boolean = withExtractionDeletion {
        synchronized(this) {
            val started = inTransaction { db ->
                val values = ContentValues().apply {
                    put(DocumentIndexDatabase.COL_EXTRACTION_STATUS, DocumentExtractionStatus.EXTRACTING.name)
                    put(DocumentIndexDatabase.COL_EXTRACTED_SIZE_BYTES, 0L)
                    putNull(DocumentIndexDatabase.COL_EXTRACTED_AT_MS)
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

    /** Fails only an in-progress extraction. */
    fun markExtractionFailed(documentId: String, errorMessage: String?): Boolean = withExtractionDeletion {
        synchronized(this) {
            val failed = inTransaction { db ->
                val values = ContentValues().apply {
                    put(DocumentIndexDatabase.COL_EXTRACTION_STATUS, DocumentExtractionStatus.FAILED.name)
                    put(DocumentIndexDatabase.COL_EXTRACTED_SIZE_BYTES, 0L)
                    putNull(DocumentIndexDatabase.COL_EXTRACTED_AT_MS)
                    if (errorMessage == null) putNull(DocumentIndexDatabase.COL_ERROR_MESSAGE)
                    else put(DocumentIndexDatabase.COL_ERROR_MESSAGE, errorMessage)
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
                val values = ContentValues().apply {
                    put(DocumentIndexDatabase.COL_EXTRACTION_STATUS, DocumentExtractionStatus.PENDING.name)
                    put(DocumentIndexDatabase.COL_EXTRACTED_SIZE_BYTES, 0L)
                    putNull(DocumentIndexDatabase.COL_EXTRACTED_AT_MS)
                    putNull(DocumentIndexDatabase.COL_ERROR_MESSAGE)
                }
                db.update(
                    DocumentIndexDatabase.TABLE_DOCUMENTS,
                    values,
                    statusSelection,
                    selectionArgs,
                )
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
        db: android.database.sqlite.SQLiteDatabase,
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
        )
    }

    // No KTX transaction{} exists for the framework SQLiteDatabase (only Room's
    // SupportSQLiteDatabase has one); manual transaction handling is intentional.
    @android.annotation.SuppressLint("UseKtx")
    private fun <T> inTransaction(block: (android.database.sqlite.SQLiteDatabase) -> T): T {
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
