package com.example.arkmobile.pack

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import java.io.File

data class PackPassage(
    val chunkId: Long,
    val sourceName: String,
    val source: String,
    val pageNumber: Int?,
    val sectionTitle: String,
    val body: String,
    val score: Double,
    val healthWarning: String = "",
)

enum class PackStatus {
    MISSING,
    REJECTED,
    UNREADABLE,
    KEYWORD_ONLY_NO_EMBEDDER,
    KEYWORD_ONLY_NO_VECTORS,
    KEYWORD_ONLY_EMBED_FAILED,
    KEYWORD_SCAN_NO_EMBEDDER,
    KEYWORD_SCAN_NO_VECTORS,
    KEYWORD_SCAN_EMBED_FAILED,
    HYBRID,
}

data class PackAnswer(
    val status: PackStatus,
    val detail: String,
    val passages: List<PackPassage>,
)

/**
 * Reads the manual pack. This does not open the library database and does
 * not load a chat model. Cosine is a loop over stored vectors because the
 * platform SQLite cannot load sqlite-vec.
 */
object PackSearcher {
    private const val CANDIDATES = 40

    fun search(context: Context, query: String, limit: Int = 8): PackAnswer {
        val embedder = OnnxPassageEmbedder(context)
        val answers = listOf(packFile(context), userPackFile(context)).map { file ->
            if (!file.isFile) {
                PackAnswer(PackStatus.MISSING, file.absolutePath, emptyList())
            } else {
                searchFile(file, query, embedder, limit)
            }
        }
        return merge(answers, limit)
    }

    fun searchFile(file: File, query: String, embedder: PassageEmbedder, limit: Int = 8): PackAnswer {
        return try {
            SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
                .use { db -> searchOpen(db, query, limit, embedder) }
        } catch (error: Exception) {
            PackAnswer(PackStatus.UNREADABLE, error.message ?: "The pack could not be opened.", emptyList())
        }
    }

    fun packFile(context: Context): File =
        File(context.getExternalFilesDir(null), EmbedderContract.PACK_FILE)

    fun userPackFile(context: Context): File =
        File(context.getExternalFilesDir(null), EmbedderContract.USER_PACK_FILE)

    private fun searchOpen(
        db: SQLiteDatabase,
        query: String,
        limit: Int,
        embedder: PassageEmbedder,
    ): PackAnswer {
        val version = db.rawQuery("PRAGMA user_version", null).use { cursor ->
            if (!cursor.moveToFirst()) 0 else cursor.getInt(0)
        }
        if (version != 1) {
            return PackAnswer(
                PackStatus.REJECTED,
                "This pack version is $version. This app reads version 1.",
                emptyList(),
            )
        }
        val meta = PackMeta.from(readMeta(db))
            ?: return PackAnswer(PackStatus.REJECTED, "This pack is missing its embedding record.", emptyList())
        val rejection = meta.rejection()
        if (rejection != null) return PackAnswer(PackStatus.REJECTED, rejection, emptyList())

        val match = PackQuery.match(query) ?: return PackAnswer(
            status = statusFor(meta, embedder, hybrid = false, scanned = false),
            detail = "",
            passages = emptyList(),
        )
        val keywords = if (hasFts(db)) {
            keywordHits(db, match, PackQuery.tokens(query))
        } else {
            KeywordHits(scanCandidates(db, PackQuery.tokens(query)), true)
        }
        val queryVector = if (meta.embeddingsReady && embedder.isInstalled()) embedder.embedQuery(query) else null
        val cosine = if (queryVector != null) cosineCandidates(db, queryVector) else emptyMap()
        val ids = (keywords.scores.keys + cosine.keys).toList()
        val ranked = PackRanker.rank(
            ids.map { id ->
                PackRanker.Candidate(
                    chunkId = id,
                    bm25 = keywords.scores[id],
                    cosine = cosine[id],
                )
            },
        ).take(limit)
        val warnings = healthWarnings(db)
        val passages = ranked.mapNotNull { scored -> loadPassage(db, scored, warnings) }
        return PackAnswer(
            statusFor(meta, embedder, queryVector != null, keywords.scanned),
            "",
            passages,
        )
    }

