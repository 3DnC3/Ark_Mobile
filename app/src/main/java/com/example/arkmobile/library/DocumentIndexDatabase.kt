package com.example.arkmobile.library

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.io.File

/**
 * SQLite storage for stable identities and extraction state of library documents.
 * This index is intentionally independent of the download catalog.
 */
internal class DocumentIndexDatabase(
    context: Context,
    databaseFile: File = File(context.getExternalFilesDir(null), "library/databases/$DATABASE_NAME"),
) : SQLiteOpenHelper(
    context,
    databaseFile.absolutePath,
    null,
    DATABASE_VERSION,
) {
    override fun onCreate(db: SQLiteDatabase) {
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
                $COL_ERROR_MESSAGE TEXT
            )
            """.trimIndent(),
        )
        db.execSQL(
            "CREATE INDEX index_$TABLE_DOCUMENTS${COL_EXTRACTION_STATUS} ON $TABLE_DOCUMENTS ($COL_EXTRACTION_STATUS)",
        )
        createAnalysisTable(db)
        createPassageStorage(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        var version = oldVersion
        while (version < newVersion) {
            val migration = MIGRATIONS[version]
                ?: throw IllegalStateException("No document-index migration from version $version.")
            migration(db)
            version += 1
        }
    }

    override fun onDowngrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        throw IllegalStateException(
            "Document-index downgrade from version $oldVersion to $newVersion is not supported.",
        )
    }

    companion object {
        const val DATABASE_NAME = "document_index.db"
        const val DATABASE_VERSION = 6
        private val MIGRATIONS: Map<Int, (SQLiteDatabase) -> Unit> = mapOf(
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
        )

        private fun addColumnIfMissing(
            db: SQLiteDatabase,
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

        /** One analysis row per library file, keyed by its library-relative path. */
        private fun createAnalysisTable(db: SQLiteDatabase) {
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
                    $COL_ANALYSIS_SOURCE_MODIFIED INTEGER NOT NULL DEFAULT 0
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

        /**
         * Passage rows plus an FTS5 index when this SQLite build includes it.
         * A build without FTS5 keeps the rows and records [PASSAGE_SEARCH_SCAN].
         */
        private fun createPassageStorage(db: SQLiteDatabase) {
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
            val ftsReady = fts5Compiled(db) && runCatching {
                db.execSQL(
                    """
                    CREATE VIRTUAL TABLE IF NOT EXISTS $TABLE_PASSAGES_FTS USING fts5(
                        file_name,
                        section_title,
                        body,
                        content='$TABLE_PASSAGES',
                        content_rowid='$COL_PASSAGE_ID'
                    )
                    """.trimIndent(),
                )
            }.isSuccess
            val mode = if (ftsReady) PASSAGE_SEARCH_FTS5 else PASSAGE_SEARCH_SCAN
            db.execSQL(
                "INSERT OR REPLACE INTO $TABLE_INDEX_META (key, value) VALUES ('$META_PASSAGE_SEARCH', '$mode')",
            )
        }

        private fun fts5Compiled(db: SQLiteDatabase): Boolean {
            db.rawQuery("PRAGMA compile_options", null).use { cursor ->
                while (cursor.moveToNext()) {
                    if (cursor.getString(0).equals("ENABLE_FTS5", ignoreCase = true)) return true
                }
            }
            return false
        }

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
    }
}
