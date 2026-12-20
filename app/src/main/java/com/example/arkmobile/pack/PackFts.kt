package com.example.arkmobile.pack

import android.content.ContentValues
import android.database.SQLException
import com.example.arkmobile.sqlite.SearchDb
import com.example.arkmobile.sqlite.SearchSqlite
import java.io.File

/**
 * Builds `chunks_fts` for a pack that does not have one. A pack that already
 * has the table, including the sample core pack, is left unchanged.
 * `chunks` rows are never deleted. `pack_meta.fts_state` is `building` until
 * the build finishes, then `ready`, so an interrupted build can resume.
 */
internal object PackFts {
    const val STATE_KEY = "fts_state"
    const val BUILDING = "building"
    const val READY = "ready"

    /**
     * Looks with a read-only connection. Opens read-write only when
     * `chunks_fts` is missing or [STATE_KEY] is [BUILDING].
     * A file that cannot be read is left untouched.
     */
    fun ensureIfMissing(file: File) {
        if (!file.isFile) return
        val build = try {
            SearchSqlite.openReadOnly(file.absolutePath).use { needsBuild(it) }
        } catch (_: Exception) {
            return
        }
        if (!build) return
        SearchSqlite.openOrCreate(file).use { ensure(it) }
    }

    fun ensure(database: SearchDb) {
        if (!needsBuild(database)) return
        if (!SearchSqlite.ftsAvailable()) {
            clearState(database)
            return
        }
        setState(database, BUILDING)
        try {
            database.beginTransaction()
            try {
                database.execSQL("DROP TRIGGER IF EXISTS chunks_ai")
                database.execSQL("DROP TRIGGER IF EXISTS chunks_ad")
                database.execSQL("DROP TRIGGER IF EXISTS chunks_au")
                database.execSQL("DROP TABLE IF EXISTS chunks_fts")
                database.execSQL(CREATE_FTS)
                database.execSQL(TRIGGER_INSERT)
                database.execSQL(TRIGGER_DELETE)
                database.execSQL(TRIGGER_UPDATE)
                database.execSQL("INSERT INTO chunks_fts(chunks_fts) VALUES('rebuild')")
                setState(database, READY)
                database.setTransactionSuccessful()
            } finally {
                database.endTransaction()
            }
        } catch (error: SQLException) {
            if ("no such module: fts5" in error.message.orEmpty()) {
                clearState(database)
            } else {
                throw error
            }
        }
    }

    private fun needsBuild(database: SearchDb): Boolean {
        if (!tableExists(database, "chunks")) return false
        val hasFts = tableExists(database, "chunks_fts")
        val state = meta(database, STATE_KEY)
        if (hasFts && state != BUILDING) return false
        return true
    }

    private fun setState(database: SearchDb, value: String) {
        val values = ContentValues().apply {
            put("key", STATE_KEY)
            put("value", value)
        }
        database.insertWithOnConflict("pack_meta", null, values, SearchDb.CONFLICT_REPLACE)
    }

    private fun clearState(database: SearchDb) {
        if (!tableExists(database, "pack_meta")) return
        database.delete("pack_meta", "key = ?", arrayOf(STATE_KEY))
    }

    private fun meta(database: SearchDb, key: String): String? {
        if (!tableExists(database, "pack_meta")) return null
        return database.rawQuery("SELECT value FROM pack_meta WHERE key = ?", arrayOf(key)).use { cursor ->
            if (!cursor.moveToFirst()) null else cursor.getString(0)
        }
    }

    private fun tableExists(database: SearchDb, name: String): Boolean =
        database.rawQuery(
            "SELECT 1 FROM sqlite_master WHERE name = ? AND type = 'table'",
            arrayOf(name),
        ).use { it.moveToFirst() }

    private val CREATE_FTS =
        """
        CREATE VIRTUAL TABLE chunks_fts USING fts5(
            body,
            section_title,
            source_name,
            content='chunks',
            content_rowid='chunk_id',
            tokenize='unicode61'
        )
        """.trimIndent()

    private val TRIGGER_INSERT =
        """
        CREATE TRIGGER chunks_ai AFTER INSERT ON chunks BEGIN
            INSERT INTO chunks_fts(rowid, body, section_title, source_name)
            VALUES (new.chunk_id, new.body, new.section_title, new.source_name);
        END
        """.trimIndent()

    private val TRIGGER_DELETE =
        """
        CREATE TRIGGER chunks_ad AFTER DELETE ON chunks BEGIN
            INSERT INTO chunks_fts(chunks_fts, rowid, body, section_title, source_name)
            VALUES ('delete', old.chunk_id, old.body, old.section_title, old.source_name);
        END
        """.trimIndent()

    private val TRIGGER_UPDATE =
        """
        CREATE TRIGGER chunks_au AFTER UPDATE ON chunks BEGIN
            INSERT INTO chunks_fts(chunks_fts, rowid, body, section_title, source_name)
            VALUES ('delete', old.chunk_id, old.body, old.section_title, old.source_name);
            INSERT INTO chunks_fts(rowid, body, section_title, source_name)
            VALUES (new.chunk_id, new.body, new.section_title, new.source_name);
        END
        """.trimIndent()
}
