package com.example.arkmobile.pack

import android.content.ContentValues
import com.example.arkmobile.document.DocumentSection
import com.example.arkmobile.sqlite.SearchDb
import com.example.arkmobile.sqlite.SearchSqlite
import com.example.arkmobile.document.SectionSink
import com.example.arkmobile.document.extractors.EpubBookParser
import com.example.arkmobile.library.PassageText
import java.io.File

/**
 * Writes one imported manual into the user pack. The core pack is left alone.
 * Vectors are stored only when the embedder file is installed.
 */
object PackImporter {
    data class Result(
        val indexed: Boolean,
        val message: String,
        val chunkCount: Int,
        val score: Int,
    )

    private val gate = Any()

    fun index(
        packFile: File,
        embedder: PassageEmbedder,
        documentId: String,
        title: String,
        sourceName: String,
        source: String,
        extracted: String,
    ): Result = synchronized(gate) {
        val plan = PackIndexPlan.plan(sourceName, extracted)
        if (!plan.usable) {
            removeDocument(packFile, documentId)
            return Result(false, plan.message, 0, plan.score)
        }
        val database = open(packFile)
        try {
            database.beginTransaction()
            try {
                deleteDocument(database, documentId)
                val document = ContentValues().apply {
                    put("document_id", documentId)
                    put("title", title)
                    put("source_name", sourceName)
                    put("source", source)
                }
                database.insertOrThrow("documents", null, document)
                for (chunk in plan.chunks) {
                    val values = ContentValues().apply {
                        put("document_id", documentId)
                        put("source_name", sourceName)
                        if (chunk.pageNumber == null) putNull("page_number") else put("page_number", chunk.pageNumber)
                        put("section_title", chunk.sectionTitle)
                        put("body", chunk.body)
                        put("ordinal", chunk.ordinal)
                        put("kind", chunk.kind)
                    }
                    val chunkId = database.insertOrThrow("chunks", null, values)
                    if (embedder.isInstalled()) {
                        val vector = embedder.embedPassage(chunk.body) ?: continue
                        val blob = ContentValues().apply {
                            put("chunk_id", chunkId)
                            put("vector", floatsToBlob(vector))
                        }
                        database.insertOrThrow("embeddings", null, blob)
                    }
                }
                if (plan.message.isNotBlank()) {
                    val health = ContentValues().apply {
                        put("key", healthKey(documentId))
                        put("value", "Text health ${plan.score}. ${plan.message}")
                    }
                    database.insertWithOnConflict("pack_meta", null, health, SearchDb.CONFLICT_REPLACE)
                }
                val chunks = count(database, "chunks")
                val vectors = count(database, "embeddings")
                val ready = if (embedder.isInstalled() && chunks > 0 && vectors == chunks) "1" else "0"
                val readyRow = ContentValues().apply {
                    put("key", "embeddings_ready")
                    put("value", ready)
                }
                database.insertWithOnConflict("pack_meta", null, readyRow, SearchDb.CONFLICT_REPLACE)
                database.setTransactionSuccessful()
            } finally {
                database.endTransaction()
            }
        } finally {
            database.close()
        }
        val vectorNote = if (!embedder.isInstalled()) {
            " Similar-passage vectors were not built because the embedder file is not installed."
        } else {
            ""
        }
        val warning = if (plan.message.isBlank()) "" else " ${plan.message}"
        return Result(
            indexed = true,
            message = "Added ${plan.chunks.size} passages from $sourceName to manual search.$warning$vectorNote",
            chunkCount = plan.chunks.size,
            score = plan.score,
        )
    }

