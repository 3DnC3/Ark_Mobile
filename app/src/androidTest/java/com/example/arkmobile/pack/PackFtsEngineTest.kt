package com.example.arkmobile.pack

import android.content.Context
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.arkmobile.library.DocumentIndexDatabase
import com.example.arkmobile.library.PassageIndexRepository
import com.example.arkmobile.library.PassageText
import com.example.arkmobile.sqlite.SearchDb
import com.example.arkmobile.sqlite.SearchSqlite
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.MessageDigest

/**
 * Device checks for the bundled FTS5 engine. Every pack file here is under
 * cache. The phone's user pack is not opened. The core pack is read and then
 * checked unchanged.
 */
@RunWith(AndroidJUnit4::class)
class PackFtsEngineTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val report = StringBuilder()

    @Before
    fun resetEngine() {
        SearchSqlite.forceSystem = false
    }

    @After
    fun restoreEngine() {
        SearchSqlite.forceSystem = false
        val file = File(context.externalCacheDir, REPORT_NAME)
        file.appendText(report.toString())
        Log.i(TAG, report.toString())
    }

    @Test
    fun copyOfALegacyPackGainsFtsAndKeepsChunkText() {
        val legacy = File(context.cacheDir, "legacy-pack.sqlite")
        val copy = File(context.cacheDir, "legacy-pack-copy.sqlite")
        legacy.delete()
        copy.delete()
        val user = PackSearcher.userPackFile(context)
        val userLength = if (user.isFile) user.length() else -1L
        SearchSqlite.forceSystem = true
        try {
            val stored = index(legacy, "legacy-valve", "The sample valve note is a placeholder drill.")
            assertTrue(stored.indexed)
        } finally {
            SearchSqlite.forceSystem = false
        }
        assertFalse(tableExists(legacy, "chunks_fts"))
        legacy.copyTo(copy, overwrite = true)
        val before = bodies(copy)
        val found = PackSearcher.searchFile(copy, "sample valve", MISSING)
        note("migrate status=${found.status} body=${found.passages.firstOrNull()?.body}")
        assertEquals(PackStatus.KEYWORD_ONLY_NO_EMBEDDER, found.status)
        assertTrue(found.passages.first().body.contains("sample valve note"))
        assertEquals(before, bodies(copy))
        assertEquals(PackFts.READY, meta(copy, PackFts.STATE_KEY))
        assertTrue(tableExists(copy, "chunks_fts"))
        assertFalse(tableExists(legacy, "chunks_fts"))

        SearchSqlite.openOrCreate(copy).use { database ->
            database.execSQL("DROP TABLE IF EXISTS chunks_fts")
            database.execSQL(
                "INSERT OR REPLACE INTO pack_meta(key, value) VALUES ('${PackFts.STATE_KEY}', '${PackFts.BUILDING}')",
            )
        }
        val interrupted = bodies(copy)
        val resumed = PackSearcher.searchFile(copy, "sample valve", MISSING)
        note("resume status=${resumed.status} body=${resumed.passages.firstOrNull()?.body}")
        assertEquals(PackStatus.KEYWORD_ONLY_NO_EMBEDDER, resumed.status)
        assertEquals(interrupted, bodies(copy))
        assertEquals(PackFts.READY, meta(copy, PackFts.STATE_KEY))
        assertEquals(userLength, if (user.isFile) user.length() else -1L)
        legacy.delete()
        copy.delete()
    }

    @Test
    fun ftsAndScanReturnDifferentOrders() {
        val pack = File(context.cacheDir, "order-pack.sqlite")
        pack.delete()
        val longText = "The valve is mentioned once. " + "placeholder drill ".repeat(40) +
            "This is not a real procedure."
        val shortText = "The valve is here. This is not a real procedure."
        assertTrue(index(pack, "long-valve", longText).indexed)
        assertTrue(index(pack, "short-valve", shortText).indexed)
        val fts = PackSearcher.searchFile(pack, "valve", MISSING)
        SearchSqlite.forceSystem = true
        val scan = try {
            PackSearcher.searchFile(pack, "valve", MISSING)
        } finally {
            SearchSqlite.forceSystem = false
        }
        val ftsOrder = order(fts)
        val scanOrder = order(scan)
        note("fts status=${fts.status} order=$ftsOrder")
        note("scan status=${scan.status} order=$scanOrder")
        assertEquals(PackStatus.KEYWORD_ONLY_NO_EMBEDDER, fts.status)
        assertEquals(PackStatus.KEYWORD_SCAN_NO_EMBEDDER, scan.status)
        assertTrue(fts.passages.first().body.contains("is here"))
        assertTrue(scan.passages.first().body.contains("mentioned once"))
        assertFalse(ftsOrder == scanOrder)
        pack.delete()
    }

    @Test
    fun corePackSearchUsesFtsAndDoesNotChangeTheFile() {
        val core = PackSearcher.packFile(context)
        assertTrue("Missing core pack at ${core.absolutePath}", core.isFile)
        val length = core.length()
        val hash = sha256(core)
        val found = PackSearcher.searchFile(core, "placeholder alpha signal", MISSING)
        note(
            "core length=$length hash=$hash status=${found.status} " +
                "detail=${found.detail} body=${found.passages.firstOrNull()?.body}",
        )
        assertEquals(
            "status=${found.status} detail=${found.detail}",
            PackStatus.KEYWORD_ONLY_NO_EMBEDDER,
            found.status,
        )
        assertTrue(found.passages.first().body.contains("PLACEHOLDER alpha signal"))
        assertEquals(length, core.length())
        assertEquals(hash, sha256(core))
        assertEquals(45056L, length)
    }

    @Test
    fun libraryIndexUsesFtsPastTheScanCapAndResumes() {
        val dir = File(context.cacheDir, "library-fts")
        dir.deleteRecursively()
        val repository = PassageIndexRepository(context, dir)
        try {
            repeat(210) { index ->
                repository.replace(
                    "docs/valve-$index.txt",
                    "valve-$index.txt",
                    listOf(
                        PassageText.Draft(
                            "valve-$index.txt",
                            1,
                            "Note",
                            "placeholder valve drill $index. This is not a real procedure.",
                            0,
                        ),
                    ),
                    10L,
                    10L,
                )
            }
            val hits = repository.search(listOf("valve"), limit = 210, perFile = 2)
            note("library fts hits=${hits.size}")
            assertEquals(210, hits.size)
        } finally {
            repository.close()
        }
        val databaseFile = File(dir, "databases/${DocumentIndexDatabase.DATABASE_NAME}")
        val before = passageCount(databaseFile)
        assertEquals("fts5", libraryMode(databaseFile))
        SearchSqlite.openOrCreate(databaseFile).use { database ->
            assertEquals("requery", database.engineName)
            database.execSQL("DROP TABLE IF EXISTS ${DocumentIndexDatabase.TABLE_PASSAGES_FTS}")
            database.execSQL(
                "INSERT OR REPLACE INTO ${DocumentIndexDatabase.TABLE_INDEX_META}(key, value) " +
                    "VALUES ('${DocumentIndexDatabase.META_PASSAGE_SEARCH}', " +
                    "'${DocumentIndexDatabase.PASSAGE_SEARCH_BUILDING}')",
            )
        }
        val resumed = PassageIndexRepository(context, dir)
        try {
            val hits = resumed.search(listOf("valve"), limit = 5, perFile = 2)
            assertTrue(hits.isNotEmpty())
        } finally {
            resumed.close()
        }
        assertEquals(before, passageCount(databaseFile))
        assertEquals("fts5", libraryMode(databaseFile))
        dir.deleteRecursively()
    }

    @Test
    fun forcedSystemLibraryStillFindsPassages() {
        val dir = File(context.cacheDir, "library-scan")
        dir.deleteRecursively()
        SearchSqlite.forceSystem = true
        try {
            val repository = PassageIndexRepository(context, dir)
            try {
                repository.replace(
                    "docs/valve.txt",
                    "valve.txt",
                    listOf(
                        PassageText.Draft(
                            "valve.txt",
                            1,
                            "Note",
                            "placeholder valve drill. This is not a real procedure.",
                            0,
                        ),
                    ),
                    10L,
                    10L,
                )
                val hits = repository.search(listOf("valve"), limit = 5)
                note("library scan hits=${hits.size}")
                assertEquals(1, hits.size)
            } finally {
                repository.close()
            }
            val databaseFile = File(dir, "databases/${DocumentIndexDatabase.DATABASE_NAME}")
            SearchSqlite.openReadOnly(databaseFile.absolutePath).use { database ->
                note("forced library engine=${database.engineName} mode=${modeOf(database)}")
                assertEquals("android.database.sqlite", database.engineName)
                assertEquals(DocumentIndexDatabase.PASSAGE_SEARCH_SCAN, modeOf(database))
            }
        } finally {
            SearchSqlite.forceSystem = false
        }
        dir.deleteRecursively()
    }

    @Test
    fun settingsAndOtherDatabasesStayOnPlatformSqlite() {
        val prefs = context.getSharedPreferences("ark_mobile_prefs", Context.MODE_PRIVATE)
        note("settings class=${prefs.javaClass.name}")
        assertTrue(prefs.javaClass.name.startsWith("android.app."))

        val probe = File(context.cacheDir, "platform-probe.sqlite")
        probe.delete()
        android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(probe, null).use { database ->
            note("platform class=${database.javaClass.name}")
            assertEquals("android.database.sqlite.SQLiteDatabase", database.javaClass.name)
            database.execSQL("CREATE TABLE kept (id INTEGER PRIMARY KEY)")
        }
        probe.delete()

        val bundled = File(context.cacheDir, "bundled-probe.sqlite")
        bundled.delete()
        SearchSqlite.openOrCreate(bundled).use { database ->
            note("bundled engine=${database.engineName}")
            assertEquals("requery", database.engineName)
            database.execSQL("CREATE VIRTUAL TABLE probe USING fts5(body)")
        }
        bundled.delete()

        for (name in listOf("bible_user.db", "ark_comms.db")) {
            val file = context.getDatabasePath(name)
            note("$name exists=${file.isFile}")
            if (!file.isFile) continue
            android.database.sqlite.SQLiteDatabase.openDatabase(
                file.path,
                null,
                android.database.sqlite.SQLiteDatabase.OPEN_READONLY,
            ).use { database ->
                note("$name class=${database.javaClass.name}")
                assertEquals("android.database.sqlite.SQLiteDatabase", database.javaClass.name)
            }
        }
    }

    private fun index(pack: File, documentId: String, text: String) = PackImporter.index(
        packFile = pack,
        embedder = MISSING,
        documentId = documentId,
        title = "Sample",
        sourceName = "$documentId.txt",
        source = "placeholder://$documentId",
        extracted = "[Page 1 - Note]\n$text",
    )

    private fun bodies(file: File): List<String> =
        SearchSqlite.openReadOnly(file.absolutePath).use { database ->
            database.rawQuery("SELECT body FROM chunks ORDER BY chunk_id", null).use { cursor ->
                val rows = mutableListOf<String>()
                while (cursor.moveToNext()) rows += cursor.getString(0)
                rows
            }
        }

    private fun tableExists(file: File, name: String): Boolean =
        SearchSqlite.openReadOnly(file.absolutePath).use { database ->
            database.rawQuery(
                "SELECT 1 FROM sqlite_master WHERE name = ? AND type = 'table'",
                arrayOf(name),
            ).use { it.moveToFirst() }
        }

    private fun meta(file: File, key: String): String? =
        SearchSqlite.openReadOnly(file.absolutePath).use { database ->
            database.rawQuery("SELECT value FROM pack_meta WHERE key = ?", arrayOf(key)).use { cursor ->
                if (!cursor.moveToFirst()) null else cursor.getString(0)
            }
        }

    private fun passageCount(file: File): Int =
        SearchSqlite.openReadOnly(file.absolutePath).use { database ->
            database.rawQuery("SELECT COUNT(*) FROM ${DocumentIndexDatabase.TABLE_PASSAGES}", null).use { cursor ->
                if (!cursor.moveToFirst()) 0 else cursor.getInt(0)
            }
        }

    private fun libraryMode(file: File): String? =
        SearchSqlite.openReadOnly(file.absolutePath).use { modeOf(it) }

    private fun modeOf(database: SearchDb): String? =
        database.rawQuery(
            "SELECT value FROM ${DocumentIndexDatabase.TABLE_INDEX_META} WHERE key = ?",
            arrayOf(DocumentIndexDatabase.META_PASSAGE_SEARCH),
        ).use { cursor ->
            if (!cursor.moveToFirst()) null else cursor.getString(0)
        }

    private fun order(answer: PackAnswer): String =
        answer.passages.joinToString(" | ") { "${it.chunkId}:${it.body.take(48)}" }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun note(line: String) {
        report.append(line).append('\n')
    }

    private companion object {
        const val TAG = "PackFtsEngineTest"
        const val REPORT_NAME = "pack-fts-engine-report.txt"
        val MISSING = object : PassageEmbedder {
            override fun isInstalled() = false
            override fun embedQuery(text: String): FloatArray? = null
            override fun embedPassage(text: String): FloatArray? = null
        }
    }
}
