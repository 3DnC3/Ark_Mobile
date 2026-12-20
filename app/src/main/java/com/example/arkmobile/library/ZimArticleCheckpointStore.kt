package com.example.arkmobile.library

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import com.example.arkmobile.sqlite.SearchDb
import java.io.Closeable
import java.io.File

/**
 * Resume cursor for ZIM article indexing. One row per archive id, stored in
 * the document index. It is not a second passage store.
 */
internal class ZimArticleCheckpointStore(
    context: Context,
    libraryDir: File,
) : ZimCheckpointStore, Closeable {
    private val dbHelper = DocumentIndexDatabase(
        context.applicationContext,
        File(File(libraryDir, "databases"), DocumentIndexDatabase.DATABASE_NAME),
    )

    override fun findByPath(relativePath: String): ZimCheckpoint? {
        val path = relativePath.trim()
        if (path.isEmpty()) return null
        return queryOne("${DocumentIndexDatabase.COL_ZIM_PATH} = ?", arrayOf(path))
    }

    override fun findByArchive(archiveId: String): ZimCheckpoint? {
        val id = ZimArticlePlan.normalizeArchiveId(archiveId) ?: return null
        return queryOne("${DocumentIndexDatabase.COL_ZIM_ARCHIVE_ID} = ?", arrayOf(id))
    }

    override fun insertIfAbsent(row: ZimCheckpoint): Boolean {
        val values = valuesOf(row) ?: return false
        val id = dbHelper.writableDatabase.insertWithOnConflict(
            DocumentIndexDatabase.TABLE_ZIM_CHECKPOINTS,
            null,
            values,
            SearchDb.CONFLICT_IGNORE,
        )
        return id > 0L
    }

    override fun save(row: ZimCheckpoint) {
        val values = valuesOf(row) ?: return
        dbHelper.writableDatabase.insertWithOnConflict(
            DocumentIndexDatabase.TABLE_ZIM_CHECKPOINTS,
            null,
            values,
            SearchDb.CONFLICT_REPLACE,
        )
    }

    override fun compareAndSet(expectedLastPath: String?, row: ZimCheckpoint): Boolean {
        val values = valuesOf(row) ?: return false
        values.remove(DocumentIndexDatabase.COL_ZIM_ARCHIVE_ID)
        val (where, args) = if (expectedLastPath == null) {
            "${DocumentIndexDatabase.COL_ZIM_ARCHIVE_ID} = ? AND " +
                "${DocumentIndexDatabase.COL_ZIM_LAST_PATH} IS NULL" to arrayOf(row.archiveId)
        } else {
            "${DocumentIndexDatabase.COL_ZIM_ARCHIVE_ID} = ? AND " +
                "${DocumentIndexDatabase.COL_ZIM_LAST_PATH} = ?" to arrayOf(row.archiveId, expectedLastPath)
        }
        val updated = dbHelper.writableDatabase.update(
            DocumentIndexDatabase.TABLE_ZIM_CHECKPOINTS,
            values,
            where,
            args,
        )
        return updated == 1
    }

    override fun delete(archiveId: String) {
        val id = ZimArticlePlan.normalizeArchiveId(archiveId) ?: return
        dbHelper.writableDatabase.delete(
            DocumentIndexDatabase.TABLE_ZIM_CHECKPOINTS,
            "${DocumentIndexDatabase.COL_ZIM_ARCHIVE_ID} = ?",
            arrayOf(id),
        )
    }

    override fun listRows(): List<ZimCheckpoint> {
        val rows = mutableListOf<ZimCheckpoint>()
        dbHelper.readableDatabase.rawQuery(
            "$SELECT ORDER BY ${DocumentIndexDatabase.COL_ZIM_PATH}",
            emptyArray(),
        ).use { cursor ->
            while (cursor.moveToNext()) readRow(cursor)?.let { rows += it }
        }
        return rows
    }

    override fun close() {
        dbHelper.close()
    }

    private fun queryOne(where: String, args: Array<String>): ZimCheckpoint? {
        dbHelper.readableDatabase.rawQuery(
            "$SELECT WHERE $where",
            args,
        ).use { cursor ->
            if (!cursor.moveToFirst()) return null
            return readRow(cursor)
        }
    }

    private fun valuesOf(row: ZimCheckpoint): ContentValues? {
        val id = ZimArticlePlan.normalizeArchiveId(row.archiveId) ?: return null
        if (row.relativePath.isBlank() || row.contentSha256.isBlank()) return null
        return ContentValues().apply {
            put(DocumentIndexDatabase.COL_ZIM_ARCHIVE_ID, id)
            put(DocumentIndexDatabase.COL_ZIM_PATH, row.relativePath)
            put(DocumentIndexDatabase.COL_ZIM_HASH, row.contentSha256)
            put(DocumentIndexDatabase.COL_ZIM_PHASE, row.phase.name)
            if (row.lastArticlePath == null) {
                putNull(DocumentIndexDatabase.COL_ZIM_LAST_PATH)
            } else {
                put(DocumentIndexDatabase.COL_ZIM_LAST_PATH, row.lastArticlePath)
            }
            put(DocumentIndexDatabase.COL_ZIM_ARTICLES, row.articlesProcessed)
            put(DocumentIndexDatabase.COL_ZIM_FAILURES, row.failureCount)
            put(DocumentIndexDatabase.COL_ZIM_PASSAGES, row.passagesGenerated)
            put(DocumentIndexDatabase.COL_ZIM_EMBEDDING_VERSION, row.embeddingVersion)
            put(DocumentIndexDatabase.COL_ZIM_EMBEDDING_PENDING, if (row.embeddingPending) 1 else 0)
            put(DocumentIndexDatabase.COL_ZIM_SIZE, row.sourceSizeBytes)
            put(DocumentIndexDatabase.COL_ZIM_MODIFIED, row.sourceModifiedMs)
            if (row.language == null) putNull(DocumentIndexDatabase.COL_ZIM_LANGUAGE) else {
                put(DocumentIndexDatabase.COL_ZIM_LANGUAGE, row.language)
            }
            if (row.indexNote == null) putNull(DocumentIndexDatabase.COL_ZIM_NOTE) else {
                put(DocumentIndexDatabase.COL_ZIM_NOTE, row.indexNote)
            }
            put(DocumentIndexDatabase.COL_ZIM_UPDATED, row.updatedAtMs)
        }
    }

    private fun readRow(cursor: Cursor): ZimCheckpoint? {
        val phase = when (cursor.getString(3)) {
            ZimArticlePlan.Phase.COMPLETE.name -> ZimArticlePlan.Phase.COMPLETE
            ZimArticlePlan.Phase.FAILED.name -> ZimArticlePlan.Phase.FAILED
            else -> ZimArticlePlan.Phase.INDEXING
        }
        return ZimCheckpoint(
            archiveId = cursor.getString(0) ?: return null,
            relativePath = cursor.getString(1) ?: return null,
            contentSha256 = cursor.getString(2) ?: return null,
            phase = phase,
            lastArticlePath = if (cursor.isNull(4)) null else cursor.getString(4),
            articlesProcessed = cursor.getInt(5),
            failureCount = cursor.getInt(6),
            passagesGenerated = cursor.getInt(7),
            embeddingVersion = cursor.getInt(8),
            embeddingPending = cursor.getInt(9) != 0,
            sourceSizeBytes = cursor.getLong(10),
            sourceModifiedMs = cursor.getLong(11),
            language = if (cursor.isNull(12)) null else cursor.getString(12),
            indexNote = if (cursor.isNull(13)) null else cursor.getString(13),
            updatedAtMs = cursor.getLong(14),
        )
    }

    private companion object {
        private val SELECT =
            "SELECT ${DocumentIndexDatabase.COL_ZIM_ARCHIVE_ID}, ${DocumentIndexDatabase.COL_ZIM_PATH}, " +
                "${DocumentIndexDatabase.COL_ZIM_HASH}, ${DocumentIndexDatabase.COL_ZIM_PHASE}, " +
                "${DocumentIndexDatabase.COL_ZIM_LAST_PATH}, ${DocumentIndexDatabase.COL_ZIM_ARTICLES}, " +
                "${DocumentIndexDatabase.COL_ZIM_FAILURES}, ${DocumentIndexDatabase.COL_ZIM_PASSAGES}, " +
                "${DocumentIndexDatabase.COL_ZIM_EMBEDDING_VERSION}, ${DocumentIndexDatabase.COL_ZIM_EMBEDDING_PENDING}, " +
                "${DocumentIndexDatabase.COL_ZIM_SIZE}, ${DocumentIndexDatabase.COL_ZIM_MODIFIED}, " +
                "${DocumentIndexDatabase.COL_ZIM_LANGUAGE}, ${DocumentIndexDatabase.COL_ZIM_NOTE}, " +
                "${DocumentIndexDatabase.COL_ZIM_UPDATED} " +
                "FROM ${DocumentIndexDatabase.TABLE_ZIM_CHECKPOINTS}"
    }
}