    /**
     * Fills embedding rows for chunks that do not have one. Chunk text is not
     * deleted. embeddings_ready becomes 1 only when every chunk has a vector.
     */
    fun backfillVectors(packFile: File, embedder: PassageEmbedder): String = synchronized(gate) {
        if (!packFile.isFile) return "No imported manual pack is on this device."
        if (!embedder.isInstalled()) {
            return "Similar-passage vectors were not built because the embedder file is not installed."
        }
        val database = open(packFile)
        try {
            database.beginTransaction()
            try {
                val missing = mutableListOf<Pair<Long, String>>()
                database.rawQuery(
                    """
                    SELECT c.chunk_id, c.body FROM chunks c
                    LEFT JOIN embeddings e ON e.chunk_id = c.chunk_id
                    WHERE e.chunk_id IS NULL
                    ORDER BY c.chunk_id
                    """.trimIndent(),
                    null,
                ).use { cursor ->
                    while (cursor.moveToNext()) {
                        missing += cursor.getLong(0) to cursor.getString(1)
                    }
                }
                for ((chunkId, body) in missing) {
                    val vector = embedder.embedPassage(body) ?: break
                    val blob = ContentValues().apply {
                        put("chunk_id", chunkId)
                        put("vector", floatsToBlob(vector))
                    }
                    database.insertOrThrow("embeddings", null, blob)
                }
                val chunks = count(database, "chunks")
                val uncovered = database.rawQuery(
                    """
                    SELECT COUNT(*) FROM chunks c
                    WHERE NOT EXISTS (
                        SELECT 1 FROM embeddings e WHERE e.chunk_id = c.chunk_id
                    )
                    """.trimIndent(),
                    null,
                ).use { cursor ->
                    if (!cursor.moveToFirst()) chunks else cursor.getInt(0)
                }
                val ready = if (chunks > 0 && uncovered == 0) "1" else "0"
                val readyRow = ContentValues().apply {
                    put("key", "embeddings_ready")
                    put("value", ready)
                }
                database.insertWithOnConflict("pack_meta", null, readyRow, SearchDb.CONFLICT_REPLACE)
                database.setTransactionSuccessful()
                when {
                    chunks == 0 -> "No imported passages are waiting for vectors."
                    uncovered == 0 -> "Passage vectors are ready for $chunks imported passages."
                    else -> "Passage vectors are still missing for $uncovered of $chunks imported passages."
                }
            } finally {
                database.endTransaction()
            }
        } finally {
            database.close()
        }
    }

    fun epubText(file: File): String? = runCatching {
        val parsed = EpubBookParser.parse(file.inputStream())
        val text = StringBuilder()
        for ((index, chapter) in parsed.book.chapters.withIndex()) {
            val bytes = parsed.entries[chapter.href] ?: continue
            val html = String(bytes, Charsets.UTF_8)
            val prose = EpubBookParser.chapterText(HtmlTables.withoutTables(html).toByteArray(Charsets.UTF_8))
            if (prose.isNotBlank()) {
                text.append(SectionSink.formatSection(DocumentSection(index, chapter.title, null, prose)))
                text.append("\n\n")
            }
            for (cell in HtmlTables.cells(html)) {
                val grid = "| ${cell.header.replace("|", "/")} |\n| ${cell.text.replace("|", "/")} |"
                val section = DocumentSection(index, chapter.title, null, grid)
                text.append(SectionSink.formatSection(section))
                text.append("\n\n")
            }
        }
        text.toString().take(PassageText.MAX_READ_CHARS).ifBlank { null }
    }.getOrNull()

    private fun removeDocument(packFile: File, documentId: String) {
        if (!packFile.isFile) return
        val database = open(packFile)
        try {
            database.beginTransaction()
            try {
                deleteDocument(database, documentId)
                database.setTransactionSuccessful()
            } finally {
                database.endTransaction()
            }
        } finally {
            database.close()
        }
    }

