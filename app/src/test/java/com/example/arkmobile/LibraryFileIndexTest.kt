package com.example.arkmobile

import com.example.arkmobile.library.CatalogEntry
import com.example.arkmobile.library.LibraryCatalog
import com.example.arkmobile.library.LibraryFileIndex
import com.example.arkmobile.library.LibraryPaths
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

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

        assertNull(LibraryFileIndex.delete(library, listOf(file)))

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

        assertNull(LibraryFileIndex.delete(library, listOf(file)))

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

        val error = LibraryFileIndex.delete(library, listOf(file))

        assertEquals("The library catalog could not be read. Nothing was deleted.", error)
        assertTrue(file.exists())
        assertTrue(sidecar.exists())
        assertEquals("{not json", catalog.readText())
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

        val error = LibraryFileIndex.delete(library, listOf(outside))

        assertEquals("That file is outside the library.", error)
        assertTrue(outside.exists())
        assertEquals(listOf("kept"), LibraryCatalog.read(catalog).map { it.id })
        root.deleteRecursively()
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
