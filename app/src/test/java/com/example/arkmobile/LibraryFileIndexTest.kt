package com.example.arkmobile

import com.example.arkmobile.importing.MarkerDirectoryGuard
import com.example.arkmobile.library.CatalogEntry
import com.example.arkmobile.library.DocumentExtractionStatus
import com.example.arkmobile.library.DocumentIndexRepository
import com.example.arkmobile.library.IndexedDocument
import com.example.arkmobile.library.LibraryCatalog
import com.example.arkmobile.library.LibraryDocumentIndex
import com.example.arkmobile.library.LibraryFileIndex
import com.example.arkmobile.library.LibraryPaths
import com.example.arkmobile.storage.StorageMaintenance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class LibraryFileIndexTest {

    @Test
    fun deleteRemovesTheFileCatalogRowPartialAndIdentifySidecar() {
        val root = tempDir()
        val library = File(root, "library")
        val folder = File(library, "02_DOCUMENTS/08_General_Reference")
        folder.mkdirs()
        val file = File(folder, "note.pdf")
        file.writeBytes("%PDF".toByteArray())
        val partial = File(folder, "note.pdf.partial")
        partial.writeBytes("part".toByteArray())
        val keptPartial = File(folder, "keep.pdf.partial")
        keptPartial.writeBytes("stay".toByteArray())
        val kept = File(folder, "keep.pdf")
        kept.writeBytes("%PDF".toByteArray())
        val sidecar = LibraryFileIndex.extractedSidecar(library, file)
        sidecar.parentFile?.mkdirs()
        sidecar.writeText("indexed text about the note")
        val otherSidecar = LibraryFileIndex.extractedSidecar(library, kept)
        otherSidecar.writeText("keep this index")
        val catalog = LibraryFileIndex.catalogFile(library)
        LibraryCatalog.writeAtomically(
            catalog,
            listOf(
                entry("note", "note.pdf", "02_DOCUMENTS/08_General_Reference/note.pdf"),
                entry("keep", "keep.pdf", "02_DOCUMENTS\\08_General_Reference\\keep.pdf"),
            ),
        )

        assertNull(LibraryFileIndex.delete(library, listOf(file), FakeLibraryDocumentIndex()))

        assertFalse(file.exists())
        assertFalse(partial.exists())
        assertFalse(sidecar.exists())
        assertTrue(kept.exists())
        assertTrue(keptPartial.exists())
        assertTrue(otherSidecar.exists())
        assertFalse(File(catalog.parentFile, "library_catalog.json.tmp").exists())
        val left = LibraryCatalog.read(catalog)
        assertEquals(listOf("keep"), left.map { it.id })
        assertEquals("02_DOCUMENTS\\08_General_Reference\\keep.pdf", left.single().relativePath)
        root.deleteRecursively()
    }

    @Test
    fun deleteWithoutACatalogStillRemovesTheIdentifySidecar() {
        val root = tempDir()
        val library = File(root, "library")
        val documents = File(library, "documents")
        documents.mkdirs()
        val file = File(documents, "field notes.txt")
        file.writeText("local import")
        val sidecar = LibraryFileIndex.extractedSidecar(library, file)
        sidecar.parentFile?.mkdirs()
        sidecar.writeText("indexed field notes")

        assertNull(LibraryFileIndex.delete(library, listOf(file), FakeLibraryDocumentIndex()))

        assertFalse(file.exists())
        assertFalse(sidecar.exists())
        assertFalse(LibraryFileIndex.catalogFile(library).exists())
        root.deleteRecursively()
    }

    @Test
    fun unreadableCatalogBlocksTheDelete() {
        val root = tempDir()
        val library = File(root, "library")
        val documents = File(library, "documents")
        documents.mkdirs()
        val file = File(documents, "note.txt")
        file.writeText("keep me")
        val sidecar = LibraryFileIndex.extractedSidecar(library, file)
        sidecar.parentFile?.mkdirs()
        sidecar.writeText("still indexed")
        val catalog = LibraryFileIndex.catalogFile(library)
        catalog.parentFile?.mkdirs()
        catalog.writeText("{not json")

        val error = LibraryFileIndex.delete(library, listOf(file), FakeLibraryDocumentIndex())

        assertEquals("The library catalog could not be read. Nothing was deleted.", error)
        assertTrue(file.exists())
        assertTrue(sidecar.exists())
        assertEquals("{not json", catalog.readText())
        root.deleteRecursively()
    }

    @Test
    fun deletingIndexedDocumentRemovesUuidLegacyPartialFilesAndOnlyItsRow() {
        val root = tempDir()
        val library = File(root, "library")
        val folder = File(library, "documents")
        folder.mkdirs()
        val file = File(folder, "Dentist - Part 01.pdf")
        file.writeBytes("%PDF".toByteArray())
        val index = FakeLibraryDocumentIndex().apply {
            add("documents/Dentist - Part 01.pdf", extractionStatus = DocumentExtractionStatus.READY)
            add("documents/keep.pdf")
        }
        val row = index.findByPath("documents/Dentist - Part 01.pdf")!!
        val sidecar = File(library, "documents/extracted/by-id/${row.sidecarName}")
        sidecar.parentFile?.mkdirs()
        sidecar.writeText("extracted text")
        val partial = File(sidecar.parentFile, "${row.documentId}.txt.partial")
        partial.writeText("partial")
        val legacy = LibraryFileIndex.extractedSidecar(library, file)
        legacy.writeText("legacy text")
        val adjacentPartial = File(folder, "${file.name}.partial")
        adjacentPartial.writeText("copy partial")

        assertNull(LibraryFileIndex.delete(library, listOf(file), index))

        assertFalse(file.exists())
        assertFalse(sidecar.exists())
        assertFalse(partial.exists())
        assertFalse(legacy.exists())
        assertFalse(adjacentPartial.exists())
        assertNull(index.findByPath("documents/Dentist - Part 01.pdf"))
        assertTrue(index.findByPath("documents/keep.pdf") != null)
        root.deleteRecursively()
    }

    @Test
    fun indexedDeleteRemovesTheLexicalUuidSidecarAndPartial() {
        val root = tempDir()
        val library = File(root, "library")
        val file = File(library, "documents/note.txt")
        file.parentFile?.mkdirs()
        file.writeText("note")
        val index = FakeLibraryDocumentIndex().apply { add("documents/note.txt") }
        val row = index.findByPath("documents/note.txt")!!
        val sidecar = File(library, "documents/extracted/by-id/${row.documentId}.txt")
        sidecar.parentFile?.mkdirs()
        sidecar.writeText("extracted")
        val partial = File(sidecar.parentFile, "${row.documentId}.txt.partial")
        partial.writeText("partial")

        assertEquals(sidecar, File(File(File(File(library, "documents"), "extracted"), "by-id"), row.sidecarName))
        assertNull(LibraryFileIndex.delete(library, listOf(file), index))

        assertFalse(sidecar.exists())
        assertFalse(partial.exists())
        assertFalse(file.exists())
        assertNull(index.findByPath("documents/note.txt"))
        root.deleteRecursively()
    }

    @Test
    fun deletingIndexedDocumentWithoutSidecarsRemovesItsRowAndFile() {
        val root = tempDir()
        val library = File(root, "library")
        val file = File(library, "documents/plain.txt")
        file.parentFile?.mkdirs()
        file.writeText("text")
        val index = FakeLibraryDocumentIndex().apply { add("documents/plain.txt") }

        assertNull(LibraryFileIndex.delete(library, listOf(file), index))

        assertFalse(file.exists())
        assertNull(index.findByPath("documents/plain.txt"))
        root.deleteRecursively()
    }

    @Test
    fun recursiveStorageDeleteCleansEachIndexedDocument() {
        val root = tempDir()
        val library = File(root, "library")
        val folder = File(library, "documents/collection")
        val first = File(folder, "one.pdf")
        val second = File(folder, "two.txt")
        first.parentFile?.mkdirs()
        first.writeText("one")
        second.writeText("two")
        val index = FakeLibraryDocumentIndex().apply {
            add("documents/collection/one.pdf")
            add("documents/collection/two.txt")
        }
        val rows = listOf(
            index.findByPath("documents/collection/one.pdf")!!,
            index.findByPath("documents/collection/two.txt")!!,
        )

        assertNull(
            com.example.arkmobile.storage.StorageMaintenance.deleteEntry(
                library,
                folder,
                listOf(root),
                index,
            ),
        )

        assertFalse(folder.exists())
        rows.forEach { row -> assertNull(index.findByPath(row.relativePath)) }
        root.deleteRecursively()
    }

    @Test
    fun staleIndexRecoveryPreservesAnAbsentExtractingRow() {
        val root = tempDir()
        val library = File(root, "library")
        val documentPath = "documents/Dentist - Part 01.pdf"
        val absentFile = File(library, documentPath)
        val index = FakeLibraryDocumentIndex().apply {
            add(documentPath, extractionStatus = DocumentExtractionStatus.EXTRACTING)
        }
        val row = index.findByPath(documentPath)!!
        val sidecar = File(library, "documents/extracted/by-id/${row.sidecarName}")
        sidecar.parentFile?.mkdirs()
        sidecar.writeText("obsolete text")
        val partial = File(sidecar.parentFile, "${row.documentId}.txt.partial")
        partial.writeText("partial")
        val legacy = LibraryFileIndex.extractedSidecar(library, absentFile)
        legacy.writeText("legacy")

        assertEquals(
            "Text extraction is still active for Dentist - Part 01.pdf; its stale record was preserved.",
            LibraryFileIndex.recoverStaleDocument(library, absentFile, index),
        )

        assertEquals(row, index.findByPath(documentPath))
        assertFalse(index.isExtractionActive(row.documentId))
        assertTrue(sidecar.isFile)
        assertTrue(partial.isFile)
        assertTrue(legacy.isFile)
        root.deleteRecursively()
    }

    @Test
    fun staleIndexRecoveryRemovesAMissingNonExtractingRow() {
        val root = tempDir()
        val library = File(root, "library")
        val documentPath = "documents/Dentist - Part 01.pdf"
        val absentFile = File(library, documentPath)
        val index = FakeLibraryDocumentIndex().apply {
            add(documentPath, extractionStatus = DocumentExtractionStatus.FAILED)
        }
        val row = index.findByPath(documentPath)!!
        val sidecar = File(library, "documents/extracted/by-id/${row.sidecarName}")
        sidecar.parentFile?.mkdirs()
        sidecar.writeText("obsolete text")
        val partial = File(sidecar.parentFile, "${row.documentId}.txt.partial")
        partial.writeText("partial")
        val legacy = LibraryFileIndex.extractedSidecar(library, absentFile)
        legacy.writeText("legacy")

        assertNull(LibraryFileIndex.recoverStaleDocument(library, absentFile, index))

        assertNull(index.findByPath(documentPath))
        assertFalse(sidecar.exists())
        assertFalse(partial.exists())
        assertFalse(legacy.exists())
        root.deleteRecursively()
    }

    @Test
    fun staleRecoveryPreservesExistingIndexedDocumentForDuplicateImport() {
        val root = tempDir()
        val library = File(root, "library")
        val file = File(library, "documents/existing.pdf")
        file.parentFile?.mkdirs()
        file.writeText("existing")
        val index = FakeLibraryDocumentIndex().apply { add("documents/existing.pdf") }
        val row = index.findByPath("documents/existing.pdf")!!

        assertNull(LibraryFileIndex.recoverStaleDocument(library, file, index))

        assertTrue(file.isFile)
        assertEquals(row, index.findByPath("documents/existing.pdf"))
        root.deleteRecursively()
    }

    @Test
    fun deletingDocumentWithActiveExtractionIsRefused() {
        val root = tempDir()
        val library = File(root, "library")
        val file = File(library, "documents/active.pdf")
        file.parentFile?.mkdirs()
        file.writeText("active")
        val index = FakeLibraryDocumentIndex().apply {
            add("documents/active.pdf", extractionStatus = DocumentExtractionStatus.EXTRACTING, active = true)
        }
        val row = index.findByPath("documents/active.pdf")!!

        val error = LibraryFileIndex.delete(library, listOf(file), index)

        assertTrue(error.orEmpty().contains("still active"))
        assertTrue(file.exists())
        assertEquals(row, index.findByPath("documents/active.pdf"))
        root.deleteRecursively()
    }

    @Test
    fun categorySelectionListsEveryBranchOfThatFolder() {
        val root = tempDir()
        val library = File(root, "library")
        val medical = "02_Medical_Health"
        val document = File(library, "02_DOCUMENTS/$medical/notes.pdf")
        val zim = File(library, "03_ZIM_ARCHIVES/$medical/reference.zim")
        val map = File(library, "04_MAPS/$medical/trail.gpx")
        val other = File(library, "02_DOCUMENTS/08_General_Reference/other.pdf")
        val partial = File(library, "02_DOCUMENTS/$medical/notes.pdf.partial")
        val imported = File(library, "documents/loose.txt")
        listOf(document, zim, map, other, partial, imported).forEach { file ->
            file.parentFile?.mkdirs()
            file.writeText("x")
        }

        assertEquals(
            "02_Medical_Health",
            LibraryPaths.categoryId("02_DOCUMENTS\\02_Medical_Health\\notes.pdf"),
        )
        assertEquals(
            "02_Medical_Health",
            LibraryPaths.categoryId("04_MAPS/02_Medical_Health/trail.gpx"),
        )
        assertNull(LibraryPaths.categoryId("documents/loose.txt"))

        val listed = LibraryPaths.filesInCategory(library, medical).map { it.name }
        assertEquals(listOf("notes.pdf", "reference.zim", "trail.gpx"), listed)
        assertEquals(listOf("other.pdf"), LibraryPaths.filesInCategory(library, "08_General_Reference").map { it.name })
        assertTrue(LibraryPaths.filesInCategory(library, "03_Food_Cooking").isEmpty())
        root.deleteRecursively()
    }

    @Test
    fun filesOutsideTheLibraryAreLeftAlone() {
        val root = tempDir()
        val library = File(root, "library")
        library.mkdirs()
        val outside = File(root, "outside.txt")
        outside.writeText("no")
        val catalog = LibraryFileIndex.catalogFile(library)
        LibraryCatalog.writeAtomically(catalog, listOf(entry("kept", "kept.pdf", "kept.pdf")))

        val error = LibraryFileIndex.delete(library, listOf(outside), FakeLibraryDocumentIndex())

        assertEquals("That file is outside the library.", error)
        assertTrue(outside.exists())
        assertEquals(listOf("kept"), LibraryCatalog.read(catalog).map { it.id })
        root.deleteRecursively()
    }

    @Test
    fun mixedBatchRefusesBeforeAnyCatalogOrFileChange() {
        val root = tempDir()
        val library = File(root, "library")
        val safe = File(library, "documents/safe.txt")
        val protectedFile = File(library, "databases/categorize-pending/secret.txt")
        safe.parentFile?.mkdirs()
        protectedFile.parentFile?.mkdirs()
        safe.writeText("safe")
        protectedFile.writeText("secret")
        val safePartial = File(safe.parentFile, "safe.txt.partial")
        safePartial.writeText("partial")
        val catalog = LibraryFileIndex.catalogFile(library)
        LibraryCatalog.writeAtomically(
            catalog,
            listOf(
                entry("safe", "safe.txt", "documents/safe.txt"),
                entry("secret", "secret.txt", "databases/categorize-pending/secret.txt"),
            ),
        )
        val index = FakeLibraryDocumentIndex().apply {
            add("documents/safe.txt")
            add("databases/categorize-pending/secret.txt")
        }
        val before = catalog.readText()

        listOf(listOf(safe, protectedFile), listOf(protectedFile, safe)).forEach { batch ->
            val error = LibraryFileIndex.delete(library, batch, index)
            assertEquals(MarkerDirectoryGuard.PROTECTED_MESSAGE, error)
            assertTrue(safe.isFile)
            assertTrue(protectedFile.isFile)
            assertTrue(safePartial.isFile)
            assertEquals(before, catalog.readText())
            assertTrue(index.findByPath("documents/safe.txt") != null)
            assertTrue(index.findByPath("databases/categorize-pending/secret.txt") != null)
        }
        root.deleteRecursively()
    }

    @Test
    fun missingPartialInsideProtectedDirectoryRefusesBeforeCatalogRewrite() {
        val root = tempDir()
        val library = File(root, "library")
        val file = File(library, "databases/categorize-pending/note.txt")
        file.parentFile?.mkdirs()
        val partial = File(file.parentFile, "note.txt.partial")
        val catalog = LibraryFileIndex.catalogFile(library)
        LibraryCatalog.writeAtomically(
            catalog,
            listOf(entry("note", "note.txt", "databases/categorize-pending/note.txt")),
        )
        val index = FakeLibraryDocumentIndex().apply {
            add("databases/categorize-pending/note.txt")
        }
        val before = catalog.readText()

        val error = LibraryFileIndex.delete(library, listOf(file), index)

        assertEquals(MarkerDirectoryGuard.PROTECTED_MESSAGE, error)
        assertFalse(file.exists())
        assertFalse(partial.exists())
        assertEquals(before, catalog.readText())
        assertTrue(index.findByPath("databases/categorize-pending/note.txt") != null)
        root.deleteRecursively()
    }

    @Test
    fun staleRecoveryRefusesMissingPathUnderProtectedDirectory() {
        val root = tempDir()
        val library = File(root, "library")
        val file = File(library, "databases/categorize-held/gone.pdf")
        file.parentFile?.mkdirs()
        val index = FakeLibraryDocumentIndex().apply {
            add("databases/categorize-held/gone.pdf")
        }

        val error = LibraryFileIndex.recoverStaleDocument(library, file, index)

        assertEquals(MarkerDirectoryGuard.PROTECTED_MESSAGE, error)
        assertFalse(file.exists())
        assertTrue(index.findByPath("databases/categorize-held/gone.pdf") != null)
        root.deleteRecursively()
    }

    @Test
    fun activeExtractionInADirectoryLeavesThePartialAndEarlierFiles() {
        val root = tempDir()
        val library = File(root, "library")
        val folder = File(library, "documents/collection")
        val active = File(folder, "active.pdf")
        active.parentFile?.mkdirs()
        active.writeText("active")
        val partial = File(folder, "active.pdf.partial")
        partial.writeText("partial")
        val index = FakeLibraryDocumentIndex().apply {
            add(
                "documents/collection/active.pdf",
                extractionStatus = DocumentExtractionStatus.EXTRACTING,
                active = true,
            )
        }
        val catalog = LibraryFileIndex.catalogFile(library)
        LibraryCatalog.writeAtomically(
            catalog,
            listOf(entry("active", "active.pdf", "documents/collection/active.pdf")),
        )
        val before = catalog.readText()

        val error = StorageMaintenance.deleteEntry(library, folder, listOf(root), index)

        assertTrue(error.orEmpty().contains("still active"))
        assertTrue(active.isFile)
        assertTrue(partial.isFile)
        assertTrue(folder.isDirectory)
        assertEquals(before, catalog.readText())
        assertTrue(index.findByPath("documents/collection/active.pdf") != null)
        root.deleteRecursively()
    }

    @Test
    fun laterPolicyRefusalLeavesTheRestOfTheSelectedBatch() {
        val root = tempDir()
        val library = File(root, "library")
        val safe = File(library, "documents/safe.txt")
        safe.parentFile?.mkdirs()
        safe.writeText("safe")
        val safePartial = File(safe.parentFile, "safe.txt.partial")
        safePartial.writeText("partial")
        val active = File(library, "documents/active.pdf")
        active.writeText("active")
        val sidecar = File(library, "documents/extracted/by-id/orphan.txt")
        sidecar.parentFile?.mkdirs()
        sidecar.writeText("side")
        val index = FakeLibraryDocumentIndex().apply {
            add("documents/safe.txt")
            add("documents/active.pdf", extractionStatus = DocumentExtractionStatus.EXTRACTING, active = true)
        }
        val catalog = LibraryFileIndex.catalogFile(library)
        LibraryCatalog.writeAtomically(
            catalog,
            listOf(
                entry("safe", "safe.txt", "documents/safe.txt"),
                entry("active", "active.pdf", "documents/active.pdf"),
            ),
        )
        val before = catalog.readText()

        listOf(listOf(safe, active), listOf(active, safe)).forEach { batch ->
            val error = StorageMaintenance.deleteSelection(library, batch, listOf(root), index)
            assertTrue(error.orEmpty().contains("still active"))
            assertTrue(safe.isFile)
            assertTrue(safePartial.isFile)
            assertTrue(active.isFile)
            assertEquals(before, catalog.readText())
            assertTrue(index.findByPath("documents/safe.txt") != null)
            assertTrue(index.findByPath("documents/active.pdf") != null)
        }

        val managed = StorageMaintenance.deleteSelection(
            library,
            listOf(safe, sidecar),
            listOf(root),
            index,
        )
        assertEquals(
            "Extracted-text sidecars are removed together with their document.",
            managed,
        )
        assertTrue(safe.isFile)
        assertTrue(safePartial.isFile)
        assertTrue(sidecar.isFile)
        assertEquals(before, catalog.readText())
        assertTrue(index.findByPath("documents/safe.txt") != null)
        root.deleteRecursively()
    }

    @Test
    fun deleteEntryRemovesAnIndexedFileAndItsPartial() {
        val root = tempDir()
        val library = File(root, "library")
        val file = File(library, "documents/note.txt")
        file.parentFile?.mkdirs()
        file.writeText("note")
        val partial = File(file.parentFile, "note.txt.partial")
        partial.writeText("partial")
        val index = FakeLibraryDocumentIndex().apply { add("documents/note.txt") }

        assertNull(StorageMaintenance.deleteEntry(library, file, listOf(root), index))

        assertFalse(file.exists())
        assertFalse(partial.exists())
        assertNull(index.findByPath("documents/note.txt"))
        root.deleteRecursively()
    }

    @Test
    fun inactiveExtractingRowSurvivesSingleItemDeletion() {
        val root = tempDir()
        val library = File(root, "library")
        val file = File(library, "documents/active.pdf")
        file.parentFile?.mkdirs()
        file.writeText("active")
        val partial = File(file.parentFile, "active.pdf.partial")
        partial.writeText("partial")
        val index = FakeLibraryDocumentIndex().apply {
            add("documents/active.pdf", extractionStatus = DocumentExtractionStatus.EXTRACTING)
        }
        val row = index.findByPath("documents/active.pdf")!!
        val catalog = LibraryFileIndex.catalogFile(library)
        LibraryCatalog.writeAtomically(
            catalog,
            listOf(entry("active", "active.pdf", "documents/active.pdf")),
        )
        val before = catalog.readText()

        val direct = LibraryFileIndex.delete(library, listOf(file), index)
        val stored = StorageMaintenance.deleteEntry(library, file, listOf(root), index)

        assertTrue(direct.orEmpty().contains("still active"))
        assertTrue(stored.orEmpty().contains("still active"))
        assertFalse(index.isExtractionActive(row.documentId))
        assertTrue(file.isFile)
        assertTrue(partial.isFile)
        assertEquals(before, catalog.readText())
        assertEquals(row, index.findByPath("documents/active.pdf"))
        root.deleteRecursively()
    }

    @Test
    fun inactiveExtractingRowSurvivesBatchDeletion() {
        val root = tempDir()
        val library = File(root, "library")
        val safe = File(library, "documents/safe.txt")
        safe.parentFile?.mkdirs()
        safe.writeText("safe")
        val safePartial = File(safe.parentFile, "safe.txt.partial")
        safePartial.writeText("partial")
        val active = File(library, "documents/active.pdf")
        active.writeText("active")
        val activePartial = File(active.parentFile, "active.pdf.partial")
        activePartial.writeText("partial")
        val index = FakeLibraryDocumentIndex().apply {
            add("documents/safe.txt")
            add("documents/active.pdf", extractionStatus = DocumentExtractionStatus.EXTRACTING)
        }
        val activeRow = index.findByPath("documents/active.pdf")!!
        val catalog = LibraryFileIndex.catalogFile(library)
        LibraryCatalog.writeAtomically(
            catalog,
            listOf(
                entry("safe", "safe.txt", "documents/safe.txt"),
                entry("active", "active.pdf", "documents/active.pdf"),
            ),
        )
        val before = catalog.readText()

        val error = StorageMaintenance.deleteSelection(
            library,
            listOf(safe, active),
            listOf(root),
            index,
        )

        assertTrue(error.orEmpty().contains("still active"))
        assertFalse(index.isExtractionActive(activeRow.documentId))
        assertTrue(safe.isFile)
        assertTrue(safePartial.isFile)
        assertTrue(active.isFile)
        assertTrue(activePartial.isFile)
        assertEquals(before, catalog.readText())
        assertTrue(index.findByPath("documents/safe.txt") != null)
        assertEquals(activeRow, index.findByPath("documents/active.pdf"))
        root.deleteRecursively()
    }

    @Test(timeout = 15000)
    fun successfulIndexedDeletionReentersTheExtractionGate() {
        val root = tempDir()
        val library = File(root, "library")
        val file = File(library, "documents/note.txt")
        file.parentFile?.mkdirs()
        file.writeText("note")
        val partial = File(file.parentFile, "note.txt.partial")
        partial.writeText("partial")
        val index = FakeLibraryDocumentIndex().apply { add("documents/note.txt") }
        val catalog = LibraryFileIndex.catalogFile(library)
        LibraryCatalog.writeAtomically(
            catalog,
            listOf(entry("note", "note.txt", "documents/note.txt")),
        )

        val error = DocumentIndexRepository.withExtractionDeletion {
            LibraryFileIndex.delete(library, listOf(file), index)
        }

        assertNull(error)
        assertFalse(file.exists())
        assertFalse(partial.exists())
        assertTrue(LibraryCatalog.read(catalog).isEmpty())
        assertNull(index.findByPath("documents/note.txt"))
        root.deleteRecursively()
    }

    @Test(timeout = 15000)
    fun successfulBatchDeletionReentersTheExtractionGate() {
        val root = tempDir()
        val library = File(root, "library")
        val first = File(library, "documents/one.txt")
        val second = File(library, "documents/two.txt")
        first.parentFile?.mkdirs()
        first.writeText("one")
        second.writeText("two")
        val firstPartial = File(first.parentFile, "one.txt.partial")
        firstPartial.writeText("partial")
        val index = FakeLibraryDocumentIndex().apply {
            add("documents/one.txt")
            add("documents/two.txt")
        }
        val catalog = LibraryFileIndex.catalogFile(library)
        LibraryCatalog.writeAtomically(
            catalog,
            listOf(
                entry("one", "one.txt", "documents/one.txt"),
                entry("two", "two.txt", "documents/two.txt"),
            ),
        )

        val error = DocumentIndexRepository.withExtractionDeletion {
            StorageMaintenance.deleteSelection(library, listOf(first, second), listOf(root), index)
        }

        assertNull(error)
        assertFalse(first.exists())
        assertFalse(second.exists())
        assertFalse(firstPartial.exists())
        assertTrue(LibraryCatalog.read(catalog).isEmpty())
        assertNull(index.findByPath("documents/one.txt"))
        assertNull(index.findByPath("documents/two.txt"))
        root.deleteRecursively()
    }

    @Test(timeout = 15000)
    fun deletionWaitsUntilTheExtractionGateIsReleased() {
        val root = tempDir()
        val release = CountDownLatch(1)
        var holding: Thread? = null
        var deleter: Thread? = null
        try {
            val library = File(root, "library")
            val file = File(library, "documents/note.txt")
            file.parentFile?.mkdirs()
            file.writeText("note")
            val partial = File(file.parentFile, "note.txt.partial")
            partial.writeText("partial")
            val index = FakeLibraryDocumentIndex().apply { add("documents/note.txt") }
            val catalog = LibraryFileIndex.catalogFile(library)
            LibraryCatalog.writeAtomically(
                catalog,
                listOf(entry("note", "note.txt", "documents/note.txt")),
            )
            val before = catalog.readText()
            val entered = CountDownLatch(1)
            holding = Thread {
                DocumentIndexRepository.withExtractionDeletion {
                    entered.countDown()
                    release.await(10, TimeUnit.SECONDS)
                }
            }
            holding.isDaemon = true
            holding.start()
            assertTrue(entered.await(5, TimeUnit.SECONDS))

            val done = CountDownLatch(1)
            val error = AtomicReference<String?>("unset")
            deleter = Thread {
                try {
                    error.set(LibraryFileIndex.delete(library, listOf(file), index))
                } finally {
                    done.countDown()
                }
            }
            deleter.isDaemon = true
            deleter.start()

            assertFalse(done.await(400, TimeUnit.MILLISECONDS))
            assertTrue(file.isFile)
            assertTrue(partial.isFile)
            assertEquals(before, catalog.readText())
            assertTrue(index.findByPath("documents/note.txt") != null)

            release.countDown()
            assertTrue(done.await(5, TimeUnit.SECONDS))
            assertNull(error.get())
            assertFalse(file.exists())
            assertFalse(partial.exists())
            assertTrue(LibraryCatalog.read(catalog).isEmpty())
            assertNull(index.findByPath("documents/note.txt"))
        } finally {
            release.countDown()
            holding?.join(5000)
            deleter?.join(5000)
            root.deleteRecursively()
        }
    }

    private fun entry(id: String, filename: String, relativePath: String) = CatalogEntry(
        id = id,
        filename = filename,
        relativePath = relativePath,
        extension = ".pdf",
        sizeBytes = 4L,
        sizeGB = 0.0,
        category = "08_General_Reference",
        downloadUrl = "https://example.test/$filename",
    )

    private fun tempDir(): File =
        File(System.getProperty("java.io.tmpdir"), "ark-library-files-${System.nanoTime()}").apply { mkdirs() }
}