    private fun deleteDocument(database: SearchDb, documentId: String) {
        database.execSQL(
            "DELETE FROM embeddings WHERE chunk_id IN (SELECT chunk_id FROM chunks WHERE document_id = ?)",
            arrayOf(documentId),
        )
        database.execSQL("DELETE FROM chunks WHERE document_id = ?", arrayOf(documentId))
        database.execSQL("DELETE FROM documents WHERE document_id = ?", arrayOf(documentId))
        database.execSQL("DELETE FROM pack_meta WHERE key = ?", arrayOf(healthKey(documentId)))
    }

    private fun open(packFile: File): SearchDb {
        packFile.parentFile?.mkdirs()
        val database = SearchSqlite.openOrCreate(packFile)
        database.execSQL("PRAGMA user_version = 1")
        database.execSQL(
            """
            CREATE TABLE IF NOT EXISTS pack_meta (
                key TEXT PRIMARY KEY,
                value TEXT NOT NULL
            )
            """.trimIndent(),
        )
        database.execSQL(
            """
            CREATE TABLE IF NOT EXISTS documents (
                document_id TEXT PRIMARY KEY,
                title TEXT NOT NULL,
                source_name TEXT NOT NULL,
                source TEXT NOT NULL
            )
            """.trimIndent(),
        )
        database.execSQL(
            """
            CREATE TABLE IF NOT EXISTS chunks (
                chunk_id INTEGER PRIMARY KEY,
                document_id TEXT NOT NULL REFERENCES documents(document_id),
                source_name TEXT NOT NULL,
                page_number INTEGER,
                section_title TEXT NOT NULL DEFAULT '',
                body TEXT NOT NULL,
                ordinal INTEGER NOT NULL,
                kind TEXT NOT NULL DEFAULT 'passage'
            )
            """.trimIndent(),
        )
        database.execSQL(
            """
            CREATE TABLE IF NOT EXISTS embeddings (
                chunk_id INTEGER PRIMARY KEY REFERENCES chunks(chunk_id),
                vector BLOB NOT NULL
            )
            """.trimIndent(),
        )
        ensureIdentity(database)
        PackFts.ensure(database)
        return database
    }

    private fun ensureIdentity(database: SearchDb) {
        val identity = listOf(
            "pack_version" to EmbedderContract.PACK_VERSION,
            "embedding_model_name" to EmbedderContract.MODEL_NAME,
            "embedding_model_version" to EmbedderContract.MODEL_VERSION,
            "embedding_dimension" to EmbedderContract.DIMENSION.toString(),
            "tokenizer" to EmbedderContract.TOKENIZER,
            "pooling" to EmbedderContract.POOLING,
            "normalization" to EmbedderContract.NORMALIZATION,
            "query_prefix" to EmbedderContract.QUERY_PREFIX,
            "max_sequence_length" to EmbedderContract.MAX_SEQUENCE_LENGTH.toString(),
        )
        for ((key, value) in identity) {
            val values = ContentValues().apply {
                put("key", key)
                put("value", value)
            }
            database.insertWithOnConflict("pack_meta", null, values, SearchDb.CONFLICT_IGNORE)
        }
        val ready = ContentValues().apply {
            put("key", "embeddings_ready")
            put("value", "0")
        }
        database.insertWithOnConflict("pack_meta", null, ready, SearchDb.CONFLICT_IGNORE)
    }

    private fun count(database: SearchDb, table: String): Int =
        database.rawQuery("SELECT COUNT(*) FROM $table", null).use { cursor ->
            if (!cursor.moveToFirst()) 0 else cursor.getInt(0)
        }

    private fun floatsToBlob(values: FloatArray): ByteArray {
        val bytes = ByteArray(values.size * 4)
        for (index in values.indices) {
            val bits = values[index].toRawBits()
            bytes[index * 4] = bits.toByte()
            bytes[index * 4 + 1] = (bits shr 8).toByte()
            bytes[index * 4 + 2] = (bits shr 16).toByte()
            bytes[index * 4 + 3] = (bits shr 24).toByte()
        }
        return bytes
    }

    private fun healthKey(documentId: String) = "health:$documentId"
}
