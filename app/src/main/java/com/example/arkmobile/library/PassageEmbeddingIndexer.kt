package com.example.arkmobile.library

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import com.example.arkmobile.pack.OnnxPassageEmbedder
import com.example.arkmobile.pack.PassageEmbedder
import com.example.arkmobile.sqlite.SearchDb
import timber.log.Timber
import java.io.Closeable
import java.io.File

/**
 * Writes passage vectors for one document or one finished ZIM archive.
 *
 * The chat model is not loaded. The embedding model is opened only for a
 * batch that still has passages, and it is closed before this call returns.
 * A passage that already has a vector for the current model is not embedded
 * again. A crash leaves those vectors in place, so the next batch continues
 * with the passages that are still missing.
 */
internal object PassageEmbeddingIndexer {

    fun embedBatch(
        catalog: EmbeddingCatalog,
        embedder: PassageEmbedder,
        scope: String,
        limit: Int,
        nowMillis: Long,
        shouldContinue: () -> Boolean = { true },
    ): EmbeddingBatch {
        if (limit <= 0) return EmbeddingBatch(IndexJob.PAUSED, 0, 0, catalog.unfinished(scope))
        if (!embedder.isInstalled()) {
            return EmbeddingBatch(IndexJob.SKIP, 0, 0, catalog.unfinished(scope))
        }
        val waiting = catalog.next(scope, limit)
        var embedded = 0
        var failed = 0
        var paused = false
        for (passage in waiting) {
            // Power or thermal pressure can change during a long batch. Stop
            // between passages; stored vectors stay, so the next batch
            // continues with the passages that are still missing.
            if (!shouldContinue()) {
                paused = true
                break
            }
            val vector = PassageEmbeddingPlan.accept(embedder.embedPassage(passage.text))
            if (vector == null) {
                failed += 1
                catalog.fail(
                    passage.passageId,
                    passage.relativePath,
                    passage.attempts + 1,
                    "The embedding model returned no vector.",
                    nowMillis,
                )
            } else {
                embedded += 1
                catalog.store(
                    passage.passageId,
                    passage.relativePath,
                    vector,
                    PassageEmbeddingPlan.bucket(vector),
                    nowMillis,
                )
            }
        }
        val remaining = catalog.unfinished(scope)
        val job = when {
            paused -> IndexJob.PAUSED
            remaining == 0 -> IndexJob.NONE
            embedded > 0 -> IndexJob.CONTINUE
            else -> IndexJob.KEYWORD
        }
        return EmbeddingBatch(job, embedded, failed, remaining)
    }

    /**
     * One batch for a library-relative document, or for a ZIM whose articles
     * are already indexed. Returns [IndexJob.NONE] when that source's vectors
     * are current.
     */
    fun embedLibrarySource(
        context: Context,
        libraryDir: File,
        relativePath: String,
        charging: Boolean,
        passageLimit: Int = PassageEmbeddingPlan.batchLimit(charging),
    ): IndexJob {
        if (!com.example.arkmobile.ai.resource.PowerResourceManager
                .decision(context.applicationContext).backgroundIndexingAllowed
        ) {
            return IndexJob.PAUSED
        }
        val catalog = SqliteEmbeddingCatalog(context.applicationContext, libraryDir)
        val embedder = OnnxPassageEmbedder(context.applicationContext)
        try {
            if (catalog.hasForeignModel()) catalog.rebuild()
            val zim = relativePath.substringAfterLast('.').equals("zim", ignoreCase = true)
            val scope = if (zim) {
                if (!catalog.archivePending(relativePath)) return IndexJob.NONE
                val archiveId = catalog.archiveId(relativePath) ?: return IndexJob.SKIP
                ZimArticlePlan.passagePrefix(archiveId) ?: return IndexJob.SKIP
            } else {
                if (!catalog.documentReady(relativePath)) return IndexJob.NONE
                relativePath
            }
            val batch = embedBatch(
                catalog,
                embedder,
                scope,
                passageLimit,
                System.currentTimeMillis(),
            ) {
                com.example.arkmobile.ai.resource.PowerResourceManager
                    .decision(context.applicationContext).backgroundIndexingAllowed
            }
            if (batch.job == IndexJob.NONE) {
                val now = System.currentTimeMillis()
                if (zim) {
                    catalog.markArchive(relativePath, KnowledgeInventory.EMBEDDING_VERSION, pending = false, now)
                } else {
                    catalog.markDocument(relativePath, KnowledgeInventory.EMBEDDING_VERSION)
                }
            }
            return batch.job
        } catch (error: Exception) {
            Timber.w(error, "passage embedding failed for %s", relativePath)
            throw error
        } finally {
            embedder.close()
            catalog.close()
        }
    }
}

