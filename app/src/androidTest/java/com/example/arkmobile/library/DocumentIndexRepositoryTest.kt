package com.example.arkmobile.library

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class DocumentIndexRepositoryTest {
    private lateinit var testDir: File
    private lateinit var libraryDir: File
    private lateinit var dbFile: File
    private lateinit var repository: DocumentIndexRepository

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val externalFilesDir = requireNotNull(context.getExternalFilesDir(null)) {
            "External files directory is unavailable."
        }
        testDir = File(externalFilesDir, "test_repo_${UUID.randomUUID()}").apply { mkdirs() }
        libraryDir = File(testDir, "library").apply { mkdirs() }
        dbFile = File(libraryDir, "databases/test_document_index.db")

        repository = DocumentIndexRepository(
            context = context,
            libraryDir = libraryDir,
            databaseFile = dbFile,
        )
    }

    @After
    fun tearDown() {
        if (::repository.isInitialized) {
            repository.close()
        }
        if (::testDir.isInitialized) {
            testDir.deleteRecursively()
        }
    }

    @Test
    fun registerAndFindDocument() {
        val docFile = File(libraryDir, "documents/test.pdf").apply {
            parentFile?.mkdirs()
            writeText("dummy pdf content")
        }

        val indexed = repository.registerDocument(docFile, "application/pdf")
        assertNotNull(indexed)
        assertEquals("documents/test.pdf", indexed.relativePath)
        assertEquals("test.pdf", indexed.displayName)
        assertEquals("pdf", indexed.extension)
        assertEquals("application/pdf", indexed.mimeType)
        assertEquals(docFile.length(), indexed.sizeBytes)
        assertEquals(DocumentExtractionStatus.PENDING, indexed.extractionStatus)
        assertEquals("${indexed.documentId}.txt", indexed.sidecarName)

        val foundByPath = repository.findByPath("documents/test.pdf")
        assertNotNull(foundByPath)
        assertEquals(indexed.documentId, foundByPath?.documentId)

        val foundById = repository.findById(indexed.documentId)
        assertNotNull(foundById)
        assertEquals("documents/test.pdf", foundById?.relativePath)
    }

    @Test
    fun extractionLifecycleTransitions() {
        val docFile = File(libraryDir, "documents/guide.txt").apply {
            parentFile?.mkdirs()
            writeText("guide content")
        }

        val indexed = repository.registerDocument(docFile)
        val docId = indexed.documentId

        // Transition PENDING -> EXTRACTING
        val started = repository.markExtractionStarted(docId)
        assertTrue(started)
        assertTrue(repository.isExtractionActive(docId))

        var current = repository.findById(docId)
        assertEquals(DocumentExtractionStatus.EXTRACTING, current?.extractionStatus)

        // Create sidecar file
        val sidecarDir = File(libraryDir, "documents/extracted/by-id").apply { mkdirs() }
        val sidecarFile = File(sidecarDir, "${docId}.txt").apply {
            writeText("extracted text content")
        }

        // Transition EXTRACTING -> READY
        val ready = repository.markExtractionReady(docId, sidecarFile.length())
        assertTrue(ready)
        assertFalse(repository.isExtractionActive(docId))

        current = repository.findById(docId)
        assertEquals(DocumentExtractionStatus.READY, current?.extractionStatus)
        assertEquals(sidecarFile.length(), current?.extractedSizeBytes)
        assertNotNull(current?.extractedAtMs)
    }

    @Test
    fun markExtractionFailedRecordMessage() {
        val docFile = File(libraryDir, "documents/broken.pdf").apply {
            parentFile?.mkdirs()
            writeText("corrupted pdf")
        }

        val indexed = repository.registerDocument(docFile)
        val docId = indexed.documentId

        repository.markExtractionStarted(docId)
        val failed = repository.markExtractionFailed(docId, "Corrupted PDF header")
        assertTrue(failed)

        val current = repository.findById(docId)
        assertEquals(DocumentExtractionStatus.FAILED, current?.extractionStatus)
        assertEquals("Corrupted PDF header", current?.errorMessage)

        // Recovery: FAILED can be restarted to EXTRACTING
        val restarted = repository.markExtractionStarted(docId)
        assertTrue(restarted)
    }

    @Test
    fun updatePathAndRemoveDocument() {
        val originalFile = File(libraryDir, "documents/old_name.txt").apply {
            parentFile?.mkdirs()
            writeText("some content")
        }

        val indexed = repository.registerDocument(originalFile)
        val docId = indexed.documentId

        val newFile = File(libraryDir, "documents/new_name.txt")
        assertTrue(originalFile.renameTo(newFile))

        val updated = repository.updatePath(docId, newFile)
        assertNotNull(updated)
        assertEquals("documents/new_name.txt", updated?.relativePath)
        assertEquals("new_name.txt", updated?.displayName)

        assertNull(repository.findByPath("documents/old_name.txt"))
        assertNotNull(repository.findByPath("documents/new_name.txt"))

        val removed = repository.removeDocument(docId)
        assertTrue(removed)
        assertNull(repository.findById(docId))
    }

    @Test
    fun resetInterruptedExtractionsResetsStuckItems() {
        val docFile = File(libraryDir, "documents/stuck.pdf").apply {
            parentFile?.mkdirs()
            writeText("stuck document")
        }

        val indexed = repository.registerDocument(docFile)
        val docId = indexed.documentId

        repository.markExtractionStarted(docId)
        // Simulate app crash / repository restart by closing and reopening repository without clearing DB
        repository.close()

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val newRepo = DocumentIndexRepository(
            context = context,
            libraryDir = libraryDir,
            databaseFile = dbFile,
        )

        try {
            val count = newRepo.resetInterruptedExtractions()
            assertEquals(1, count)

            val resetDoc = newRepo.findById(docId)
            assertEquals(DocumentExtractionStatus.PENDING, resetDoc?.extractionStatus)
        } finally {
            newRepo.close()
        }
    }
}
