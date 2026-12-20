package com.example.arkmobile.library

import android.content.ContentValues
import android.content.Context
import com.example.arkmobile.sqlite.SearchDb
import java.io.Closeable
import java.io.File
import kotlin.math.min

/** Persisted content analysis for one library file. */
data class StoredAnalysis(
    val relativePath: String,
    val categoryId: String,
    val detectedCategoryId: String?,
    val confidence: Double,
    val contentType: String,
    val topics: List<String>,
    val summary: String,
    val wordCount: Int,
    val analyzedAtMs: Long,
    val interactionCount: Int = 0,
    val lastRetrievedAtMs: Long = 0L,
    val searchTerms: List<String> = emptyList(),
    val sourceSizeBytes: Long = 0L,
    val sourceModifiedMs: Long = 0L,
    /** True when this row was built from the extracted sidecar, not a short preview. */
    val fullAnalysisDone: Boolean = false,
    /** True when passage rows for this path were written successfully. */
    val passagesIndexed: Boolean = false,
)

data class ScoredAnalysisFile(
    val analysis: StoredAnalysis,
    val score: Double,
)

/** True when this row was saved for the file's current size and time. */
internal fun StoredAnalysis.matchesFile(file: File): Boolean =
    sourceModifiedMs != 0L &&
        sourceSizeBytes == file.length() &&
        sourceModifiedMs == file.lastModified()

/**
 * Stores the offline content profile of library files so the library list,
 * search, and the local AI can use a file's subject without re-reading it.
 *
 * Rows are keyed by library-relative path and follow a file when it is
 * moved between category folders.
 */