internal interface EmbeddingCatalog {
    fun next(scope: String, limit: Int): List<EmbeddingPassage>
    fun store(passageId: Long, relativePath: String, vector: FloatArray, bucket: Int, nowMillis: Long)
    fun fail(passageId: Long, relativePath: String, attempts: Int, message: String, nowMillis: Long)
    fun unfinished(scope: String): Int
}

private class SqliteEmbeddingCatalog(
    context: Context,
    libraryDir: File,
) : EmbeddingCatalog, Closeable {
    private val dbHelper = DocumentIndexDatabase(
        context.applicationContext,
        File(File(libraryDir, "databases"), DocumentIndexDatabase.DATABASE_NAME),
    )

    fun hasForeignModel(): Boolean {
        return dbHelper.readableDatabase.rawQuery(
            "SELECT 1 FROM ${DocumentIndexDatabase.TABLE_PASSAGE_EMBEDDINGS} " +
                "WHERE ${DocumentIndexDatabase.COL_EMBEDDING_MODEL} != ? " +
                "OR ${DocumentIndexDatabase.COL_EMBEDDING_MODEL_VERSION} != ? " +
                "OR ${DocumentIndexDatabase.COL_EMBEDDING_DIMENSION} != ? LIMIT 1",
            arrayOf(
                PassageEmbeddingPlan.MODEL_NAME,
                PassageEmbeddingPlan.MODEL_VERSION,
                PassageEmbeddingPlan.DIMENSION.toString(),
            ),
        ).use { cursor -> cursor.moveToFirst() }
    }

    fun rebuild() {
        val db = dbHelper.writableDatabase
        db.beginTransaction()
        try {
            db.delete(DocumentIndexDatabase.TABLE_PASSAGE_EMBEDDINGS, null, null)
            db.delete(DocumentIndexDatabase.TABLE_EMBEDDING_ATTEMPTS, null, null)
            val reset = ContentValues().apply {
                put(DocumentIndexDatabase.COL_EMBEDDING_VERSION, 0)
            }
            db.update(DocumentIndexDatabase.TABLE_DOCUMENTS, reset, null, null)
            db.execSQL(
                "UPDATE ${DocumentIndexDatabase.TABLE_ZIM_CHECKPOINTS} " +
                    "SET ${DocumentIndexDatabase.COL_ZIM_EMBEDDING_VERSION} = 0, " +
                    "${DocumentIndexDatabase.COL_ZIM_EMBEDDING_PENDING} = " +
                    "CASE WHEN ${DocumentIndexDatabase.COL_ZIM_PHASE} = ? THEN 1 ELSE 0 END",
                arrayOf(ZimArticlePlan.Phase.COMPLETE.name),
            )
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun archivePending(relativePath: String): Boolean {
        val row = checkpoint(relativePath) ?: return false
        return row.phase == ZimArticlePlan.Phase.COMPLETE &&
            row.embeddingPending &&
            row.embeddingVersion < KnowledgeInventory.EMBEDDING_VERSION
    }

    fun archiveId(relativePath: String): String? = checkpoint(relativePath)?.archiveId

    fun documentReady(relativePath: String): Boolean {
        val db = dbHelper.readableDatabase
        var sizeBytes = 0L
        var lastModifiedMs = 0L
        var flagsMatch = false
        db.query(
            DocumentIndexDatabase.TABLE_DOCUMENTS,
            arrayOf(
                DocumentIndexDatabase.COL_INDEX_COMPLETE,
                DocumentIndexDatabase.COL_EXTRACTION_VERSION,
                DocumentIndexDatabase.COL_PASSAGE_INDEX_VERSION,
                DocumentIndexDatabase.COL_EMBEDDING_VERSION,
                DocumentIndexDatabase.COL_EXTRACTION_STATUS,
                DocumentIndexDatabase.COL_SIZE_BYTES,
                DocumentIndexDatabase.COL_LAST_MODIFIED_MS,
            ),
            "${DocumentIndexDatabase.COL_RELATIVE_PATH} = ?",
            arrayOf(relativePath),
            null,
            null,
            null,
            "1",
        ).use { cursor ->
            if (!cursor.moveToFirst()) return false
            val complete = cursor.getInt(0) == 1
            val extraction = cursor.getInt(1)
            val passages = cursor.getInt(2)
            val embedded = cursor.getInt(3)
            val status = cursor.getString(4)
            sizeBytes = cursor.getLong(5)
            lastModifiedMs = cursor.getLong(6)
            flagsMatch = complete &&
                status == DocumentExtractionStatus.READY.name &&
                extraction == KnowledgeInventory.EXTRACTION_VERSION &&
                passages == KnowledgeInventory.PASSAGE_INDEX_VERSION &&
                embedded < KnowledgeInventory.EMBEDDING_VERSION
        }
        return flagsMatch &&
            PassageIndexRepository.hasCurrentPassages(
                db,
                relativePath,
                sizeBytes,
                lastModifiedMs,
            )
    }

    fun markDocument(relativePath: String, version: Int) {
        val values = ContentValues().apply {
            put(DocumentIndexDatabase.COL_EMBEDDING_VERSION, version)
        }
        dbHelper.writableDatabase.update(
            DocumentIndexDatabase.TABLE_DOCUMENTS,
            values,
            "${DocumentIndexDatabase.COL_RELATIVE_PATH} = ? AND ${DocumentIndexDatabase.COL_INDEX_COMPLETE} = 1",
            arrayOf(relativePath),
        )
    }

    fun markArchive(relativePath: String, version: Int, pending: Boolean, nowMillis: Long) {
        val values = ContentValues().apply {
            put(DocumentIndexDatabase.COL_ZIM_EMBEDDING_VERSION, version)
            put(DocumentIndexDatabase.COL_ZIM_EMBEDDING_PENDING, if (pending) 1 else 0)
            put(DocumentIndexDatabase.COL_ZIM_UPDATED, nowMillis)
        }
        dbHelper.writableDatabase.update(
            DocumentIndexDatabase.TABLE_ZIM_CHECKPOINTS,
            values,
            "${DocumentIndexDatabase.COL_ZIM_PATH} = ? AND ${DocumentIndexDatabase.COL_ZIM_PHASE} = ?",
            arrayOf(relativePath, ZimArticlePlan.Phase.COMPLETE.name),
        )
    }

    override fun next(scope: String, limit: Int): List<EmbeddingPassage> {
        if (limit <= 0) return emptyList()
        val (operator, argument) = scopeArgument(scope)
        val rows = ArrayList<EmbeddingPassage>()
        dbHelper.readableDatabase.rawQuery(
            """
            SELECT p.${DocumentIndexDatabase.COL_PASSAGE_ID},
                   p.${DocumentIndexDatabase.COL_PASSAGE_PATH},
                   p.${DocumentIndexDatabase.COL_PASSAGE_SECTION},
                   p.${DocumentIndexDatabase.COL_PASSAGE_BODY},
                   IFNULL(a.${DocumentIndexDatabase.COL_ATTEMPT_COUNT}, 0)
            FROM ${DocumentIndexDatabase.TABLE_PASSAGES} p
            LEFT JOIN ${DocumentIndexDatabase.TABLE_PASSAGE_EMBEDDINGS} e
              ON e.${DocumentIndexDatabase.COL_EMBEDDING_PASSAGE_ID} = p.${DocumentIndexDatabase.COL_PASSAGE_ID}
             AND e.${DocumentIndexDatabase.COL_EMBEDDING_MODEL} = ?
             AND e.${DocumentIndexDatabase.COL_EMBEDDING_MODEL_VERSION} = ?
             AND e.${DocumentIndexDatabase.COL_EMBEDDING_DIMENSION} = ?
            LEFT JOIN ${DocumentIndexDatabase.TABLE_EMBEDDING_ATTEMPTS} a
              ON a.${DocumentIndexDatabase.COL_ATTEMPT_PASSAGE_ID} = p.${DocumentIndexDatabase.COL_PASSAGE_ID}
            WHERE p.${DocumentIndexDatabase.COL_PASSAGE_PATH} $operator ?
              AND e.${DocumentIndexDatabase.COL_EMBEDDING_PASSAGE_ID} IS NULL
              AND IFNULL(a.${DocumentIndexDatabase.COL_ATTEMPT_COUNT}, 0) < ?
            ORDER BY p.${DocumentIndexDatabase.COL_PASSAGE_PATH}, p.${DocumentIndexDatabase.COL_PASSAGE_ORDINAL}
            LIMIT ?
            """.trimIndent(),
            arrayOf(
                PassageEmbeddingPlan.MODEL_NAME,
                PassageEmbeddingPlan.MODEL_VERSION,
                PassageEmbeddingPlan.DIMENSION.toString(),
                argument,
                PassageEmbeddingPlan.MAX_ATTEMPTS.toString(),
                limit.toString(),
            ),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val section = if (cursor.isNull(2)) null else cursor.getString(2)
                rows += EmbeddingPassage(
                    passageId = cursor.getLong(0),
                    relativePath = cursor.getString(1),
                    text = PassageEmbeddingPlan.passageText(section, cursor.getString(3).orEmpty()),
                    attempts = cursor.getInt(4),
                )
            }
        }
        return rows
    }

    override fun store(
        passageId: Long,
        relativePath: String,
        vector: FloatArray,
        bucket: Int,
        nowMillis: Long,
    ) {
        val values = ContentValues().apply {
            put(DocumentIndexDatabase.COL_EMBEDDING_PASSAGE_ID, passageId)
            put(DocumentIndexDatabase.COL_EMBEDDING_PATH, relativePath)
            put(DocumentIndexDatabase.COL_EMBEDDING_MODEL, PassageEmbeddingPlan.MODEL_NAME)
            put(DocumentIndexDatabase.COL_EMBEDDING_MODEL_VERSION, PassageEmbeddingPlan.MODEL_VERSION)
            put(DocumentIndexDatabase.COL_EMBEDDING_DIMENSION, PassageEmbeddingPlan.DIMENSION)
            put(DocumentIndexDatabase.COL_EMBEDDING_VECTOR, PassageEmbeddingPlan.pack(vector))
            put(DocumentIndexDatabase.COL_EMBEDDING_BUCKET, bucket)
            put(DocumentIndexDatabase.COL_EMBEDDING_UPDATED, nowMillis)
        }
        val db = dbHelper.writableDatabase
        db.beginTransaction()
        try {
            db.insertWithOnConflict(
                DocumentIndexDatabase.TABLE_PASSAGE_EMBEDDINGS,
                null,
                values,
                SearchDb.CONFLICT_REPLACE,
            )
            db.delete(
                DocumentIndexDatabase.TABLE_EMBEDDING_ATTEMPTS,
                "${DocumentIndexDatabase.COL_ATTEMPT_PASSAGE_ID} = ?",
                arrayOf(passageId.toString()),
            )
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    override fun fail(
        passageId: Long,
        relativePath: String,
        attempts: Int,
        message: String,
        nowMillis: Long,
    ) {
        val values = ContentValues().apply {
            put(DocumentIndexDatabase.COL_ATTEMPT_PASSAGE_ID, passageId)
            put(DocumentIndexDatabase.COL_ATTEMPT_PATH, relativePath)
            put(DocumentIndexDatabase.COL_ATTEMPT_COUNT, attempts)
            put(DocumentIndexDatabase.COL_ATTEMPT_ERROR, KnowledgeInventory.storedError(message))
            put(DocumentIndexDatabase.COL_ATTEMPT_UPDATED, nowMillis)
        }
        dbHelper.writableDatabase.insertWithOnConflict(
            DocumentIndexDatabase.TABLE_EMBEDDING_ATTEMPTS,
            null,
            values,
            SearchDb.CONFLICT_REPLACE,
        )
    }

    override fun unfinished(scope: String): Int {
        val (operator, argument) = scopeArgument(scope)
        return dbHelper.readableDatabase.rawQuery(
            """
            SELECT COUNT(*)
            FROM ${DocumentIndexDatabase.TABLE_PASSAGES} p
            LEFT JOIN ${DocumentIndexDatabase.TABLE_PASSAGE_EMBEDDINGS} e
              ON e.${DocumentIndexDatabase.COL_EMBEDDING_PASSAGE_ID} = p.${DocumentIndexDatabase.COL_PASSAGE_ID}
             AND e.${DocumentIndexDatabase.COL_EMBEDDING_MODEL} = ?
             AND e.${DocumentIndexDatabase.COL_EMBEDDING_MODEL_VERSION} = ?
             AND e.${DocumentIndexDatabase.COL_EMBEDDING_DIMENSION} = ?
            LEFT JOIN ${DocumentIndexDatabase.TABLE_EMBEDDING_ATTEMPTS} a
              ON a.${DocumentIndexDatabase.COL_ATTEMPT_PASSAGE_ID} = p.${DocumentIndexDatabase.COL_PASSAGE_ID}
            WHERE p.${DocumentIndexDatabase.COL_PASSAGE_PATH} $operator ?
              AND e.${DocumentIndexDatabase.COL_EMBEDDING_PASSAGE_ID} IS NULL
              AND IFNULL(a.${DocumentIndexDatabase.COL_ATTEMPT_COUNT}, 0) < ?
            """.trimIndent(),
            arrayOf(
                PassageEmbeddingPlan.MODEL_NAME,
                PassageEmbeddingPlan.MODEL_VERSION,
                PassageEmbeddingPlan.DIMENSION.toString(),
                argument,
                PassageEmbeddingPlan.MAX_ATTEMPTS.toString(),
            ),
        ).use { cursor -> if (cursor.moveToFirst()) cursor.getInt(0) else 0 }
    }

    override fun close() {
        dbHelper.close()
    }

    private fun checkpoint(relativePath: String): ZimCheckpoint? {
        dbHelper.readableDatabase.query(
            DocumentIndexDatabase.TABLE_ZIM_CHECKPOINTS,
            arrayOf(
                DocumentIndexDatabase.COL_ZIM_ARCHIVE_ID,
                DocumentIndexDatabase.COL_ZIM_PATH,
                DocumentIndexDatabase.COL_ZIM_HASH,
                DocumentIndexDatabase.COL_ZIM_PHASE,
                DocumentIndexDatabase.COL_ZIM_LAST_PATH,
                DocumentIndexDatabase.COL_ZIM_ARTICLES,
                DocumentIndexDatabase.COL_ZIM_FAILURES,
                DocumentIndexDatabase.COL_ZIM_PASSAGES,
                DocumentIndexDatabase.COL_ZIM_EMBEDDING_VERSION,
                DocumentIndexDatabase.COL_ZIM_EMBEDDING_PENDING,
                DocumentIndexDatabase.COL_ZIM_SIZE,
                DocumentIndexDatabase.COL_ZIM_MODIFIED,
                DocumentIndexDatabase.COL_ZIM_LANGUAGE,
                DocumentIndexDatabase.COL_ZIM_NOTE,
                DocumentIndexDatabase.COL_ZIM_UPDATED,
            ),
            "${DocumentIndexDatabase.COL_ZIM_PATH} = ?",
            arrayOf(relativePath),
            null,
            null,
            null,
            "1",
        ).use { cursor ->
            if (!cursor.moveToFirst()) return null
            return readCheckpoint(cursor)
        }
    }

    private fun readCheckpoint(cursor: Cursor): ZimCheckpoint? {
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

    private fun scopeArgument(scope: String): Pair<String, String> =
        if (PassageEmbeddingPlan.isPrefix(scope)) "LIKE" to scope + "%" else "=" to scope
}
