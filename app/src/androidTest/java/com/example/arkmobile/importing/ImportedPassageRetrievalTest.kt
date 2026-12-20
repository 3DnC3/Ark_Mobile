package com.example.arkmobile.importing

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.arkmobile.DocumentSidecarPaths
import com.example.arkmobile.document.DocumentExtractionManager
import com.example.arkmobile.library.DocumentExtractionStatus
import com.example.arkmobile.library.DocumentIndexRepository
import com.example.arkmobile.library.DocumentIndexer
import com.example.arkmobile.library.FileIngestionManager
import com.example.arkmobile.library.IndexingStatus
import com.example.arkmobile.library.InventorySnapshot
import com.example.arkmobile.library.KnowledgeInventory
import com.example.arkmobile.library.LibraryAnalysisRepository
import com.example.arkmobile.library.LibraryAnalysisService
import com.example.arkmobile.library.LibraryFileAccess
import com.example.arkmobile.library.PassageIndexRepository
import com.example.arkmobile.library.PassageIndexer
import com.example.arkmobile.library.rag.RagRetriever
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/**
 * Imports into a private library directory. Maintenance is not running unless a test calls it.
 */
@RunWith(AndroidJUnit4::class)
class ImportedPassageRetrievalTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var root: File
    private lateinit var library: File

    @Before
    fun setUp() {
        PassageIndexer.failNextWrite = false
        val external = requireNotNull(context.getExternalFilesDir(null))
        root = File(external, "test_import_retrieval_${UUID.randomUUID()}").apply { mkdirs() }
        library = File(root, "library").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        PassageIndexer.failNextWrite = false
        if (::root.isInitialized) root.deleteRecursively()
    }

    @Test
    fun longTextPastThePreviewIsRetrievedWithoutMaintenance() {
        val source = sourceFile("long-notes.txt", longText())
        val job = import(source)
        assertEquals(job.error, ImportStatus.SUCCESS, job.status)
        assertFalse(job.preview.contains("xylophone"))
        val path = relative(File(requireNotNull(job.outputPath)))
        assertTrue(passageCount(path) > 0)
        assertTrue(analysis(path)?.fullAnalysisDone == true)
        assertTrue(analysis(path)?.passagesIndexed == true)
        assertRetrieved()
    }

    @Test
    fun pdfPastPageSixIsRetrievedWithoutMaintenance() {
        val source = longPdf()
        val job = import(source)
        assertEquals(job.error, ImportStatus.SUCCESS, job.status)
        assertFalse(job.preview.contains("xylophone"))
        val path = relative(File(requireNotNull(job.outputPath)))
        assertTrue(passageCount(path) > 0)
        val hits = RagRetriever.mergeSources(
            RagRetriever.retrieve(context, library, QUESTION),
            QUESTION,
        )
        assertTrue(hits.joinToString { it.text }, hits.any { it.text.contains("xylophone nebula") })
        assertTrue(hits.joinToString { it.locator }, hits.any { it.locator.contains("p. 8") })
    }

    @Test
    fun reimportDoesNotDuplicatePassages() {
        val source = sourceFile("long-notes.txt", longText())
        val first = import(source)
        assertEquals(ImportStatus.SUCCESS, first.status)
        val path = relative(File(requireNotNull(first.outputPath)))
        val firstCount = passageCount(path)
        assertTrue(firstCount > 0)

        runBlocking {
            assertTrue(DocumentIndexer.indexReadyPassages(context, library, File(first.outputPath)))
        }
        assertEquals(firstCount, passageCount(path))

        val summary = runBlocking { FileIngestionManager.scanLibrary(context, library) }
        assertFalse(summary.deferred)
        assertEquals(firstCount, passageCount(path))

        val second = import(source)
        assertTrue(second.status == ImportStatus.SUCCESS || second.status == ImportStatus.SKIPPED)
        assertEquals(firstCount, passageCount(path))
        if (second.status == ImportStatus.SUCCESS) {
            val secondPath = relative(File(requireNotNull(second.outputPath)))
            assertNotEquals(path, secondPath)
            assertEquals(firstCount, passageCount(secondPath))
        }
    }

    @Test
    fun failedPassageIndexStaysStoredAndRetryable() {
        val source = sourceFile("retry-notes.txt", longText())
        PassageIndexer.failNextWrite = true
        val job = try {
            import(source)
        } finally {
            PassageIndexer.failNextWrite = false
        }
        assertEquals(job.error, ImportStatus.SUCCESS, job.status)
        val stored = File(requireNotNull(job.outputPath))
        assertTrue(stored.isFile)
        val path = relative(stored)
        assertEquals(0, passageCount(path))
        val row = analysis(path)
        assertNotNull(row)
        assertTrue(row!!.fullAnalysisDone)
        assertFalse(row.passagesIndexed)

        val summary = runBlocking { FileIngestionManager.scanLibrary(context, library) }
        assertFalse(summary.deferred)
        assertTrue(passageCount(path) > 0)
        assertTrue(analysis(path)?.passagesIndexed == true)
        assertRetrieved()
    }

    @Test
    fun misleadingCompletionFlagsWithoutPassageRowsAreRepairedWithoutReextracting() = runBlocking {
        val destDir = File(library, "02_DOCUMENTS/08_General_Reference").apply { mkdirs() }
        val dest = File(destDir, "flags-notes.txt").apply { writeText(longText()) }
        val id: String
        DocumentIndexRepository(context, library).use { repository ->
            val indexed = repository.registerDocument(dest, "text/plain")
            id = indexed.documentId
            assertTrue(repository.markExtractionStarted(id))
            val sidecar = DocumentSidecarPaths.sidecarFile(library, id)
            sidecar.parentFile?.mkdirs()
            sidecar.writeText(longText())
            assertTrue(sidecar.length() > 0L)
            assertTrue(repository.markExtractionReady(id, sidecar.length()))
            // Misleading completion flags claim the passage index is current.
            repository.recordIndexResult(id, complete = true, note = null)
            val row = requireNotNull(repository.findById(id))
            assertEquals(DocumentExtractionStatus.READY, row.extractionStatus)
            assertEquals(KnowledgeInventory.EXTRACTION_VERSION, row.extractionVersion)
            assertTrue(row.indexComplete)
            assertEquals(KnowledgeInventory.PASSAGE_INDEX_VERSION, row.passageIndexVersion)
            assertTrue(row.extractedSizeBytes > 0L)
        }
        val path = relative(dest)
        PassageIndexRepository(context, library).use { passages ->
            assertFalse(passages.isCurrent(path, dest.length(), dest.lastModified()))
            assertEquals(0, passages.passageCount(path))
        }
        val snapshot = DocumentIndexRepository(context, library).use { repository ->
            val row = requireNotNull(repository.findByPath(path))
            InventorySnapshot(
                extension = row.extension,
                registered = true,
                extractionStatus = row.extractionStatus,
                indexComplete = row.indexComplete,
                extractionVersion = row.extractionVersion,
                passageIndexVersion = row.passageIndexVersion,
                passageIndexCurrent = false,
                embeddingVersion = row.embeddingVersion,
            )
        }
        assertEquals(IndexingStatus.QUEUED, KnowledgeInventory.status(snapshot))
        assertTrue(KnowledgeInventory.needsProcessing(snapshot))

        val summary = FileIngestionManager.scanLibrary(context, library)
        assertFalse(summary.deferred)
        PassageIndexRepository(context, library).use { passages ->
            assertTrue(passages.passageCount(path) > 0)
            assertTrue(passages.isCurrent(path, dest.length(), dest.lastModified()))
        }
        assertRetrieved()
    }

    @Test
    fun maintenanceReanalyzesATruncatedPreviewRow() = runBlocking {
        val destDir = File(library, "02_DOCUMENTS/08_General_Reference").apply { mkdirs() }
        val dest = File(destDir, "preview-notes.txt")
        dest.writeText(longText())
        val repository = DocumentIndexRepository(context, library)
        try {
            val indexed = repository.registerDocument(dest, "text/plain")
            assertTrue(repository.markExtractionStarted(indexed.documentId))
            val sidecar = DocumentSidecarPaths.sidecarFile(library, indexed.documentId)
            val partial = File(sidecar.parentFile, "${indexed.documentId}.txt.partial")
            val extracted = DocumentExtractionManager(context).extractDocument(Uri.fromFile(dest), partial)
            assertTrue(extracted.exceptionOrNull()?.message, extracted.isSuccess)
            assertTrue(partial.renameTo(sidecar))
            assertTrue(repository.markExtractionReady(indexed.documentId, sidecar.length()))
            val preview = sidecar.readText().take(6_000)
            assertFalse(preview.contains("xylophone"))
            LibraryAnalysisService.analyzeFile(
                context = context,
                libraryDir = library,
                file = dest,
                fileIntoCategory = false,
                knownText = preview,
            )
        } finally {
            repository.close()
        }
        val path = relative(dest)
        val previewRow = analysis(path)
        assertNotNull(previewRow)
        assertFalse(previewRow!!.fullAnalysisDone)
        assertTrue(previewRow.searchTerms.isNotEmpty())
        assertEquals(0, passageCount(path))

        val summary = FileIngestionManager.scanLibrary(context, library)
        assertFalse(summary.deferred)
        val repaired = analysis(path)
        assertTrue(repaired?.fullAnalysisDone == true)
        assertTrue(repaired?.passagesIndexed == true)
        assertTrue(passageCount(path) > 0)
        assertRetrieved()
    }

    private fun import(source: File): ImportJob = runBlocking {
        var finished: ImportJob? = null
        FileImportManager(context, library).importAll(
            listOf(Uri.fromFile(source)),
            "08_General_Reference",
        ) { job ->
            if (job.status == ImportStatus.SUCCESS ||
                job.status == ImportStatus.FAILED ||
                job.status == ImportStatus.SKIPPED
            ) {
                finished = job
            }
        }
        finished ?: error("Import produced no result for ${source.name}")
    }

    private fun assertRetrieved() {
        val hits = RagRetriever.mergeSources(
            RagRetriever.retrieve(context, library, QUESTION),
            QUESTION,
        )
        assertTrue(hits.joinToString { it.text }, hits.any { it.text.contains("xylophone nebula") })
    }

    private fun analysis(relativePath: String) =
        LibraryAnalysisRepository(context, library).use { it.find(relativePath) }

    private fun passageCount(relativePath: String) =
        PassageIndexRepository(context, library).use { it.passageCount(relativePath) }

    private fun relative(file: File) = LibraryFileAccess.relativePath(library, file)

    private fun sourceFile(name: String, text: String): File {
        val dir = File(root, "sources").apply { mkdirs() }
        return File(dir, name).apply { writeText(text) }
    }

    private fun longPdf(): File {
        PDFBoxResourceLoader.init(context)
        val file = sourceFile("long-notes.pdf", "")
        PDDocument().use { document ->
            repeat(7) { index ->
                addPdfPage(
                    document,
                    "Camp notes about water storage and shelter layout. Page ${index + 1}.",
                )
            }
            addPdfPage(document, PHRASE)
            document.save(file)
        }
        return file
    }

    private fun addPdfPage(document: PDDocument, text: String) {
        val page = PDPage()
        document.addPage(page)
        PDPageContentStream(document, page).use { stream ->
            stream.beginText()
            stream.setFont(PDType1Font.HELVETICA, 12f)
            stream.newLineAtOffset(40f, 700f)
            stream.showText(text)
            stream.endText()
        }
    }

    private companion object {
        const val PHRASE = "The quartz xylophone nebula marker is stored in the final appendix."
        const val QUESTION = "quartz xylophone nebula marker"

        fun longText(): String {
            val line = "Camp notes about water storage and shelter layout.\n"
            return line.repeat(400) + "\n" + PHRASE + "\n"
        }
    }
}
