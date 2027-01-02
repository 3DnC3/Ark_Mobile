package com.example.arkmobile.library

import android.content.ContentValues
import android.content.Context
import com.example.arkmobile.sqlite.SearchDb
import java.io.Closeable
import java.io.File

internal data class StoredPassage(
    val relativePath: String,
    val fileName: String,
    val pageNumber: Int?,
    val sectionTitle: String?,
    val text: String,
)

private const val PASSAGE_ID_LOOKUP_LIMIT = 200

/**
 * Persistent passage store for extracted documents and ZIM articles.
 * Search uses FTS5 when this SQLite build has it, and a bounded table scan
 * otherwise. Keyword and vector candidate queries keep passage ids and do not
 * apply the per-file cap used by [search]. A ZIM article is stored under its
 * own key from [ZimArticlePlan].
 * That key is not a file in the library, and the archive itself is not copied out.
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

    fun passageCount(relativePath: String): Int {
        val path = normalize(relativePath) ?: return 0
        return dbHelper.readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM ${DocumentIndexDatabase.TABLE_PASSAGES} " +
                "WHERE ${DocumentIndexDatabase.COL_PASSAGE_PATH} = ?",
            arrayOf(path),
        ).use { cursor ->
            if (!cursor.moveToFirst()) 0 else cursor.getInt(0)
        }
    }

    /**
     * True only when valid passage evidence exists for the live file:
     * the passage stamp matches its size and modification time, the recorded
     * count is positive, and at least one passage row is actually stored.
     * A stamp left by an empty write is not a current index.
     */
    fun isCurrent(relativePath: String, sizeBytes: Long, lastModifiedMs: Long): Boolean {
        val path = normalize(relativePath) ?: return false
        return hasCurrentPassages(dbHelper.readableDatabase, path, sizeBytes, lastModifiedMs)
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

    /** Passage stamps that belong to library files. ZIM article keys are left out. */
    fun indexedDocumentPaths(): List<String> {
        return dbHelper.readableDatabase.rawQuery(
            "SELECT ${DocumentIndexDatabase.COL_PASSAGE_FILE_PATH} FROM ${DocumentIndexDatabase.TABLE_PASSAGE_FILES} " +
                "WHERE ${DocumentIndexDatabase.COL_PASSAGE_FILE_PATH} NOT LIKE ?",
            arrayOf(ZimArticlePlan.PASSAGE_KEY_LIKE),
        ).use { cursor ->
            val paths = ArrayList<String>(cursor.count)
            while (cursor.moveToNext()) paths += cursor.getString(0)
            paths
        }
    }

    @Synchronized
    fun remove(relativePath: String) {
        val path = normalize(relativePath) ?: return
        inTransaction { db -> deletePath(db, path) }
    }

    /**
     * Deletes passages for one archive id. The ZIM file and every other
     * document stay where they are.
     */
    @Synchronized
    fun removeByArchive(archiveId: String) {
        val prefix = ZimArticlePlan.passagePrefix(archiveId) ?: return
        inTransaction { db ->
            while (true) {
                val paths = ArrayList<String>()
                db.rawQuery(
                    "SELECT ${DocumentIndexDatabase.COL_PASSAGE_PATH} FROM ${DocumentIndexDatabase.TABLE_PASSAGES} " +
                        "WHERE ${DocumentIndexDatabase.COL_PASSAGE_PATH} LIKE ? LIMIT 100",
                    arrayOf("$prefix%"),
                ).use { cursor ->
                    while (cursor.moveToNext()) paths += cursor.getString(0)
                }
                db.rawQuery(
                    "SELECT ${DocumentIndexDatabase.COL_PASSAGE_FILE_PATH} FROM ${DocumentIndexDatabase.TABLE_PASSAGE_FILES} " +
                        "WHERE ${DocumentIndexDatabase.COL_PASSAGE_FILE_PATH} LIKE ? LIMIT 100",
                    arrayOf("$prefix%"),
                ).use { cursor ->
                    while (cursor.moveToNext()) {
                        val stamp = cursor.getString(0)
                        if (stamp !in paths) paths += stamp
                    }
                }
                if (paths.isEmpty()) break
                for (path in paths) deletePath(db, path)
            }
        }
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
            moveEmbeddings(db, from, to)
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
                SearchDb.CONFLICT_REPLACE,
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

    /**
     * Keyword candidates for hybrid search.
     * A quoted phrase is tried first. An empty phrase match falls back to the terms,
     * so a phrase boosts a hit and does not drop the only matches.
     */
    fun keywordCandidates(terms: List<String>, phrases: List<String>, limit: Int): List<LibraryPassage> {
        if (limit <= 0) return emptyList()
        val cleanTerms = terms.map { it.lowercase() }.filter { it.length >= 2 }.distinct()
        val cleanPhrases = phrases.map { it.trim() }.filter { it.length >= 2 }.distinct()
        if (cleanTerms.isEmpty() && cleanPhrases.isEmpty()) return emptyList()
        val db = dbHelper.readableDatabase
        if (ftsEnabled) {
            if (cleanPhrases.isNotEmpty()) {
                val phrased = combinedMatch(cleanTerms, cleanPhrases)
                if (phrased != null) {
                    val found = runCatching { queryCandidates(db, phrased, limit) }.getOrNull()
                    if (found != null) {
                        val kept = acceptCandidates(found, cleanTerms, cleanPhrases, requirePhrase = true)
                        if (kept.isNotEmpty()) return kept.take(limit)
                    }
                }
            }
            val plain = termMatch(cleanTerms)
            if (plain != null) {
                val found = runCatching { queryCandidates(db, plain, limit) }.getOrNull()
                if (found != null) {
                    return acceptCandidates(found, cleanTerms, cleanPhrases, requirePhrase = false).take(limit)
                }
            }
        }
        return likeCandidates(db, cleanTerms, cleanPhrases, limit)
    }

    /**
     * Vectors for the installed bge-small model, best cosine first.
     * At or below [PassageEmbeddingPlan.EXACT_SCAN_LIMIT] every compatible row is scored.
     * Above that, only the probed buckets are read, still capped at that many blobs.
     */
    fun semanticPassages(query: FloatArray, limit: Int): List<LibraryPassage> {
        if (limit <= 0 || query.size != PassageEmbeddingPlan.DIMENSION) return emptyList()
        val db = dbHelper.readableDatabase
        val model = DocumentIndexDatabase.COL_EMBEDDING_MODEL
        val version = DocumentIndexDatabase.COL_EMBEDDING_MODEL_VERSION
        val dimension = DocumentIndexDatabase.COL_EMBEDDING_DIMENSION
        val args = arrayOf(
            PassageEmbeddingPlan.MODEL_NAME,
            PassageEmbeddingPlan.MODEL_VERSION,
            PassageEmbeddingPlan.DIMENSION.toString(),
        )
        val count = db.rawQuery(
            "SELECT COUNT(*) FROM ${DocumentIndexDatabase.TABLE_PASSAGE_EMBEDDINGS} " +
                "WHERE $model = ? AND $version = ? AND $dimension = ?",
            args,
        ).use { cursor -> if (cursor.moveToFirst()) cursor.getInt(0) else 0 }
        if (count <= 0) return emptyList()
        val buckets = if (count > PassageEmbeddingPlan.EXACT_SCAN_LIMIT) {
            PassageEmbeddingPlan.probe(PassageEmbeddingPlan.bucket(query))
        } else {
            null
        }
        val vectors = LinkedHashMap<Long, StoredVector>()
        val bucketSql = if (buckets == null) {
            ""
        } else {
            " AND e.${DocumentIndexDatabase.COL_EMBEDDING_BUCKET} IN (" +
                buckets.joinToString(",") { "?" } + ")"
        }
        val bound = ArrayList<String>(args.size + (buckets?.size ?: 0) + 1)
        bound.addAll(args)
        buckets?.forEach { bound.add(it.toString()) }
        bound.add(PassageEmbeddingPlan.EXACT_SCAN_LIMIT.toString())
        // Read only vector metadata first; full passage bodies are fetched
        // for the ranked winners instead of every scanned row.
        db.rawQuery(
            """
            SELECT e.${DocumentIndexDatabase.COL_EMBEDDING_PASSAGE_ID},
                   e.${DocumentIndexDatabase.COL_EMBEDDING_MODEL},
                   e.${DocumentIndexDatabase.COL_EMBEDDING_MODEL_VERSION},
                   e.${DocumentIndexDatabase.COL_EMBEDDING_VECTOR},
                   e.${DocumentIndexDatabase.COL_EMBEDDING_BUCKET}
            FROM ${DocumentIndexDatabase.TABLE_PASSAGE_EMBEDDINGS} e
            WHERE e.$model = ? AND e.$version = ? AND e.$dimension = ?$bucketSql
            LIMIT ?
            """.trimIndent(),
            bound.toTypedArray(),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val passageId = cursor.getLong(0)
                if (passageId in vectors) continue
                val blob = cursor.getBlob(3) ?: continue
                val values = PassageEmbeddingPlan.unpack(blob) ?: continue
                vectors[passageId] = StoredVector(
                    passageId = passageId,
                    relativePath = "",
                    modelName = cursor.getString(1),
                    modelVersion = cursor.getString(2),
                    values = values,
                    bucket = cursor.getInt(4),
                )
            }
        }
        if (vectors.isEmpty()) return emptyList()
        val top = PassageEmbeddingPlan.rank(query, vectors.values.toList(), limit)
        if (top.isEmpty()) return emptyList()
        val passages = passagesById(db, top.map { it.passageId })
        return top.mapNotNull { passages[it.passageId] }
    }

    private fun passagesById(db: SearchDb, ids: List<Long>): Map<Long, LibraryPassage> {
        if (ids.isEmpty()) return emptyMap()
        val found = HashMap<Long, LibraryPassage>(ids.size)
        db.rawQuery(
            """
            SELECT ${DocumentIndexDatabase.COL_PASSAGE_ID},
                   ${DocumentIndexDatabase.COL_PASSAGE_PATH},
                   ${DocumentIndexDatabase.COL_PASSAGE_FILE_NAME},
                   ${DocumentIndexDatabase.COL_PASSAGE_PAGE},
                   ${DocumentIndexDatabase.COL_PASSAGE_SECTION},
                   ${DocumentIndexDatabase.COL_PASSAGE_BODY},
                   ${DocumentIndexDatabase.COL_PASSAGE_ORDINAL}
            FROM ${DocumentIndexDatabase.TABLE_PASSAGES}
            WHERE ${DocumentIndexDatabase.COL_PASSAGE_ID} IN (${ids.joinToString(",") { "?" }})
            """.trimIndent(),
            ids.map { it.toString() }.toTypedArray(),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val passage = readLibraryPassage(cursor)
                found[passage.passageId] = passage
            }
        }
        return found
    }

    /** Passages on the same path whose ordinal is within [span] of [ordinal]. */
    fun adjacentPassages(relativePath: String, ordinal: Int, span: Int): List<LibraryPassage> {
        if (span <= 0) return emptyList()
        val path = normalize(relativePath) ?: return emptyList()
        val low = ordinal.toLong() - span.toLong()
        val high = ordinal.toLong() + span.toLong()
        val rows = mutableListOf<LibraryPassage>()
        dbHelper.readableDatabase.rawQuery(
            """
            SELECT ${DocumentIndexDatabase.COL_PASSAGE_ID},
                   ${DocumentIndexDatabase.COL_PASSAGE_PATH},
                   ${DocumentIndexDatabase.COL_PASSAGE_FILE_NAME},
                   ${DocumentIndexDatabase.COL_PASSAGE_PAGE},
                   ${DocumentIndexDatabase.COL_PASSAGE_SECTION},
                   ${DocumentIndexDatabase.COL_PASSAGE_BODY},
                   ${DocumentIndexDatabase.COL_PASSAGE_ORDINAL}
            FROM ${DocumentIndexDatabase.TABLE_PASSAGES}
            WHERE ${DocumentIndexDatabase.COL_PASSAGE_PATH} = ?
              AND ${DocumentIndexDatabase.COL_PASSAGE_ORDINAL} BETWEEN ? AND ?
            ORDER BY ${DocumentIndexDatabase.COL_PASSAGE_ORDINAL}
            """.trimIndent(),
            arrayOf(path, low.toString(), high.toString()),
        ).use { cursor ->
            while (cursor.moveToNext()) rows += readLibraryPassage(cursor)
        }
        return rows
    }

    /**
     * Document UUIDs for library file paths. ZIM article keys are not rows
     * in the documents table. An empty input does not query.
     */
    fun documentIds(relativePaths: Collection<String>): Map<String, String> {
        val requested = LinkedHashMap<String, String>()
        for (raw in relativePaths) {
            if (requested.size >= PASSAGE_ID_LOOKUP_LIMIT) break
            val normalized = normalize(raw) ?: continue
            if (ZimArticlePlan.archiveIdOf(normalized) != null) continue
            requested.putIfAbsent(normalized, raw)
        }
        if (requested.isEmpty()) return emptyMap()
        val paths = requested.keys.toList()
        val stored = LinkedHashMap<String, String>()
        dbHelper.readableDatabase.rawQuery(
            """
            SELECT ${DocumentIndexDatabase.COL_RELATIVE_PATH},
                   ${DocumentIndexDatabase.COL_DOCUMENT_ID}
            FROM ${DocumentIndexDatabase.TABLE_DOCUMENTS}
            WHERE ${DocumentIndexDatabase.COL_RELATIVE_PATH} IN (${List(paths.size) { "?" }.joinToString(",")})
            """.trimIndent(),
            paths.toTypedArray(),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val path = cursor.getString(0)?.takeIf { it.isNotBlank() } ?: continue
                val id = cursor.getString(1)?.takeIf { it.isNotBlank() } ?: continue
                stored.putIfAbsent(path, id)
            }
        }
        val ids = LinkedHashMap<String, String>()
        for ((normalized, raw) in requested) {
            val id = stored[normalized] ?: continue
            ids.putIfAbsent(normalized, id)
            ids.putIfAbsent(raw, id)
        }
        return ids
    }

    /**
     * Library-relative paths of ZIM archives whose articles have been fully
     * indexed. Those archives do not need the slow libzim fallback search.
     */
    fun completedArchivePaths(): Set<String> {
        val paths = HashSet<String>()
        runCatching {
            dbHelper.readableDatabase.rawQuery(
                """
                SELECT ${DocumentIndexDatabase.COL_ZIM_PATH}
                FROM ${DocumentIndexDatabase.TABLE_ZIM_CHECKPOINTS}
                WHERE ${DocumentIndexDatabase.COL_ZIM_PHASE} = ?
                  AND ${DocumentIndexDatabase.COL_ZIM_PASSAGES} > 0
                """.trimIndent(),
                arrayOf(ZimArticlePlan.Phase.COMPLETE.name),
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val path = cursor.getString(0)?.replace('\\', '/') ?: continue
                    paths += path
                }
            }
        }
        return paths
    }

    /** Archive id to the library path stored on the ZIM checkpoint. */
    fun archivePaths(archiveIds: Collection<String>): Map<String, String> {
        val ids = archiveIds.asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .take(PASSAGE_ID_LOOKUP_LIMIT)
            .toList()
        if (ids.isEmpty()) return emptyMap()
        val paths = LinkedHashMap<String, String>()
        dbHelper.readableDatabase.rawQuery(
            """
            SELECT ${DocumentIndexDatabase.COL_ZIM_ARCHIVE_ID},
                   ${DocumentIndexDatabase.COL_ZIM_PATH}
            FROM ${DocumentIndexDatabase.TABLE_ZIM_CHECKPOINTS}
            WHERE ${DocumentIndexDatabase.COL_ZIM_ARCHIVE_ID} IN (${List(ids.size) { "?" }.joinToString(",")})
            """.trimIndent(),
            ids.toTypedArray(),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getString(0)?.takeIf { it.isNotBlank() } ?: continue
                val path = cursor.getString(1)?.takeIf { it.isNotBlank() } ?: continue
                paths.putIfAbsent(id, path)
            }
        }
        return paths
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

    private fun passageRows(db: SearchDb, path: String): List<IndexedRow> {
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

    private fun deletePath(db: SearchDb, path: String) {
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
        deleteEmbeddings(db, path)
    }

    private fun deleteEmbeddings(db: SearchDb, path: String) {
        db.delete(
            DocumentIndexDatabase.TABLE_PASSAGE_EMBEDDINGS,
            "${DocumentIndexDatabase.COL_EMBEDDING_PATH} = ?",
            arrayOf(path),
        )
        db.delete(
            DocumentIndexDatabase.TABLE_EMBEDDING_ATTEMPTS,
            "${DocumentIndexDatabase.COL_ATTEMPT_PATH} = ?",
            arrayOf(path),
        )
    }

    private fun moveEmbeddings(db: SearchDb, from: String, to: String) {
        val moved = ContentValues().apply {
            put(DocumentIndexDatabase.COL_EMBEDDING_PATH, to)
        }
        db.update(
            DocumentIndexDatabase.TABLE_PASSAGE_EMBEDDINGS,
            moved,
            "${DocumentIndexDatabase.COL_EMBEDDING_PATH} = ?",
            arrayOf(from),
        )
        val attempt = ContentValues().apply {
            put(DocumentIndexDatabase.COL_ATTEMPT_PATH, to)
        }
        db.update(
            DocumentIndexDatabase.TABLE_EMBEDDING_ATTEMPTS,
            attempt,
            "${DocumentIndexDatabase.COL_ATTEMPT_PATH} = ?",
            arrayOf(from),
        )
    }

    private fun insertFts(db: SearchDb, rowId: Long, draft: PassageText.Draft) {
        db.execSQL(
            "INSERT INTO ${DocumentIndexDatabase.TABLE_PASSAGES_FTS}(rowid, file_name, section_title, body) VALUES (?, ?, ?, ?)",
            arrayOf<Any>(rowId, draft.fileName, draft.sectionTitle.orEmpty(), draft.text),
        )
    }

    private fun deleteFts(db: SearchDb, rowId: Long, fileName: String, section: String, body: String) {
        db.execSQL(
            "INSERT INTO ${DocumentIndexDatabase.TABLE_PASSAGES_FTS}(${DocumentIndexDatabase.TABLE_PASSAGES_FTS}, rowid, file_name, section_title, body) VALUES ('delete', ?, ?, ?, ?)",
            arrayOf<Any>(rowId, fileName, section, body),
        )
    }

    private fun searchFts(
        db: SearchDb,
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
        db: SearchDb,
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

    private fun queryCandidates(db: SearchDb, match: String, limit: Int): List<LibraryPassage> {
        val fetch = if (limit > Int.MAX_VALUE / 4) limit else limit * 4
        val rows = LinkedHashMap<Long, LibraryPassage>()
        // Rank inside the FTS index first and join only the winning passage
        // rows. Joining the large passages table before ordering forced SQLite
        // to read and sort every match for broad OR queries, which took tens of
        // seconds on a multi-gigabyte index.
        db.rawQuery(
            """
            SELECT p.${DocumentIndexDatabase.COL_PASSAGE_ID},
                   p.${DocumentIndexDatabase.COL_PASSAGE_PATH},
                   p.${DocumentIndexDatabase.COL_PASSAGE_FILE_NAME},
                   p.${DocumentIndexDatabase.COL_PASSAGE_PAGE},
                   p.${DocumentIndexDatabase.COL_PASSAGE_SECTION},
                   p.${DocumentIndexDatabase.COL_PASSAGE_BODY},
                   p.${DocumentIndexDatabase.COL_PASSAGE_ORDINAL}
            FROM (
                SELECT rowid AS ranked_id,
                       bm25(${DocumentIndexDatabase.TABLE_PASSAGES_FTS}) AS ranked_score
                FROM ${DocumentIndexDatabase.TABLE_PASSAGES_FTS}
                WHERE ${DocumentIndexDatabase.TABLE_PASSAGES_FTS} MATCH ?
                ORDER BY ranked_score
                LIMIT ?
            ) ranked
            JOIN ${DocumentIndexDatabase.TABLE_PASSAGES} p
              ON p.${DocumentIndexDatabase.COL_PASSAGE_ID} = ranked.ranked_id
            ORDER BY ranked.ranked_score
            """.trimIndent(),
            arrayOf(match, fetch.coerceAtLeast(limit).toString()),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val passage = readLibraryPassage(cursor)
                rows.putIfAbsent(passage.passageId, passage)
            }
        }
        return rows.values.toList()
    }

    private fun likeCandidates(
        db: SearchDb,
        terms: List<String>,
        phrases: List<String>,
        limit: Int,
    ): List<LibraryPassage> {
        val needles = if (terms.isNotEmpty()) {
            terms
        } else {
            phrases.flatMap { it.lowercase().split(Regex("[^\\p{L}\\p{N}]+")) }
                .filter { it.length >= 2 }
                .distinct()
        }
        val found = LinkedHashMap<Long, LibraryPassage>()
        val fetch = if (limit > Int.MAX_VALUE / 4) limit else limit * 4
        for (term in needles.sortedByDescending { it.length }) {
            val needle = PassageText.likeNeedle(term)
            if (needle == "%%") continue
            db.rawQuery(
                """
                SELECT ${DocumentIndexDatabase.COL_PASSAGE_ID},
                       ${DocumentIndexDatabase.COL_PASSAGE_PATH},
                       ${DocumentIndexDatabase.COL_PASSAGE_FILE_NAME},
                       ${DocumentIndexDatabase.COL_PASSAGE_PAGE},
                       ${DocumentIndexDatabase.COL_PASSAGE_SECTION},
                       ${DocumentIndexDatabase.COL_PASSAGE_BODY},
                       ${DocumentIndexDatabase.COL_PASSAGE_ORDINAL}
                FROM ${DocumentIndexDatabase.TABLE_PASSAGES}
                WHERE ${DocumentIndexDatabase.COL_PASSAGE_BODY} LIKE ? ESCAPE '\'
                   OR ${DocumentIndexDatabase.COL_PASSAGE_FILE_NAME} LIKE ? ESCAPE '\'
                   OR IFNULL(${DocumentIndexDatabase.COL_PASSAGE_SECTION}, '') LIKE ? ESCAPE '\'
                LIMIT 200
                """.trimIndent(),
                arrayOf(needle, needle, needle),
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val passage = readLibraryPassage(cursor)
                    if (terms.isNotEmpty() && terms.none { PassageText.accepts(libraryHaystack(passage), it) }) {
                        continue
                    }
                    found.putIfAbsent(passage.passageId, passage)
                }
            }
            if (found.size >= fetch) break
        }
        val accepted = found.values.filter { passage ->
            terms.isEmpty() || terms.any { PassageText.accepts(libraryHaystack(passage), it) }
        }
        if (phrases.isEmpty()) return accepted.take(limit)
        val phrased = accepted.filter { containsPhrases(it, phrases) }
        return (if (phrased.isNotEmpty()) phrased else accepted).take(limit)
    }

    private fun acceptCandidates(
        rows: List<LibraryPassage>,
        terms: List<String>,
        phrases: List<String>,
        requirePhrase: Boolean,
    ): List<LibraryPassage> {
        val accepted = rows.filter { passage ->
            val termHit = terms.isEmpty() || terms.any { PassageText.accepts(libraryHaystack(passage), it) }
            if (requirePhrase) termHit && containsPhrases(passage, phrases) else termHit
        }
        if (requirePhrase && accepted.isEmpty()) return emptyList()
        return accepted
    }

    private fun termMatch(terms: List<String>): String? {
        val long = PassageText.ftsMatch(terms.filter { it.length >= 3 })
        val short = terms.filter { term -> term.length == 2 && term.all { it.isLetterOrDigit() } }
            .map { "\"$it\"" }
        val parts = listOfNotNull(long) + short
        if (parts.isEmpty()) return null
        return parts.joinToString(" OR ")
    }

    private fun combinedMatch(terms: List<String>, phrases: List<String>): String? {
        val termsClause = termMatch(terms)
        val phraseClauses = phrases.mapNotNull(::ftsPhrase)
        if (phraseClauses.isEmpty()) return termsClause
        val phrasesClause = phraseClauses.joinToString(" AND ")
        return if (termsClause == null) phrasesClause else "($termsClause) AND $phrasesClause"
    }

    private fun ftsPhrase(phrase: String): String? {
        if (phrase.any { it == '\u0000' }) return null
        val quoted = phrase.replace("\"", "\"\"")
        if (quoted.isBlank()) return null
        return "\"$quoted\""
    }

    private fun containsPhrases(passage: LibraryPassage, phrases: List<String>): Boolean {
        if (phrases.isEmpty()) return false
        val haystack = libraryHaystack(passage)
        return phrases.all { haystack.contains(it, ignoreCase = true) }
    }

    private fun libraryHaystack(passage: LibraryPassage): String =
        "${passage.fileName} ${passage.sectionTitle.orEmpty()} ${passage.text}"

    private fun readLibraryPassage(cursor: android.database.Cursor): LibraryPassage {
        val pageIndex = 3
        return LibraryPassage(
            passageId = cursor.getLong(0),
            relativePath = cursor.getString(1),
            fileName = cursor.getString(2),
            pageNumber = if (cursor.isNull(pageIndex)) null else cursor.getInt(pageIndex),
            sectionTitle = cursor.getString(4)?.takeIf { it.isNotBlank() },
            text = cursor.getString(5),
            ordinal = cursor.getInt(6),
        )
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

    companion object {
        /**
         * Single storage-level definition of valid passage-index completion.
         * Used by the passage builder, recovery, download publish, embedding
         * readiness, and snapshots passed to [KnowledgeInventory].
         */
        internal fun hasCurrentPassages(
            db: SearchDb,
            path: String,
            sizeBytes: Long,
            lastModifiedMs: Long,
        ): Boolean {
            val stampMatches = db.query(
                DocumentIndexDatabase.TABLE_PASSAGE_FILES,
                arrayOf(
                    DocumentIndexDatabase.COL_PASSAGE_FILE_SIZE,
                    DocumentIndexDatabase.COL_PASSAGE_FILE_MODIFIED,
                    DocumentIndexDatabase.COL_PASSAGE_FILE_COUNT,
                ),
                "${DocumentIndexDatabase.COL_PASSAGE_FILE_PATH} = ?",
                arrayOf(path),
                null,
                null,
                null,
                "1",
            ).use { cursor ->
                cursor.moveToFirst() &&
                    cursor.getLong(0) == sizeBytes &&
                    cursor.getLong(1) == lastModifiedMs &&
                    cursor.getInt(2) > 0
            }
            if (!stampMatches) return false
            return db.rawQuery(
                "SELECT 1 FROM ${DocumentIndexDatabase.TABLE_PASSAGES} " +
                    "WHERE ${DocumentIndexDatabase.COL_PASSAGE_PATH} = ? LIMIT 1",
                arrayOf(path),
            ).use { cursor -> cursor.moveToFirst() }
        }
    }

    @android.annotation.SuppressLint("UseKtx")
    private fun inTransaction(block: (SearchDb) -> Unit) {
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