internal class FakeLibraryDocumentIndex : LibraryDocumentIndex {
    private val documents = LinkedHashMap<String, IndexedDocument>()
    private val activeIds = HashSet<String>()

    fun add(
        relativePath: String,
        extractionStatus: DocumentExtractionStatus = DocumentExtractionStatus.PENDING,
        active: Boolean = false,
    ) {
        val id = UUID.randomUUID().toString()
        val document = IndexedDocument(
            documentId = id,
            relativePath = relativePath,
            displayName = File(relativePath).name,
            extension = File(relativePath).extension,
            mimeType = null,
            sizeBytes = 1L,
            lastModifiedMs = 0L,
            extractionStatus = extractionStatus,
            sidecarName = "$id.txt",
            extractedSizeBytes = 0L,
            extractedAtMs = null,
            errorMessage = null,
        )
        documents[relativePath] = document
        if (active) activeIds += id
    }

    override fun findByPath(path: String): IndexedDocument? = documents[path]

    override fun removeDocument(documentId: String): Boolean {
        val entry = documents.entries.firstOrNull { it.value.documentId == documentId } ?: return false
        if (documentId in activeIds) return false
        documents.remove(entry.key)
        return true
    }

    override fun isExtractionActive(documentId: String): Boolean = documentId in activeIds
}
