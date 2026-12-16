package com.example.arkmobile.synthesize

import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.arkmobile.pack.FileDigest
import com.example.arkmobile.pack.PackPassage
import com.example.arkmobile.pack.PackSearcher
import com.example.arkmobile.storage.StorageCapacity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * One answer from the published GGUF. The sample core pack is only read.
 * The model file is left installed when this passes.
 */
@RunWith(AndroidJUnit4::class)
class AnswerModelDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private var coreLength = -1L
    private var coreHash = ""

    @Before
    fun rememberCore() {
        val core = PackSearcher.packFile(context)
        assertTrue(core.isFile)
        coreLength = core.length()
        coreHash = FileDigest.sha256(core)
    }

    @After
    fun coreStays() {
        val core = PackSearcher.packFile(context)
        assertEquals(coreLength, core.length())
        assertEquals(coreHash, FileDigest.sha256(core))
    }

    @Test
    fun publishedModelAnswersFromThePlaceholderPassage() {
        val root = requireNotNull(context.getExternalFilesDir(null))
        if (!AnswerModelFiles.isActive(root)) {
            val source = File(context.externalCacheDir, "phase6-source/${AnswerModelPolicy.FILE_NAME}")
            assertTrue("Missing ${source.absolutePath}", source.isFile && source.length() == AnswerModelPolicy.BYTES)
            val incoming = com.example.arkmobile.pack.CheckedReplace.incomingFile(AnswerModelFiles.finalFile(root))
            source.copyTo(incoming, overwrite = true)
            val usable = requireNotNull(StorageCapacity.forDirectory(root)).usableBytes
            val message = AnswerModelFiles.activate(root, usable, allowLarge = false, totalRam = Long.MAX_VALUE)
            Log.i(TAG, message)
            assertTrue(message, AnswerModelFiles.isActive(root))
        }
        val started = SystemClock.elapsedRealtime()
        val result = LlamaPassageSynthesizer.answer(
            context,
            "sample valve",
            listOf(
                PackPassage(
                    chunkId = 1,
                    sourceName = "placeholder.txt",
                    source = "placeholder.txt",
                    pageNumber = null,
                    sectionTitle = "",
                    body = "The sample valve note is a placeholder drill. This is not a real procedure.",
                    score = 1.0,
                ),
            ),
        )
        Log.i(TAG, "answerMs=${SystemClock.elapsedRealtime() - started} noteBlank=${result.note.isBlank()} chars=${result.answer.length}")
        assertTrue(result.note, result.note.isBlank())
        assertTrue(result.answer.isNotBlank())
        assertFalse(result.answer.contains("<think>"))
        LlamaPassageSynthesizer.unload("test")
    }

    private companion object {
        const val TAG = "AnswerModelDevice"
    }
}
