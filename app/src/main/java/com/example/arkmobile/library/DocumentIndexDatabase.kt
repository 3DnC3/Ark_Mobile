package com.example.arkmobile.library

import android.content.Context
import android.database.SQLException
import com.example.arkmobile.sqlite.SearchDb
import com.example.arkmobile.sqlite.SearchSqlite
import java.io.Closeable
import java.io.File

/**
 * SQLite storage for stable identities and extraction state of library documents.
 * This index is intentionally independent of the download catalog.
 * Packs and this file use the bundled FTS5 engine. Other app databases do not.
 * Write-ahead logging stays off.
 */
internal class DocumentIndexDatabase(
    context: Context,
    databaseFile: File = File(context.getExternalFilesDir(null), "library/databases/$DATABASE_NAME"),
) : Closeable {
    init {
        databaseFile.parentFile?.mkdirs()
    }

    private val helper = SearchSqlite.openHelper(
        context,
        databaseFile.absolutePath,
        DATABASE_VERSION,
        object : SearchSqlite.Callback {
            override fun onCreate(db: SearchDb) = createSchema(db)
            override fun onUpgrade(db: SearchDb, oldVersion: Int, newVersion: Int) =
                upgradeSchema(db, oldVersion, newVersion)
            override fun onDowngrade(db: SearchDb, oldVersion: Int, newVersion: Int) =
                refuseDowngrade(oldVersion, newVersion)
            override fun onOpen(db: SearchDb) {
                // Imports and background indexing can hold separate helper
                // connections to this WAL-off database at the same time.
                // A short busy wait lets the losing writer retry instead of
                // failing a file import with "database is locked".
                runCatching { db.execSQL("PRAGMA busy_timeout = 5000") }
                ensurePassageFts(db)
            }
        },
    )

    val readableDatabase: SearchDb
        get() = helper.readableDatabase

    val writableDatabase: SearchDb
        get() = helper.writableDatabase

    override fun close() {
        helper.close()
    }

    private fun createSchema(db: SearchDb) {
        db.execSQL(
            """
            CREATE TABLE $TABLE_DOCUMENTS (
                $COL_DOCUMENT_ID TEXT NOT NULL PRIMARY KEY,
                $COL_RELATIVE_PATH TEXT NOT NULL UNIQUE,
                $COL_DISPLAY_NAME TEXT NOT NULL,
                $COL_EXTENSION TEXT NOT NULL,
                $COL_MIME_TYPE TEXT,
                $COL_SIZE_BYTES INTEGER NOT NULL,
                $COL_LAST_MODIFIED_MS INTEGER NOT NULL,
                $COL_EXTRACTION_STATUS TEXT NOT NULL,
                $COL_SIDECAR_NAME TEXT NOT NULL UNIQUE,
                $COL_EXTRACTED_SIZE_BYTES INTEGER NOT NULL DEFAULT 0,
                $COL_EXTRACTED_AT_MS INTEGER,
                $COL_ERROR_MESSAGE TEXT,
                $COL_CONTENT_SHA256 TEXT,
                $COL_INDEX_COMPLETE INTEGER NOT NULL DEFAULT 0,
                $COL_INDEX_NOTE TEXT,
                $COL_ADDED_AT_MS INTEGER NOT NULL DEFAULT 0,
                $COL_EXTRACTION_VERSION INTEGER NOT NULL DEFAULT 0,
                $COL_PASSAGE_INDEX_VERSION INTEGER NOT NULL DEFAULT 0,
                $COL_EMBEDDING_VERSION INTEGER NOT NULL DEFAULT 0,
                $COL_LAST_SUCCESS_AT_MS INTEGER,
                $COL_LAST_ERROR TEXT
            )
            """.trimIndent(),
        )
        db.execSQL(
            "CREATE INDEX index_$TABLE_DOCUMENTS${COL_EXTRACTION_STATUS} ON $TABLE_DOCUMENTS ($COL_EXTRACTION_STATUS)",
        )
        db.execSQL(
            "CREATE INDEX index_${TABLE_DOCUMENTS}_content_sha256 ON $TABLE_DOCUMENTS ($COL_CONTENT_SHA256)",
        )
        createAnalysisTable(db)
        createPassageStorage(db)
        createZimCheckpointTable(db)
        createPassageEmbeddingTables(db)
    }

    private fun upgradeSchema(db: SearchDb, oldVersion: Int, newVersion: Int) {
        var version = oldVersion
        while (version < newVersion) {
            val migration = MIGRATIONS[version]
                ?: throw IllegalStateException("No document-index migration from version $version.")
            migration(db)
            version += 1
        }
    }

    private fun refuseDowngrade(oldVersion: Int, newVersion: Int) {
        throw IllegalStateException(
            "Document-index downgrade from version $oldVersion to $newVersion is not supported.",
        )
    }

    companion object {
        const val DATABASE_NAME = "document_index.db"
        const val DATABASE_VERSION = 12
        private val MIGRATIONS: Map<Int, (SearchDb) -> Unit> = mapOf(
            1 to { db -> createAnalysisTable(db) },
            2 to { db ->
                addColumnIfMissing(
                    db,
                    TABLE_FILE_ANALYSIS,
                    COL_ANALYSIS_INTERACTION_COUNT,
                    "INTEGER NOT NULL DEFAULT 0",
                )
                addColumnIfMissing(
                    db,
                    TABLE_FILE_ANALYSIS,
                    COL_ANALYSIS_LAST_RETRIEVED_AT_MS,
                    "INTEGER NOT NULL DEFAULT 0",
                )
            },
            3 to { db ->
                addColumnIfMissing(
                    db,
                    TABLE_FILE_ANALYSIS,
                    COL_ANALYSIS_SEARCH_TERMS,
                    "TEXT NOT NULL DEFAULT ''",
                )
            },
            4 to { db ->
                addColumnIfMissing(
                    db,
                    TABLE_FILE_ANALYSIS,
                    COL_ANALYSIS_SOURCE_SIZE,
                    "INTEGER NOT NULL DEFAULT 0",
                )
                addColumnIfMissing(
                    db,
                    TABLE_FILE_ANALYSIS,
                    COL_ANALYSIS_SOURCE_MODIFIED,
                    "INTEGER NOT NULL DEFAULT 0",
                )
            },
            5 to { db -> createPassageStorage(db) },
            6 to { db ->
                addColumnIfMissing(
                    db,
                    TABLE_FILE_ANALYSIS,
                    COL_ANALYSIS_FULL,
                    "INTEGER NOT NULL DEFAULT 0",
                )
                addColumnIfMissing(
                    db,
                    TABLE_FILE_ANALYSIS,
                    COL_ANALYSIS_PASSAGES,
                    "INTEGER NOT NULL DEFAULT 0",
                )
            },
            // Existing libraries stay complete so the upgrade does not reindex every file.
            // registerDocument sets index_complete to 0 on each new row.
            7 to { db ->
                addColumnIfMissing(db, TABLE_DOCUMENTS, COL_CONTENT_SHA256, "TEXT")
                addColumnIfMissing(
                    db,
                    TABLE_DOCUMENTS,
                    COL_INDEX_COMPLETE,
                    "INTEGER NOT NULL DEFAULT 1",
                )
                addColumnIfMissing(db, TABLE_DOCUMENTS, COL_INDEX_NOTE, "TEXT")
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_${TABLE_DOCUMENTS}_content_sha256 " +
                        "ON $TABLE_DOCUMENTS ($COL_CONTENT_SHA256)",
                )
            },
            // Existing extractions stay complete so the upgrade does not extract every
            // file again. Passage completion is stamped only where stored passage rows
            // actually match the document's file stamp; extraction flags alone are not
            // passage evidence. registerDocument starts new rows at version 0.
            8 to { db ->
                addColumnIfMissing(db, TABLE_DOCUMENTS, COL_ADDED_AT_MS, "INTEGER NOT NULL DEFAULT 0")
                addColumnIfMissing(
                    db,
                    TABLE_DOCUMENTS,
                    COL_EXTRACTION_VERSION,
                    "INTEGER NOT NULL DEFAULT 0",
                )
                addColumnIfMissing(
                    db,
                    TABLE_DOCUMENTS,
                    COL_PASSAGE_INDEX_VERSION,
                    "INTEGER NOT NULL DEFAULT 0",
                )
                addColumnIfMissing(
                    db,
                    TABLE_DOCUMENTS,
                    COL_EMBEDDING_VERSION,
                    "INTEGER NOT NULL DEFAULT 0",
                )
                addColumnIfMissing(db, TABLE_DOCUMENTS, COL_LAST_SUCCESS_AT_MS, "INTEGER")
                addColumnIfMissing(db, TABLE_DOCUMENTS, COL_LAST_ERROR, "TEXT")
                db.execSQL(
                    """
                    UPDATE $TABLE_DOCUMENTS
                    SET $COL_EXTRACTION_VERSION = ${KnowledgeInventory.EXTRACTION_VERSION}
                    WHERE $COL_EXTRACTION_STATUS = 'READY' OR $COL_INDEX_COMPLETE = 1
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    UPDATE $TABLE_DOCUMENTS
                    SET $COL_PASSAGE_INDEX_VERSION = ${KnowledgeInventory.PASSAGE_INDEX_VERSION}
                    WHERE (${validPassageEvidenceSql()})
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    UPDATE $TABLE_DOCUMENTS
                    SET $COL_LAST_SUCCESS_AT_MS = $COL_EXTRACTED_AT_MS
                    WHERE $COL_LAST_SUCCESS_AT_MS IS NULL
                      AND $COL_EXTRACTED_AT_MS IS NOT NULL
                      AND ($COL_EXTRACTION_STATUS = 'READY' OR $COL_INDEX_COMPLETE = 1)
                    """.trimIndent(),
                )
            },
            // Article resume state. Existing document rows are not rewritten.
            9 to { db -> createZimCheckpointTable(db) },
            // Passage vectors. Existing document rows keep their embedding version.
            10 to { db -> createPassageEmbeddingTables(db) },
            // Repair passage version flags written before passage rows were required.
            // Valid passage indexes and their rows stay intact.
            11 to { db ->
                db.execSQL(
                    """
                    UPDATE $TABLE_DOCUMENTS
                    SET $COL_PASSAGE_INDEX_VERSION = 0
                    WHERE $COL_PASSAGE_INDEX_VERSION <> 0
                      AND NOT (${validPassageEvidenceSql()})
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    UPDATE $TABLE_DOCUMENTS
                    SET $COL_PASSAGE_INDEX_VERSION = ${KnowledgeInventory.PASSAGE_INDEX_VERSION}
                    WHERE $COL_PASSAGE_INDEX_VERSION = 0
                      AND (${validPassageEvidenceSql()})
                    """.trimIndent(),
                )
            },
        )

        private fun validPassageEvidenceSql(): String = """
            $COL_EXTRACTION_STATUS = 'READY'
            AND EXISTS (
                SELECT 1 FROM $TABLE_PASSAGE_FILES pf
                WHERE pf.$COL_PASSAGE_FILE_PATH = $TABLE_DOCUMENTS.$COL_RELATIVE_PATH
                  AND pf.$COL_PASSAGE_FILE_SIZE = $TABLE_DOCUMENTS.$COL_SIZE_BYTES
                  AND pf.$COL_PASSAGE_FILE_MODIFIED = $TABLE_DOCUMENTS.$COL_LAST_MODIFIED_MS
                  AND pf.$COL_PASSAGE_FILE_COUNT > 0
            )
            AND EXISTS (
                SELECT 1 FROM $TABLE_PASSAGES p
                WHERE p.$COL_PASSAGE_PATH = $TABLE_DOCUMENTS.$COL_RELATIVE_PATH
            )
        """.trimIndent()

        const val TABLE_ZIM_CHECKPOINTS = "zim_article_checkpoints"
        const val COL_ZIM_ARCHIVE_ID = "archive_id"
        const val COL_ZIM_PATH = "relative_path"
        const val COL_ZIM_HASH = "content_sha256"
        const val COL_ZIM_PHASE = "phase"
        const val COL_ZIM_LAST_PATH = "last_article_path"
        const val COL_ZIM_ARTICLES = "articles_processed"
        const val COL_ZIM_FAILURES = "failure_count"
        const val COL_ZIM_PASSAGES = "passages_generated"
        const val COL_ZIM_EMBEDDING_VERSION = "embedding_version"
        const val COL_ZIM_EMBEDDING_PENDING = "embedding_pending"
        const val COL_ZIM_SIZE = "source_size_bytes"
        const val COL_ZIM_MODIFIED = "source_modified_ms"
        const val COL_ZIM_LANGUAGE = "language"
        const val COL_ZIM_NOTE = "index_note"
        const val COL_ZIM_UPDATED = "updated_at_ms"

        const val TABLE_PASSAGE_EMBEDDINGS = "passage_embeddings"
        const val COL_EMBEDDING_PASSAGE_ID = "passage_id"
        const val COL_EMBEDDING_PATH = "relative_path"
        const val COL_EMBEDDING_MODEL = "model_name"
        const val COL_EMBEDDING_MODEL_VERSION = "model_version"
        const val COL_EMBEDDING_DIMENSION = "dimension"
        const val COL_EMBEDDING_VECTOR = "vector"
        const val COL_EMBEDDING_BUCKET = "bucket"
        const val COL_EMBEDDING_UPDATED = "updated_at_ms"

        const val TABLE_EMBEDDING_ATTEMPTS = "embedding_attempts"
        const val COL_ATTEMPT_PASSAGE_ID = "passage_id"
        const val COL_ATTEMPT_PATH = "relative_path"
        const val COL_ATTEMPT_COUNT = "attempts"
        const val COL_ATTEMPT_ERROR = "last_error"
        const val COL_ATTEMPT_UPDATED = "updated_at_ms"

        private fun createPassageEmbeddingTables(db: SearchDb) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS $TABLE_PASSAGE_EMBEDDINGS (
                    $COL_EMBEDDING_PASSAGE_ID INTEGER NOT NULL PRIMARY KEY,
                    $COL_EMBEDDING_PATH TEXT NOT NULL,
                    $COL_EMBEDDING_MODEL TEXT NOT NULL,
                    $COL_EMBEDDING_MODEL_VERSION TEXT NOT NULL,
                    $COL_EMBEDDING_DIMENSION INTEGER NOT NULL,
                    $COL_EMBEDDING_VECTOR BLOB NOT NULL,
                    $COL_EMBEDDING_BUCKET INTEGER NOT NULL,
                    $COL_EMBEDDING_UPDATED INTEGER NOT NULL
                )
                """.trimIndent(),
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS index_${TABLE_PASSAGE_EMBEDDINGS}_path " +
                    "ON $TABLE_PASSAGE_EMBEDDINGS ($COL_EMBEDDING_PATH)",
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS index_${TABLE_PASSAGE_EMBEDDINGS}_bucket " +
                    "ON $TABLE_PASSAGE_EMBEDDINGS ($COL_EMBEDDING_MODEL, $COL_EMBEDDING_MODEL_VERSION, $COL_EMBEDDING_BUCKET)",
            )
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS $TABLE_EMBEDDING_ATTEMPTS (
                    $COL_ATTEMPT_PASSAGE_ID INTEGER NOT NULL PRIMARY KEY,
                    $COL_ATTEMPT_PATH TEXT NOT NULL,
                    $COL_ATTEMPT_COUNT INTEGER NOT NULL,
                    $COL_ATTEMPT_ERROR TEXT,
                    $COL_ATTEMPT_UPDATED INTEGER NOT NULL
                )
                """.trimIndent(),
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS index_${TABLE_EMBEDDING_ATTEMPTS}_path " +
                    "ON $TABLE_EMBEDDING_ATTEMPTS ($COL_ATTEMPT_PATH)",
            )
        }

        private fun createZimCheckpointTable(db: SearchDb) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS $TABLE_ZIM_CHECKPOINTS (
                    $COL_ZIM_ARCHIVE_ID TEXT NOT NULL PRIMARY KEY,
                    $COL_ZIM_PATH TEXT NOT NULL UNIQUE,
                    $COL_ZIM_HASH TEXT NOT NULL,
                    $COL_ZIM_PHASE TEXT NOT NULL,
                    $COL_ZIM_LAST_PATH TEXT,
                    $COL_ZIM_ARTICLES INTEGER NOT NULL DEFAULT 0,
                    $COL_ZIM_FAILURES INTEGER NOT NULL DEFAULT 0,
                    $COL_ZIM_PASSAGES INTEGER NOT NULL DEFAULT 0,
                    $COL_ZIM_EMBEDDING_VERSION INTEGER NOT NULL DEFAULT 0,
                    $COL_ZIM_EMBEDDING_PENDING INTEGER NOT NULL DEFAULT 0,
                    $COL_ZIM_SIZE INTEGER NOT NULL,
                    $COL_ZIM_MODIFIED INTEGER NOT NULL,
                    $COL_ZIM_LANGUAGE TEXT,
                    $COL_ZIM_NOTE TEXT,
                    $COL_ZIM_UPDATED INTEGER NOT NULL
                )
                """.trimIndent(),
            )
        }

        private fun addColumnIfMissing(
            db: SearchDb,
            table: String,
            column: String,
            definition: String,
        ) {
            val present = db.rawQuery("PRAGMA table_info($table)", null).use { cursor ->
                val name = cursor.getColumnIndexOrThrow("name")
                while (cursor.moveToNext()) {
                    if (cursor.getString(name) == column) return@use true
                }
                false
            }
            if (!present) {
                db.execSQL("ALTER TABLE $table ADD COLUMN $column $definition")
            }
        }
        const val TABLE_DOCUMENTS = "documents"

        const val TABLE_FILE_ANALYSIS = "file_analysis"
        const val COL_ANALYSIS_PATH = "relative_path"
        const val COL_ANALYSIS_CATEGORY = "category_id"
        const val COL_ANALYSIS_DETECTED = "detected_category_id"
        const val COL_ANALYSIS_CONFIDENCE = "confidence"
        const val COL_ANALYSIS_CONTENT_TYPE = "content_type"
        const val COL_ANALYSIS_TOPICS = "topics"
        const val COL_ANALYSIS_SUMMARY = "summary"
        const val COL_ANALYSIS_WORDS = "word_count"
        const val COL_ANALYSIS_AT_MS = "analyzed_at_ms"
        const val COL_ANALYSIS_INTERACTION_COUNT = "interaction_count"
        const val COL_ANALYSIS_LAST_RETRIEVED_AT_MS = "last_retrieved_at_ms"
        const val COL_ANALYSIS_SEARCH_TERMS = "search_terms"
        const val COL_ANALYSIS_SOURCE_SIZE = "source_size_bytes"
        const val COL_ANALYSIS_SOURCE_MODIFIED = "source_modified_ms"
        const val COL_ANALYSIS_FULL = "full_analysis_done"
        const val COL_ANALYSIS_PASSAGES = "passages_indexed"

        /** One analysis row per library file, keyed by its library-relative path. */
        private fun createAnalysisTable(db: SearchDb) {
            db.execSQL(
                """
                CREATE TABLE $TABLE_FILE_ANALYSIS (
                    $COL_ANALYSIS_PATH TEXT NOT NULL PRIMARY KEY,
                    $COL_ANALYSIS_CATEGORY TEXT NOT NULL,
                    $COL_ANALYSIS_DETECTED TEXT,
                    $COL_ANALYSIS_CONFIDENCE REAL NOT NULL,
                    $COL_ANALYSIS_CONTENT_TYPE TEXT NOT NULL,
                    $COL_ANALYSIS_TOPICS TEXT NOT NULL,
                    $COL_ANALYSIS_SUMMARY TEXT NOT NULL,
                    $COL_ANALYSIS_WORDS INTEGER NOT NULL,
                    $COL_ANALYSIS_AT_MS INTEGER NOT NULL,
                    $COL_ANALYSIS_INTERACTION_COUNT INTEGER NOT NULL DEFAULT 0,
                    $COL_ANALYSIS_LAST_RETRIEVED_AT_MS INTEGER NOT NULL DEFAULT 0,
                    $COL_ANALYSIS_SEARCH_TERMS TEXT NOT NULL DEFAULT '',
                    $COL_ANALYSIS_SOURCE_SIZE INTEGER NOT NULL DEFAULT 0,
                    $COL_ANALYSIS_SOURCE_MODIFIED INTEGER NOT NULL DEFAULT 0,
                    $COL_ANALYSIS_FULL INTEGER NOT NULL DEFAULT 0,
                    $COL_ANALYSIS_PASSAGES INTEGER NOT NULL DEFAULT 0
                )
                """.trimIndent(),
            )
            db.execSQL(
                "CREATE INDEX index_$TABLE_FILE_ANALYSIS$COL_ANALYSIS_CATEGORY " +
                    "ON $TABLE_FILE_ANALYSIS ($COL_ANALYSIS_CATEGORY)",
            )
        }

        const val TABLE_PASSAGES = "passages"
        const val COL_PASSAGE_ID = "passage_id"
        const val COL_PASSAGE_PATH = "relative_path"
        const val COL_PASSAGE_FILE_NAME = "file_name"
        const val COL_PASSAGE_PAGE = "page_number"
        const val COL_PASSAGE_SECTION = "section_title"
        const val COL_PASSAGE_BODY = "body"
        const val COL_PASSAGE_ORDINAL = "ordinal"

        const val TABLE_PASSAGE_FILES = "passage_files"
        const val COL_PASSAGE_FILE_PATH = "relative_path"
        const val COL_PASSAGE_FILE_SIZE = "source_size_bytes"
        const val COL_PASSAGE_FILE_MODIFIED = "source_modified_ms"
        const val COL_PASSAGE_FILE_COUNT = "passage_count"

        const val TABLE_PASSAGES_FTS = "passages_fts"
        const val TABLE_INDEX_META = "index_meta"
        const val META_PASSAGE_SEARCH = "passage_search"
        const val PASSAGE_SEARCH_FTS5 = "fts5"
        const val PASSAGE_SEARCH_SCAN = "scan"
        const val PASSAGE_SEARCH_BUILDING = "building"

        /**
         * Passage rows. The FTS table is added in [ensurePassageFts] when the
         * bundled engine is available. A build without FTS5 keeps the rows and
         * records [PASSAGE_SEARCH_SCAN].
         */
        private fun createPassageStorage(db: SearchDb) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS $TABLE_PASSAGES (
                    $COL_PASSAGE_ID INTEGER PRIMARY KEY AUTOINCREMENT,
                    $COL_PASSAGE_PATH TEXT NOT NULL,
                    $COL_PASSAGE_FILE_NAME TEXT NOT NULL,
                    $COL_PASSAGE_PAGE INTEGER,
                    $COL_PASSAGE_SECTION TEXT,
                    $COL_PASSAGE_BODY TEXT NOT NULL,
                    $COL_PASSAGE_ORDINAL INTEGER NOT NULL
                )
                """.trimIndent(),
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS index_${TABLE_PASSAGES}_path ON $TABLE_PASSAGES ($COL_PASSAGE_PATH)",
            )
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS $TABLE_PASSAGE_FILES (
                    $COL_PASSAGE_FILE_PATH TEXT NOT NULL PRIMARY KEY,
                    $COL_PASSAGE_FILE_NAME TEXT NOT NULL,
                    $COL_PASSAGE_FILE_SIZE INTEGER NOT NULL,
                    $COL_PASSAGE_FILE_MODIFIED INTEGER NOT NULL,
                    $COL_PASSAGE_FILE_COUNT INTEGER NOT NULL
                )
                """.trimIndent(),
            )
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS $TABLE_INDEX_META (
                    key TEXT NOT NULL PRIMARY KEY,
                    value TEXT NOT NULL
                )
                """.trimIndent(),
            )
            db.execSQL(
                "INSERT OR IGNORE INTO $TABLE_INDEX_META (key, value) VALUES ('$META_PASSAGE_SEARCH', '$PASSAGE_SEARCH_SCAN')",
            )
        }

        /**
         * Builds [TABLE_PASSAGES_FTS] from the stored passage rows when the
         * bundled engine is available and the index is not already `fts5`.
         * An old phone database recorded `scan` because the platform module
         * was missing. That value is upgraded here. Passage rows are not deleted.
         * [PASSAGE_SEARCH_BUILDING] is committed before the rebuild so a
         * stopped build can resume.
         */
        private fun ensurePassageFts(db: SearchDb) {
            if (!tableExists(db, TABLE_INDEX_META) || !tableExists(db, TABLE_PASSAGES)) return
            if (!SearchSqlite.ftsAvailable()) {
                if (readMode(db) == PASSAGE_SEARCH_BUILDING) writeMode(db, PASSAGE_SEARCH_SCAN)
                return
            }
            val mode = readMode(db)
            val hasFts = tableExists(db, TABLE_PASSAGES_FTS)
            if (mode == PASSAGE_SEARCH_FTS5 && hasFts) return
            writeMode(db, PASSAGE_SEARCH_BUILDING)
            try {
                db.beginTransaction()
                try {
                    db.execSQL("DROP TABLE IF EXISTS $TABLE_PASSAGES_FTS")
                    db.execSQL(
                        """
                        CREATE VIRTUAL TABLE $TABLE_PASSAGES_FTS USING fts5(
                            file_name,
                            section_title,
                            body,
                            content='$TABLE_PASSAGES',
                            content_rowid='$COL_PASSAGE_ID'
                        )
                        """.trimIndent(),
                    )
                    db.execSQL("INSERT INTO $TABLE_PASSAGES_FTS($TABLE_PASSAGES_FTS) VALUES('rebuild')")
                    writeMode(db, PASSAGE_SEARCH_FTS5)
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
            } catch (error: SQLException) {
                if ("no such module: fts5" in error.message.orEmpty()) {
                    writeMode(db, PASSAGE_SEARCH_SCAN)
                } else {
                    throw error
                }
            }
        }

        private fun readMode(db: SearchDb): String? =
            db.rawQuery(
                "SELECT value FROM $TABLE_INDEX_META WHERE key = ?",
                arrayOf(META_PASSAGE_SEARCH),
            ).use { cursor ->
                if (!cursor.moveToFirst()) null else cursor.getString(0)
            }

        private fun writeMode(db: SearchDb, mode: String) {
            db.execSQL(
                "INSERT OR REPLACE INTO $TABLE_INDEX_META (key, value) VALUES (?, ?)",
                arrayOf(META_PASSAGE_SEARCH, mode),
            )
        }

        private fun tableExists(db: SearchDb, name: String): Boolean =
            db.rawQuery(
                "SELECT 1 FROM sqlite_master WHERE name = ? AND type = 'table'",
                arrayOf(name),
            ).use { it.moveToFirst() }

        const val COL_DOCUMENT_ID = "document_id"
        const val COL_RELATIVE_PATH = "relative_path"
        const val COL_DISPLAY_NAME = "display_name"
        const val COL_EXTENSION = "extension"
        const val COL_MIME_TYPE = "mime_type"
        const val COL_SIZE_BYTES = "size_bytes"
        const val COL_LAST_MODIFIED_MS = "last_modified_ms"
        const val COL_EXTRACTION_STATUS = "extraction_status"
        const val COL_SIDECAR_NAME = "sidecar_name"
        const val COL_EXTRACTED_SIZE_BYTES = "extracted_size_bytes"
        const val COL_EXTRACTED_AT_MS = "extracted_at_ms"
        const val COL_ERROR_MESSAGE = "error_message"
        const val COL_CONTENT_SHA256 = "content_sha256"
        const val COL_INDEX_COMPLETE = "index_complete"
        const val COL_INDEX_NOTE = "index_note"
        const val COL_ADDED_AT_MS = "added_at_ms"
        const val COL_EXTRACTION_VERSION = "extraction_version"
        const val COL_PASSAGE_INDEX_VERSION = "passage_index_version"
        const val COL_EMBEDDING_VERSION = "embedding_version"
        const val COL_LAST_SUCCESS_AT_MS = "last_success_at_ms"
        const val COL_LAST_ERROR = "last_error"
    }
}