    private fun statusFor(
        meta: PackMeta,
        embedder: PassageEmbedder,
        hybrid: Boolean = false,
        scanned: Boolean = false,
    ): PackStatus = when {
        hybrid -> PackStatus.HYBRID
        scanned && !embedder.isInstalled() -> PackStatus.KEYWORD_SCAN_NO_EMBEDDER
        scanned && !meta.embeddingsReady -> PackStatus.KEYWORD_SCAN_NO_VECTORS
        scanned -> PackStatus.KEYWORD_SCAN_EMBED_FAILED
        !embedder.isInstalled() -> PackStatus.KEYWORD_ONLY_NO_EMBEDDER
        !meta.embeddingsReady -> PackStatus.KEYWORD_ONLY_NO_VECTORS
        else -> PackStatus.KEYWORD_ONLY_EMBED_FAILED
    }

    private fun hasFts(db: SQLiteDatabase): Boolean =
        db.rawQuery(
            "SELECT 1 FROM sqlite_master WHERE name = 'chunks_fts' AND type = 'table'",
            null,
        ).use { it.moveToFirst() }

    private fun readMeta(db: SQLiteDatabase): Map<String, String> {
        val values = linkedMapOf<String, String>()
        db.rawQuery("SELECT key, value FROM pack_meta", null).use { cursor ->
            while (cursor.moveToNext()) values[cursor.getString(0)] = cursor.getString(1)
        }
        return values
    }

    private data class KeywordHits(val scores: Map<Long, Double>, val scanned: Boolean)

    /**
     * Prefer FTS5. This phone's SQLite has no fts5 module (the library index
     * records passage_search=scan), so a missing module scans whole words.
     * A scan hit stores a negative token count where bm25 would go, because
     * [PackRanker] treats that number as lower-is-better.
     */
    private fun keywordHits(db: SQLiteDatabase, match: String, tokens: List<String>): KeywordHits {
        return try {
            KeywordHits(ftsCandidates(db, match), false)
        } catch (error: SQLiteException) {
            if ("no such module: fts5" in error.message.orEmpty()) {
                KeywordHits(scanCandidates(db, tokens), true)
            } else {
                throw error
            }
        }
    }

    private fun ftsCandidates(db: SQLiteDatabase, match: String): Map<Long, Double> {
        val scores = linkedMapOf<Long, Double>()
        db.rawQuery(
            """
            SELECT chunks.chunk_id, bm25(chunks_fts)
            FROM chunks_fts
            JOIN chunks ON chunks.chunk_id = chunks_fts.rowid
            WHERE chunks_fts MATCH ?
            ORDER BY bm25(chunks_fts) ASC, chunks.chunk_id ASC
            LIMIT $CANDIDATES
            """.trimIndent(),
            arrayOf(match),
        ).use { cursor ->
            while (cursor.moveToNext()) scores[cursor.getLong(0)] = cursor.getDouble(1)
        }
        return scores
    }

