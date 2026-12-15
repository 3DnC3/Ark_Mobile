package com.example.arkmobile.library

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import java.io.Closeable
import java.io.File

internal data class StoredPassage(
    val relativePath: String,
    val fileName: String,
    val pageNumber: Int?,
    val sectionTitle: String?,
    val text: String,
)

/**
 * Persistent passage store for extracted documents. Search uses FTS5 when
 * this SQLite build has it, and a bounded table scan otherwise. ZIM text
 * is never stored here.
 */
internal class PassageIndexRepository(
    context: Context,
    libraryDir: File = File(context.getExternalFilesDir(null), "library"),
) : Closeable {
    private val dbHelper = DocumentIndexDatabase(
        context.applicationContext,
        File(File(libraryDir, "databases"), DocumentIndexDatabase.DATABASE_NAME),
    )
    private val ftsEnabled: Boolean = readFtsEnabled()

    fun isCurrent(relativePath: String, sizeBytes: Long, lastModifiedMs: Long): Boolean {
        val path = normalize(relativePath) ?: return false
        val db = dbHelper.readableDatabase
        db.query(
            DocumentIndexDatabase.TABLE_PASSAGE_FILES,
            arrayOf(
                DocumentIndexDatabase.COL_PASSAGE_FILE_SIZE,
                DocumentIndexDatabase.COL_PASSAGE_FILE_MODIFIED,
            ),
            "${DocumentIndexDatabase.COL_PASSAGE_FILE_PATH} = ?",
            arrayOf(path),
            null,
            null,
            null,
            "1",
        ).use { cursor ->
            if (!cursor.moveToFirst()) return false
            return cursor.getLong(0) == sizeBytes && cursor.getLong(1) == lastModifiedMs
        }
    }

    fun indexedPaths(): List<String> {
        val db = dbHelper.readableDatabase
        db.query(
            DocumentIndexDatabase.TABLE_PASSAGE_FILES,
            arrayOf(DocumentIndexDatabase.COL_PASSAGE_FILE_PATH),
            null,
            null,
            null,
            null,
            null,
        ).use { cursor ->
            val paths = ArrayList<String>(cursor.count)
            while (cursor.moveToNext()) paths += cursor.getString(0)
            return paths
        }
    }

    @Synchronized
    fun remove(relativePath: String) {
        val path = normalize(relativePath) ?: return
        inTransaction { db -> deletePath(db, path) }
    }

    /**
     * Points passages at a file that was just filed into a category.
     * The text stays. A renamed copy updates the file name in search.
     * Returns false when [fromRelativePath] had no passage rows.
     */
    @Synchronized
    fun move(
        fromRelativePath: String,
        toRelativePath: String,
        fileName: String,
        sizeBytes: Long,
        lastModifiedMs: Long,
    ): Boolean {
        val from = normalize(fromRelativePath) ?: return false
        val to = normalize(toRelativePath) ?: return false
        val name = fileName.substringAfterLast('/').substringAfterLast('\\').trim()
        if (name.isEmpty()) return false
        var moved = false
        inTransaction { db ->
            if (to != from) deletePath(db, to)
            val rows = passageRows(db, from)
            if (ftsEnabled) {
                for (row in rows) {
                    if (row.fileName == name) continue
                    deleteFts(db, row.id, row.fileName, row.section, row.body)
                }
            }
            val passageValues = ContentValues().apply {
                put(DocumentIndexDatabase.COL_PASSAGE_PATH, to)
                put(DocumentIndexDatabase.COL_PASSAGE_FILE_NAME, name)
            }
            val updatedPassages = db.update(
                DocumentIndexDatabase.TABLE_PASSAGES,
                passageValues,
                "${DocumentIndexDatabase.COL_PASSAGE_PATH} = ?",
                arrayOf(from),
            )
            val stamp = ContentValues().apply {
                put(DocumentIndexDatabase.COL_PASSAGE_FILE_PATH, to)
                put(DocumentIndexDatabase.COL_PASSAGE_FILE_NAME, name)
                put(DocumentIndexDatabase.COL_PASSAGE_FILE_SIZE, sizeBytes)
                put(DocumentIndexDatabase.COL_PASSAGE_FILE_MODIFIED, lastModifiedMs)
            }
            val updatedStamps = db.update(
                DocumentIndexDatabase.TABLE_PASSAGE_FILES,
                stamp,
                "${DocumentIndexDatabase.COL_PASSAGE_FILE_PATH} = ?",
                arrayOf(from),
            )
            if (ftsEnabled) {
                for (row in rows) {
                    if (row.fileName == name) continue
                    insertFts(
                        db,
                        row.id,
                        PassageText.Draft(name, null, row.section.ifBlank { null }, row.body, 0),
                    )
                }
            }
            moved = updatedPassages > 0 || updatedStamps > 0
        }
        return moved
    }

    /** Replaces every passage for [relativePath]. An empty [drafts] list still records the stamp. */
    @Synchronized
    fun replace(
        relativePath: String,
        fileName: String,
        drafts: List<PassageText.Draft>,
        sizeBytes: Long,
        lastModifiedMs: Long,
    ) {
        val path = normalize(relativePath) ?: return
        inTransaction { db ->
            deletePath(db, path)
            for (draft in drafts) {
                val values = ContentValues().apply {
                    put(DocumentIndexDatabase.COL_PASSAGE_PATH, path)
                    put(DocumentIndexDatabase.COL_PASSAGE_FILE_NAME, draft.fileName)
                    if (draft.pageNumber == null) {
                        putNull(DocumentIndexDatabase.COL_PASSAGE_PAGE)
                    } else {
                        put(DocumentIndexDatabase.COL_PASSAGE_PAGE, draft.pageNumber)
                    }
                    if (draft.sectionTitle == null) {
                        putNull(DocumentIndexDatabase.COL_PASSAGE_SECTION)
                    } else {
                        put(DocumentIndexDatabase.COL_PASSAGE_SECTION, draft.sectionTitle)
                    }
                    put(DocumentIndexDatabase.COL_PASSAGE_BODY, draft.text)
                    put(DocumentIndexDatabase.COL_PASSAGE_ORDINAL, draft.ordinal)
                }
                val id = db.insert(DocumentIndexDatabase.TABLE_PASSAGES, null, values)
                if (id > 0L && ftsEnabled) insertFts(db, id, draft)
            }
            val stamp = ContentValues().apply {
                put(DocumentIndexDatabase.COL_PASSAGE_FILE_PATH, path)
                put(DocumentIndexDatabase.COL_PASSAGE_FILE_NAME, fileName)
                put(DocumentIndexDatabase.COL_PASSAGE_FILE_SIZE, sizeBytes)
                put(DocumentIndexDatabase.COL_PASSAGE_FILE_MODIFIED, lastModifiedMs)
                put(DocumentIndexDatabase.COL_PASSAGE_FILE_COUNT, drafts.size)
            }
            db.insertWithOnConflict(
                DocumentIndexDatabase.TABLE_PASSAGE_FILES,
                null,
                stamp,
                SQLiteDatabase.CONFLICT_REPLACE,
            )
        }
    }

    /**
     * Passage hits for [terms], at most [perFile] from one document.
     * FTS5 is used when it was created. A failure, or a build without FTS5,
     * uses the bounded scan.
     */
    fun search(terms: List<String>, limit: Int, perFile: Int = 2): List<StoredPassage> {
        val clean = terms.map { it.lowercase() }.filter { it.length >= 3 }.distinct()
        if (clean.isEmpty() || limit <= 0) return emptyList()
        val db = dbHelper.readableDatabase
        val match = PassageText.ftsMatch(clean)
        if (ftsEnabled && match != null) {
            val found = runCatching { searchFts(db, match, clean, limit, perFile) }.getOrNull()
            if (found != null) return found
        }
        return searchFallback(db, clean, limit, perFile)
    }

    override fun close() {
        dbHelper.close()
    }

    private fun readFtsEnabled(): Boolean = runCatching {
        dbHelper.readableDatabase.rawQuery(
            "SELECT value FROM ${DocumentIndexDatabase.TABLE_INDEX_META} WHERE key = ?",
            arrayOf(DocumentIndexDatabase.META_PASSAGE_SEARCH),
        ).use { cursor ->
            cursor.moveToFirst() && cursor.getString(0) == DocumentIndexDatabase.PASSAGE_SEARCH_FTS5
        }
    }.getOrDefault(false)

    private data class IndexedRow(
        val id: Long,
        val fileName: String,
        val section: String,
        val body: String,
    )

    private fun passageRows(db: SQLiteDatabase, path: String): List<IndexedRow> {
        val rows = mutableListOf<IndexedRow>()
        db.query(
            DocumentIndexDatabase.TABLE_PASSAGES,
            arrayOf(
                DocumentIndexDatabase.COL_PASSAGE_ID,
                DocumentIndexDatabase.COL_PASSAGE_FILE_NAME,
                DocumentIndexDatabase.COL_PASSAGE_SECTION,
                DocumentIndexDatabase.COL_PASSAGE_BODY,
            ),
            "${DocumentIndexDatabase.COL_PASSAGE_PATH} = ?",
            arrayOf(path),
            null,
            null,
            null,
        ).use { cursor ->
            while (cursor.moveToNext()) {
                rows += IndexedRow(
                    id = cursor.getLong(0),
                    fileName = cursor.getString(1),
                    section = cursor.getString(2).orEmpty(),
                    body = cursor.getString(3),
                )
            }
        }
        return rows
    }

    private fun deletePath(db: SQLiteDatabase, path: String) {
        if (ftsEnabled) {
            db.query(
                DocumentIndexDatabase.TABLE_PASSAGES,
                arrayOf(
                    DocumentIndexDatabase.COL_PASSAGE_ID,
                    DocumentIndexDatabase.COL_PASSAGE_FILE_NAME,
                    DocumentIndexDatabase.COL_PASSAGE_SECTION,
                    DocumentIndexDatabase.COL_PASSAGE_BODY,
                ),
                "${DocumentIndexDatabase.COL_PASSAGE_PATH} = ?",
                arrayOf(path),
                null,
                null,
                null,
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    deleteFts(
                        db,
                        cursor.getLong(0),
                        cursor.getString(1),
                        cursor.getString(2).orEmpty(),
                        cursor.getString(3),
                    )
                }
            }
        }
        db.delete(
            DocumentIndexDatabase.TABLE_PASSAGES,
            "${DocumentIndexDatabase.COL_PASSAGE_PATH} = ?",
            arrayOf(path),
        )
        db.delete(
            DocumentIndexDatabase.TABLE_PASSAGE_FILES,
            "${DocumentIndexDatabase.COL_PASSAGE_FILE_PATH} = ?",
            arrayOf(path),
        )
    }

    private fun insertFts(db: SQLiteDatabase, rowId: Long, draft: PassageText.Draft) {
        db.execSQL(
            "INSERT INTO ${DocumentIndexDatabase.TABLE_PASSAGES_FTS}(rowid, file_name, section_title, body) VALUES (?, ?, ?, ?)",
            arrayOf<Any>(rowId, draft.fileName, draft.sectionTitle.orEmpty(), draft.text),
        )
    }

    private fun deleteFts(db: SQLiteDatabase, rowId: Long, fileName: String, section: String, body: String) {
        db.execSQL(
            "INSERT INTO ${DocumentIndexDatabase.TABLE_PASSAGES_FTS}(${DocumentIndexDatabase.TABLE_PASSAGES_FTS}, rowid, file_name, section_title, body) VALUES ('delete', ?, ?, ?, ?)",
            arrayOf<Any>(rowId, fileName, section, body),
        )
    }

    private fun searchFts(
        db: SQLiteDatabase,
        match: String,
        terms: List<String>,
        limit: Int,
        perFile: Int,
    ): List<StoredPassage> {
        val rows = mutableListOf<StoredPassage>()
        db.rawQuery(
            """
            SELECT p.${DocumentIndexDatabase.COL_PASSAGE_PATH},
                   p.${DocumentIndexDatabase.COL_PASSAGE_FILE_NAME},
                   p.${DocumentIndexDatabase.COL_PASSAGE_PAGE},
                   p.${DocumentIndexDatabase.COL_PASSAGE_SECTION},
                   p.${DocumentIndexDatabase.COL_PASSAGE_BODY}
            FROM ${DocumentIndexDatabase.TABLE_PASSAGES_FTS}
            JOIN ${DocumentIndexDatabase.TABLE_PASSAGES} p
              ON p.${DocumentIndexDatabase.COL_PASSAGE_ID} = ${DocumentIndexDatabase.TABLE_PASSAGES_FTS}.rowid
            WHERE ${DocumentIndexDatabase.TABLE_PASSAGES_FTS} MATCH ?
            ORDER BY bm25(${DocumentIndexDatabase.TABLE_PASSAGES_FTS})
            LIMIT ?
            """.trimIndent(),
            arrayOf(match, (limit * 4).coerceAtLeast(limit).toString()),
        ).use { cursor ->
            while (cursor.moveToNext()) rows += readPassage(cursor)
        }
        return cap(rows.filter { passage -> terms.any { PassageText.accepts(haystack(passage), it) } }, limit, perFile)
    }

    private fun searchFallback(
        db: SQLiteDatabase,
        terms: List<String>,
        limit: Int,
        perFile: Int,
    ): List<StoredPassage> {
        val found = LinkedHashMap<String, StoredPassage>()
        for (term in terms.sortedByDescending { it.length }) {
            val needle = PassageText.likeNeedle(term)
            db.rawQuery(
                """
                SELECT ${DocumentIndexDatabase.COL_PASSAGE_PATH},
                       ${DocumentIndexDatabase.COL_PASSAGE_FILE_NAME},
                       ${DocumentIndexDatabase.COL_PASSAGE_PAGE},
                       ${DocumentIndexDatabase.COL_PASSAGE_SECTION},
                       ${DocumentIndexDatabase.COL_PASSAGE_BODY}
                FROM ${DocumentIndexDatabase.TABLE_PASSAGES}
                WHERE ${DocumentIndexDatabase.COL_PASSAGE_BODY} LIKE ? ESCAPE '\'
                   OR ${DocumentIndexDatabase.COL_PASSAGE_FILE_NAME} LIKE ? ESCAPE '\'
                   OR IFNULL(${DocumentIndexDatabase.COL_PASSAGE_SECTION}, '') LIKE ? ESCAPE '\'
                LIMIT 200
                """.trimIndent(),
                arrayOf(needle, needle, needle),
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val passage = readPassage(cursor)
                    if (!terms.any { PassageText.accepts(haystack(passage), it) }) continue
                    found.putIfAbsent(keyOf(passage), passage)
                }
            }
            if (found.size >= limit * 4) break
        }
        return cap(found.values.toList(), limit, perFile)
    }

    private fun cap(rows: List<StoredPassage>, limit: Int, perFile: Int): List<StoredPassage> {
        val kept = mutableListOf<StoredPassage>()
        val counts = HashMap<String, Int>()
        for (row in rows) {
            if (kept.size >= limit) break
            val seen = counts[row.relativePath] ?: 0
            if (perFile > 0 && seen >= perFile) continue
            counts[row.relativePath] = seen + 1
            kept += row
        }
        return kept
    }

    private fun readPassage(cursor: android.database.Cursor): StoredPassage {
        val pageIndex = 2
        return StoredPassage(
            relativePath = cursor.getString(0),
            fileName = cursor.getString(1),
            pageNumber = if (cursor.isNull(pageIndex)) null else cursor.getInt(pageIndex),
            sectionTitle = cursor.getString(3)?.takeIf { it.isNotBlank() },
            text = cursor.getString(4),
        )
    }

    private fun haystack(passage: StoredPassage): String =
        "${passage.fileName} ${passage.sectionTitle.orEmpty()} ${passage.text}"

    private fun keyOf(passage: StoredPassage): String =
        "${passage.relativePath}|${passage.pageNumber}|${passage.sectionTitle}|${passage.text.take(80)}"

    private fun normalize(relativePath: String): String? =
        runCatching { DocumentIndexRules.normalizeRelativePath(relativePath) }.getOrNull()

    @android.annotation.SuppressLint("UseKtx")
    private fun inTransaction(block: (SQLiteDatabase) -> Unit) {
        val db = dbHelper.writableDatabase
        db.beginTransaction()
        try {
            block(db)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }
}