internal class LibraryAnalysisRepository(
    context: Context,
    private val libraryDir: File = File(context.getExternalFilesDir(null), "library"),
) : Closeable {
    private val dbHelper = DocumentIndexDatabase(
        context.applicationContext,
        File(File(libraryDir, "databases"), DocumentIndexDatabase.DATABASE_NAME),
    )

    @Synchronized
    fun save(
        relativePath: String,
        profile: LibraryContentProfile,
        sourceSizeBytes: Long = 0L,
        sourceModifiedMs: Long = 0L,
        fullAnalysisDone: Boolean = false,
    ): StoredAnalysis {
        val path = DocumentIndexRules.normalizeRelativePath(relativePath)
        val analyzedAt = System.currentTimeMillis()
        val existing = find(path)
        val interactionCount = existing?.interactionCount ?: 0
        val lastRetrievedAt = existing?.lastRetrievedAtMs ?: 0L
        val passagesIndexed = existing?.passagesIndexed ?: false

        val values = ContentValues().apply {
            put(DocumentIndexDatabase.COL_ANALYSIS_PATH, path)
            put(DocumentIndexDatabase.COL_ANALYSIS_CATEGORY, profile.categoryId)
            put(
                DocumentIndexDatabase.COL_ANALYSIS_DETECTED,
                profile.detectedCategoryId,
            )
            put(DocumentIndexDatabase.COL_ANALYSIS_CONFIDENCE, profile.confidence)
            put(DocumentIndexDatabase.COL_ANALYSIS_CONTENT_TYPE, profile.contentType)
            put(
                DocumentIndexDatabase.COL_ANALYSIS_TOPICS,
                profile.topics.joinToString(TOPIC_SEPARATOR),
            )
            put(DocumentIndexDatabase.COL_ANALYSIS_SUMMARY, profile.summary)
            put(DocumentIndexDatabase.COL_ANALYSIS_WORDS, profile.wordCount)
            put(DocumentIndexDatabase.COL_ANALYSIS_AT_MS, analyzedAt)
            put(DocumentIndexDatabase.COL_ANALYSIS_INTERACTION_COUNT, interactionCount)
            put(DocumentIndexDatabase.COL_ANALYSIS_LAST_RETRIEVED_AT_MS, lastRetrievedAt)
            put(
                DocumentIndexDatabase.COL_ANALYSIS_SEARCH_TERMS,
                profile.searchTerms.joinToString(TOPIC_SEPARATOR),
            )
            put(DocumentIndexDatabase.COL_ANALYSIS_SOURCE_SIZE, sourceSizeBytes)
            put(DocumentIndexDatabase.COL_ANALYSIS_SOURCE_MODIFIED, sourceModifiedMs)
            put(DocumentIndexDatabase.COL_ANALYSIS_FULL, if (fullAnalysisDone) 1 else 0)
            put(DocumentIndexDatabase.COL_ANALYSIS_PASSAGES, if (passagesIndexed) 1 else 0)
        }
        dbHelper.writableDatabase.insertWithOnConflict(
            DocumentIndexDatabase.TABLE_FILE_ANALYSIS,
            null,
            values,
            SearchDb.CONFLICT_REPLACE,
        )
        return StoredAnalysis(
            relativePath = path,
            categoryId = profile.categoryId,
            detectedCategoryId = profile.detectedCategoryId,
            confidence = profile.confidence,
            contentType = profile.contentType,
            topics = profile.topics,
            summary = profile.summary,
            wordCount = profile.wordCount,
            analyzedAtMs = analyzedAt,
            interactionCount = interactionCount,
            lastRetrievedAtMs = lastRetrievedAt,
            searchTerms = profile.searchTerms,
            sourceSizeBytes = sourceSizeBytes,
            sourceModifiedMs = sourceModifiedMs,
            fullAnalysisDone = fullAnalysisDone,
            passagesIndexed = passagesIndexed,
        )
    }

    /** Drops the saved search words so the next scan reads the file again. */
    @Synchronized
    fun invalidate(relativePath: String): Boolean {
        val path = runCatching { DocumentIndexRules.normalizeRelativePath(relativePath) }
            .getOrNull() ?: return false
        val values = ContentValues().apply {
            put(DocumentIndexDatabase.COL_ANALYSIS_SEARCH_TERMS, "")
            put(DocumentIndexDatabase.COL_ANALYSIS_FULL, 0)
            put(DocumentIndexDatabase.COL_ANALYSIS_PASSAGES, 0)
        }
        return dbHelper.writableDatabase.update(
            DocumentIndexDatabase.TABLE_FILE_ANALYSIS,
            values,
            "${DocumentIndexDatabase.COL_ANALYSIS_PATH} = ?",
            arrayOf(path),
        ) > 0
    }

    /** Records that passage rows for this path were written. A missing row is left for the next scan. */
    @Synchronized
    fun markPassagesIndexed(relativePath: String): Boolean {
        val path = runCatching { DocumentIndexRules.normalizeRelativePath(relativePath) }
            .getOrNull() ?: return false
        val values = ContentValues().apply {
            put(DocumentIndexDatabase.COL_ANALYSIS_PASSAGES, 1)
        }
        return dbHelper.writableDatabase.update(
            DocumentIndexDatabase.TABLE_FILE_ANALYSIS,
            values,
            "${DocumentIndexDatabase.COL_ANALYSIS_PATH} = ? AND " +
                "${DocumentIndexDatabase.COL_ANALYSIS_PASSAGES} = 0",
            arrayOf(path),
        ) > 0
    }

    @Synchronized
    fun find(relativePath: String): StoredAnalysis? {
        val path = runCatching { DocumentIndexRules.normalizeRelativePath(relativePath) }
            .getOrNull() ?: return null
        dbHelper.readableDatabase.query(
            DocumentIndexDatabase.TABLE_FILE_ANALYSIS,
            null,
            "${DocumentIndexDatabase.COL_ANALYSIS_PATH} = ?",
            arrayOf(path),
            null,
            null,
            null,
            "1",
        ).use { cursor ->
            return if (cursor.moveToFirst()) parse(cursor) else null
        }
    }

    @Synchronized
    fun all(): List<StoredAnalysis> {
        dbHelper.readableDatabase.query(
            DocumentIndexDatabase.TABLE_FILE_ANALYSIS,
            null,
            null,
            null,
            null,
            null,
            "${DocumentIndexDatabase.COL_ANALYSIS_AT_MS} DESC",
        ).use { cursor ->
            val rows = ArrayList<StoredAnalysis>(cursor.count)
            while (cursor.moveToNext()) rows += parse(cursor)
            return rows
        }
    }

    /**
     * Searches the pre-built file analysis database using the query terms.
     * Evaluates topics, the saved search words, summary, category, content type, and filename.
     * Applies confidence multiplier and interaction score boost.
     */
    @Synchronized
    fun searchAnalysis(queryTerms: List<String>): List<ScoredAnalysisFile> {
        if (queryTerms.isEmpty()) return emptyList()
        val allFiles = all()
        if (allFiles.isEmpty()) return emptyList()
        val termsLower = queryTerms.map { it.lowercase() }

        val scored = ArrayList<ScoredAnalysisFile>()
        for (item in allFiles) {
            val topicsLower = item.topics.map { it.lowercase() }
            val searchTermsLower = item.searchTerms.map { it.lowercase() }
            val summaryLower = item.summary.lowercase()
            val categoryLower = item.categoryId.lowercase()
            val contentTypeLower = item.contentType.lowercase()
            val fileNameLower = item.relativePath.substringAfterLast('/').lowercase()

            var matchScore = 0.0
            for (term in termsLower) {
                var termMatch = 0.0
                if (topicsLower.any { it.contains(term) }) termMatch += 3.0
                if (searchTermsLower.any { it == term || (term.length >= 5 && it.startsWith(term)) }) {
                    termMatch += 1.5
                }
                if (summaryLower.contains(term)) termMatch += 2.0
                if (categoryLower.contains(term)) termMatch += 2.0
                if (fileNameLower.contains(term)) termMatch += 2.5
                if (contentTypeLower.contains(term)) termMatch += 1.0
                matchScore += termMatch
            }

            if (matchScore > 0.0) {
                val confidenceMult = item.confidence.coerceIn(0.5, 1.0)
                val interactionBoost = 1.0 + (0.15 * min(10, item.interactionCount))
                val finalScore = matchScore * confidenceMult * interactionBoost
                scored.add(ScoredAnalysisFile(item, finalScore))
            }
        }
        return scored.sortedByDescending { it.score }
    }

    /**
     * Increments the interaction count and updates last_retrieved_at_ms for
     * the given relative paths when the AI model uses content from these files.
     */
    @Synchronized
    fun recordInteractions(relativePaths: List<String>) {
        if (relativePaths.isEmpty()) return
        val now = System.currentTimeMillis()
        val db = dbHelper.writableDatabase
        db.beginTransaction()
        try {
            for (relativePath in relativePaths) {
                val path = runCatching { DocumentIndexRules.normalizeRelativePath(relativePath) }
                    .getOrNull() ?: continue
                db.execSQL(
                    """
                    UPDATE ${DocumentIndexDatabase.TABLE_FILE_ANALYSIS}
                    SET ${DocumentIndexDatabase.COL_ANALYSIS_INTERACTION_COUNT} = ${DocumentIndexDatabase.COL_ANALYSIS_INTERACTION_COUNT} + 1,
                        ${DocumentIndexDatabase.COL_ANALYSIS_LAST_RETRIEVED_AT_MS} = ?
                    WHERE ${DocumentIndexDatabase.COL_ANALYSIS_PATH} = ?
                    """.trimIndent(),
                    arrayOf(now.toString(), path),
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    @Synchronized
    fun move(fromRelativePath: String, toRelativePath: String): Boolean {
        val from = runCatching { DocumentIndexRules.normalizeRelativePath(fromRelativePath) }
            .getOrNull() ?: return false
        val to = runCatching { DocumentIndexRules.normalizeRelativePath(toRelativePath) }
            .getOrNull() ?: return false
        if (from == to) return true
        val values = ContentValues().apply {
            put(DocumentIndexDatabase.COL_ANALYSIS_PATH, to)
        }
        return dbHelper.writableDatabase.update(
            DocumentIndexDatabase.TABLE_FILE_ANALYSIS,
            values,
            "${DocumentIndexDatabase.COL_ANALYSIS_PATH} = ?",
            arrayOf(from),
        ) > 0
    }

    @Synchronized
    fun remove(relativePath: String): Boolean {
        val path = runCatching { DocumentIndexRules.normalizeRelativePath(relativePath) }
            .getOrNull() ?: return false
        return dbHelper.writableDatabase.delete(
            DocumentIndexDatabase.TABLE_FILE_ANALYSIS,
            "${DocumentIndexDatabase.COL_ANALYSIS_PATH} = ?",
            arrayOf(path),
        ) > 0
    }

    override fun close() {
        dbHelper.close()
    }

    private fun parse(cursor: android.database.Cursor): StoredAnalysis {
        fun nullableString(column: String): String? {
            val index = cursor.getColumnIndexOrThrow(column)
            return if (cursor.isNull(index)) null else cursor.getString(index)
        }
        val interactionIdx = cursor.getColumnIndex(DocumentIndexDatabase.COL_ANALYSIS_INTERACTION_COUNT)
        val lastRetrievedIdx = cursor.getColumnIndex(DocumentIndexDatabase.COL_ANALYSIS_LAST_RETRIEVED_AT_MS)
        return StoredAnalysis(
            relativePath = cursor.getString(
                cursor.getColumnIndexOrThrow(DocumentIndexDatabase.COL_ANALYSIS_PATH),
            ),
            categoryId = cursor.getString(
                cursor.getColumnIndexOrThrow(DocumentIndexDatabase.COL_ANALYSIS_CATEGORY),
            ),
            detectedCategoryId = nullableString(DocumentIndexDatabase.COL_ANALYSIS_DETECTED),
            confidence = cursor.getDouble(
                cursor.getColumnIndexOrThrow(DocumentIndexDatabase.COL_ANALYSIS_CONFIDENCE),
            ),
            contentType = cursor.getString(
                cursor.getColumnIndexOrThrow(DocumentIndexDatabase.COL_ANALYSIS_CONTENT_TYPE),
            ),
            topics = cursor.getString(
                cursor.getColumnIndexOrThrow(DocumentIndexDatabase.COL_ANALYSIS_TOPICS),
            ).split(TOPIC_SEPARATOR).filter { it.isNotBlank() },
            summary = cursor.getString(
                cursor.getColumnIndexOrThrow(DocumentIndexDatabase.COL_ANALYSIS_SUMMARY),
            ),
            wordCount = cursor.getInt(
                cursor.getColumnIndexOrThrow(DocumentIndexDatabase.COL_ANALYSIS_WORDS),
            ),
            analyzedAtMs = cursor.getLong(
                cursor.getColumnIndexOrThrow(DocumentIndexDatabase.COL_ANALYSIS_AT_MS),
            ),
            interactionCount = if (interactionIdx >= 0) cursor.getInt(interactionIdx) else 0,
            lastRetrievedAtMs = if (lastRetrievedIdx >= 0) cursor.getLong(lastRetrievedIdx) else 0L,
            searchTerms = searchTermsColumn(cursor),
            sourceSizeBytes = longColumn(cursor, DocumentIndexDatabase.COL_ANALYSIS_SOURCE_SIZE),
            sourceModifiedMs = longColumn(cursor, DocumentIndexDatabase.COL_ANALYSIS_SOURCE_MODIFIED),
            fullAnalysisDone = flagColumn(cursor, DocumentIndexDatabase.COL_ANALYSIS_FULL),
            passagesIndexed = flagColumn(cursor, DocumentIndexDatabase.COL_ANALYSIS_PASSAGES),
        )
    }

    private fun flagColumn(cursor: android.database.Cursor, column: String): Boolean {
        val index = cursor.getColumnIndex(column)
        if (index < 0 || cursor.isNull(index)) return false
        return cursor.getInt(index) != 0
    }

    private fun longColumn(cursor: android.database.Cursor, column: String): Long {
        val index = cursor.getColumnIndex(column)
        if (index < 0 || cursor.isNull(index)) return 0L
        return cursor.getLong(index)
    }

    private fun searchTermsColumn(cursor: android.database.Cursor): List<String> {
        val index = cursor.getColumnIndex(DocumentIndexDatabase.COL_ANALYSIS_SEARCH_TERMS)
        if (index < 0 || cursor.isNull(index)) return emptyList()
        return cursor.getString(index).split(TOPIC_SEPARATOR).filter { it.isNotBlank() }
    }

    private companion object {
        const val TOPIC_SEPARATOR = "\u001F"
    }
}