    private fun scanCandidates(db: SQLiteDatabase, tokens: List<String>): Map<Long, Double> {
        val hits = mutableListOf<Pair<Long, Double>>()
        db.rawQuery(
            "SELECT chunk_id, body, section_title, source_name FROM chunks",
            null,
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val text = listOf(cursor.getString(1), cursor.getString(2), cursor.getString(3))
                    .joinToString(" ")
                val count = PackQuery.hitCount(text, tokens)
                if (count > 0) hits += cursor.getLong(0) to -count.toDouble()
            }
        }
        return hits
            .sortedWith(compareBy<Pair<Long, Double>> { it.second }.thenBy { it.first })
            .take(CANDIDATES)
            .toMap()
    }

    private fun cosineCandidates(db: SQLiteDatabase, query: FloatArray): Map<Long, Double> {
        val scored = mutableListOf<Pair<Long, Double>>()
        db.rawQuery("SELECT chunk_id, vector FROM embeddings", null).use { cursor ->
            while (cursor.moveToNext()) {
                val blob = cursor.getBlob(1) ?: continue
                val vector = unpack(blob) ?: continue
                if (vector.size != query.size) continue
                scored += cursor.getLong(0) to VectorMath.dot(query, vector)
            }
        }
        return scored.sortedByDescending { it.second }.take(CANDIDATES).toMap()
    }

    private fun unpack(blob: ByteArray): FloatArray? {
        if (blob.size % 4 != 0) return null
        val values = FloatArray(blob.size / 4)
        for (i in values.indices) {
            val bits = (blob[i * 4].toInt() and 0xFF) or
                ((blob[i * 4 + 1].toInt() and 0xFF) shl 8) or
                ((blob[i * 4 + 2].toInt() and 0xFF) shl 16) or
                ((blob[i * 4 + 3].toInt() and 0xFF) shl 24)
            values[i] = Float.fromBits(bits)
        }
        return values
    }

    private fun healthWarnings(db: SQLiteDatabase): Map<String, String> {
        val warnings = linkedMapOf<String, String>()
        db.rawQuery(
            "SELECT key, value FROM pack_meta WHERE key LIKE 'health:%'",
            null,
        ).use { cursor ->
            while (cursor.moveToNext()) {
                warnings[cursor.getString(0).removePrefix("health:")] = cursor.getString(1)
            }
        }
        return warnings
    }

    private fun loadPassage(
        db: SQLiteDatabase,
        scored: PackRanker.Scored,
        warnings: Map<String, String>,
    ): PackPassage? {
        db.rawQuery(
            """
            SELECT chunks.source_name, documents.source, chunks.page_number,
                   chunks.section_title, chunks.body, chunks.document_id
            FROM chunks
            JOIN documents ON documents.document_id = chunks.document_id
            WHERE chunks.chunk_id = ?
            """.trimIndent(),
            arrayOf(scored.candidate.chunkId.toString()),
        ).use { cursor ->
            if (!cursor.moveToFirst()) return null
            val page = if (cursor.isNull(2)) null else cursor.getInt(2)
            val documentId = cursor.getString(5)
            return PackPassage(
                chunkId = scored.candidate.chunkId,
                sourceName = cursor.getString(0),
                source = cursor.getString(1),
                pageNumber = page,
                sectionTitle = cursor.getString(3),
                body = cursor.getString(4),
                score = scored.score,
                healthWarning = warnings[documentId].orEmpty(),
            )
        }
    }

    private fun merge(answers: List<PackAnswer>, limit: Int): PackAnswer {
        val passages = answers.flatMap { it.passages }
            .sortedWith(compareByDescending<PackPassage> { it.score }.thenBy { it.chunkId })
            .take(limit)
        val present = answers.filter { it.status != PackStatus.MISSING }
        if (present.isEmpty()) return answers.first()
        val opened = present.filter {
            it.status != PackStatus.REJECTED && it.status != PackStatus.UNREADABLE
        }
        val status = when {
            opened.any { it.status == PackStatus.HYBRID } -> PackStatus.HYBRID
            opened.any { it.status == PackStatus.KEYWORD_SCAN_NO_EMBEDDER } -> PackStatus.KEYWORD_SCAN_NO_EMBEDDER
            opened.any { it.status == PackStatus.KEYWORD_SCAN_NO_VECTORS } -> PackStatus.KEYWORD_SCAN_NO_VECTORS
            opened.any { it.status == PackStatus.KEYWORD_SCAN_EMBED_FAILED } -> PackStatus.KEYWORD_SCAN_EMBED_FAILED
            opened.any { it.status == PackStatus.KEYWORD_ONLY_NO_EMBEDDER } -> PackStatus.KEYWORD_ONLY_NO_EMBEDDER
            opened.any { it.status == PackStatus.KEYWORD_ONLY_NO_VECTORS } -> PackStatus.KEYWORD_ONLY_NO_VECTORS
            opened.any { it.status == PackStatus.KEYWORD_ONLY_EMBED_FAILED } -> PackStatus.KEYWORD_ONLY_EMBED_FAILED
            else -> present.first().status
        }
        val detail = present.firstOrNull { it.status == status }?.detail.orEmpty()
        return PackAnswer(status, detail, passages)
    }
}
