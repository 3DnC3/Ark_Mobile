package com.example.arkmobile.pack

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import com.example.arkmobile.document.DocumentSection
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
                    database.insertWithOnConflict("pack_meta", null, health, SQLiteDatabase.CONFLICT_REPLACE)
                }
                val chunks = count(database, "chunks")
                val vectors = count(database, "embeddings")
                val ready = if (embedder.isInstalled() && chunks > 0 && vectors == chunks) "1" else "0"
                val readyRow = ContentValues().apply {
                    put("key", "embeddings_ready")
                    put("value", ready)
                }
                database.insertWithOnConflict("pack_meta", null, readyRow, SQLiteDatabase.CONFLICT_REPLACE)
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

    private fun deleteDocument(database: SQLiteDatabase, documentId: String) {
        database.execSQL(
            "DELETE FROM embeddings WHERE chunk_id IN (SELECT chunk_id FROM chunks WHERE document_id = ?)",
            arrayOf(documentId),
        )
        database.execSQL("DELETE FROM chunks WHERE document_id = ?", arrayOf(documentId))
        database.execSQL("DELETE FROM documents WHERE document_id = ?", arrayOf(documentId))
        database.execSQL("DELETE FROM pack_meta WHERE key = ?", arrayOf(healthKey(documentId)))
    }

    private fun open(packFile: File): SQLiteDatabase {
        packFile.parentFile?.mkdirs()
        val database = SQLiteDatabase.openOrCreateDatabase(packFile, null)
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
        ensureFts(database)
        return database
    }

    private fun ensureIdentity(database: SQLiteDatabase) {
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
            database.insertWithOnConflict("pack_meta", null, values, SQLiteDatabase.CONFLICT_IGNORE)
        }
        val ready = ContentValues().apply {
            put("key", "embeddings_ready")
            put("value", "0")
        }
        database.insertWithOnConflict("pack_meta", null, ready, SQLiteDatabase.CONFLICT_IGNORE)
    }

    private fun ensureFts(database: SQLiteDatabase) {
        if (hasFts(database)) return
        try {
            database.execSQL(
                """
                CREATE VIRTUAL TABLE IF NOT EXISTS chunks_fts USING fts5(
                    body,
                    section_title,
                    source_name,
                    content='chunks',
                    content_rowid='chunk_id',
                    tokenize='unicode61'
                )
                """.trimIndent(),
            )
            database.execSQL(
                """
                CREATE TRIGGER IF NOT EXISTS chunks_ai AFTER INSERT ON chunks BEGIN
                    INSERT INTO chunks_fts(rowid, body, section_title, source_name)
                    VALUES (new.chunk_id, new.body, new.section_title, new.source_name);
                END
                """.trimIndent(),
            )
            database.execSQL(
                """
                CREATE TRIGGER IF NOT EXISTS chunks_ad AFTER DELETE ON chunks BEGIN
                    INSERT INTO chunks_fts(chunks_fts, rowid, body, section_title, source_name)
                    VALUES ('delete', old.chunk_id, old.body, old.section_title, old.source_name);
                END
                """.trimIndent(),
            )
            database.execSQL(
                """
                CREATE TRIGGER IF NOT EXISTS chunks_au AFTER UPDATE ON chunks BEGIN
                    INSERT INTO chunks_fts(chunks_fts, rowid, body, section_title, source_name)
                    VALUES ('delete', old.chunk_id, old.body, old.section_title, old.source_name);
                    INSERT INTO chunks_fts(rowid, body, section_title, source_name)
                    VALUES (new.chunk_id, new.body, new.section_title, new.source_name);
                END
                """.trimIndent(),
            )
        } catch (_: SQLiteException) {
            // This phone's SQLite has no FTS5 module. Search scans the chunks table.
        }
    }

    private fun hasFts(database: SQLiteDatabase): Boolean =
        database.rawQuery(
            "SELECT 1 FROM sqlite_master WHERE name = 'chunks_fts' AND type = 'table'",
            null,
        ).use { it.moveToFirst() }

    private fun count(database: SQLiteDatabase, table: String): Int =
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
