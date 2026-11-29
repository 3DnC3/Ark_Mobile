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
        const val DATABASE_VERSION = 1
        private val MIGRATIONS: Map<Int, (SQLiteDatabase) -> Unit> = emptyMap()
        const val TABLE_DOCUMENTS = "documents"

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
