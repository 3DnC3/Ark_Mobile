package com.example.arkmobile.pack

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.arkmobile.sqlite.SearchSqlite
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.sqrt

/**
 * Pack replacement and one real embedder session. Pack files live under
 * cache. The phone's core pack and user pack are not written.
 */
@RunWith(AndroidJUnit4::class)
class PackDeliveryDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private var coreLength = -1L
    private var coreHash = ""
    private var userExisted = false
    private var userLength = -1L

    @Before
    fun rememberPacks() {
        val core = PackSearcher.packFile(context)
        assertTrue("Missing core pack at ${core.absolutePath}", core.isFile)
        coreLength = core.length()
        coreHash = FileDigest.sha256(core)
        val user = PackSearcher.userPackFile(context)
        userExisted = user.isFile
        userLength = if (userExisted) user.length() else -1L
    }

    @After
    fun packsStayUntouched() {
        val core = PackSearcher.packFile(context)
        assertEquals(coreLength, core.length())
        assertEquals(coreHash, FileDigest.sha256(core))
        val user = PackSearcher.userPackFile(context)
        assertEquals(userExisted, user.isFile)
        if (userExisted) assertEquals(userLength, user.length())
    }

    @Test
    fun rejectedPackAndTightSpaceLeaveTheInstalledPack() {
        val root = File(context.cacheDir, "phase5-pack-reject")
        root.deleteRecursively()
        val good = File(root, "good.sqlite")
        val other = File(root, "other.sqlite")
        val bad = File(root, "bad.sqlite")
        assertTrue(index(good, "The sample valve note is a placeholder drill.").indexed)
        assertTrue(index(other, "The other sample valve note is a placeholder drill.").indexed)
        good.copyTo(bad, overwrite = true)
        SearchSqlite.openOrCreate(bad).use { database ->
            database.execSQL(
                "UPDATE pack_meta SET value = ? WHERE key = ?",
                arrayOf("other/model", "embedding_model_name"),
            )
        }
        val installRoot = File(root, "app")
        val installed = PackSideload.install(installRoot, good, Long.MAX_VALUE)
        assertEquals("The manual pack is installed.", installed)
        val destination = File(installRoot, EmbedderContract.PACK_FILE)
        val before = destination.readBytes()
        val rejected = PackSideload.install(installRoot, bad, Long.MAX_VALUE)
        assertTrue(rejected, rejected.contains("other/model"))
        assertTrue(rejected.contains("left as it is"))
        assertArrayEquals(before, destination.readBytes())
        val blocked = PackSideload.install(installRoot, other, 0L)
        assertTrue(blocked, blocked.contains("free space"))
        assertArrayEquals(before, destination.readBytes())
        val found = PackSearcher.searchFile(destination, "sample valve", absent())
        assertEquals(PackStatus.KEYWORD_ONLY_NO_EMBEDDER, found.status)
        assertTrue(found.passages.first().body.contains("sample valve note"))
    }

    @Test
    fun backfillKeepsChunkTextAndWaitsForEveryVector() {
        val pack = File(context.cacheDir, "phase5-backfill.sqlite")
        pack.delete()
        val indexed = index(pack, "The sample valve note is a placeholder drill.")
        assertTrue(indexed.indexed)
        assertTrue(indexed.message.contains("not installed"))
        val before = bodies(pack)
        val skipped = PackImporter.backfillVectors(pack, absent())
        assertTrue(skipped.contains("not installed"))
        assertEquals(before, bodies(pack))
        assertEquals("0", meta(pack, "embeddings_ready"))

        val stalled = PackImporter.backfillVectors(pack, object : PassageEmbedder {
            override fun isInstalled() = true
            override fun embedQuery(text: String): FloatArray? = null
            override fun embedPassage(text: String): FloatArray? = null
        })
        assertTrue(stalled, stalled.contains("missing"))
        assertEquals(before, bodies(pack))
        assertEquals("0", meta(pack, "embeddings_ready"))

        val filled = PackImporter.backfillVectors(pack, object : PassageEmbedder {
            override fun isInstalled() = true
            override fun embedQuery(text: String) = unitVector()
            override fun embedPassage(text: String) = unitVector()
        })
        assertTrue(filled, filled.contains("ready"))
        assertEquals(before, bodies(pack))
        assertEquals("1", meta(pack, "embeddings_ready"))
    }

    @Test
    fun sideloadedEmbedderReturnsAUnitClsVector() {
        val sourceDir = File(context.externalCacheDir, "phase5-source")
        val model = File(sourceDir, "model_uint8.onnx")
        val vocab = File(sourceDir, "vocab.txt")
        assertTrue(
            "Missing ${model.absolutePath} or ${vocab.absolutePath}",
            model.isFile && vocab.isFile,
        )
        val root = File(context.cacheDir, "phase5-embed")
        root.deleteRecursively()
        val modelOnly = EmbedderFiles.stage(root, EmbedderFiles.model, model, Long.MAX_VALUE)
        assertFalse(modelOnly, EmbedderFiles.isActive(root))
        assertTrue(modelOnly.contains("vocab"))
        val pair = EmbedderFiles.stage(root, EmbedderFiles.vocab, vocab, Long.MAX_VALUE)
        assertTrue(pair, EmbedderFiles.isActive(root))
        val vector = OnnxPassageEmbedder(root).embedPassage(
            "The valve is here. This is not a real procedure.",
        )
        assertNotNull(vector)
        assertEquals(384, vector!!.size)
        var sum = 0.0
        for (value in vector) {
            assertTrue(value.isFinite())
            sum += value.toDouble() * value.toDouble()
        }
        assertEquals(1.0, sqrt(sum), 0.01)
        root.deleteRecursively()
        assertFalse(EmbedderFiles.isActive(root))
    }

    private fun index(pack: File, text: String) = PackImporter.index(
        packFile = pack,
        embedder = absent(),
        documentId = "phase5-valve",
        title = "Placeholder",
        sourceName = "placeholder.txt",
        source = "file",
        extracted = text,
    )

    private fun absent() = object : PassageEmbedder {
        override fun isInstalled() = false
        override fun embedQuery(text: String): FloatArray? = null
        override fun embedPassage(text: String): FloatArray? = null
    }

    private fun unitVector(): FloatArray {
        val values = FloatArray(EmbedderContract.DIMENSION)
        values[0] = 1f
        return values
    }

    private fun bodies(file: File): List<String> {
        SearchSqlite.openReadOnly(file.absolutePath).use { database ->
            return database.rawQuery("SELECT body FROM chunks ORDER BY chunk_id", null).use { cursor ->
                val rows = mutableListOf<String>()
                while (cursor.moveToNext()) rows += cursor.getString(0)
                rows
            }
        }
    }

    private fun meta(file: File, key: String): String? {
        SearchSqlite.openReadOnly(file.absolutePath).use { database ->
            return database.rawQuery(
                "SELECT value FROM pack_meta WHERE key = ?",
                arrayOf(key),
            ).use { cursor ->
                if (!cursor.moveToFirst()) null else cursor.getString(0)
            }
        }
    }
}
