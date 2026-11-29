package com.example.arkmobile

import com.example.arkmobile.library.CatalogEntry
import com.example.arkmobile.library.LibraryCatalog
import com.example.arkmobile.library.LibraryFileIndex
import com.example.arkmobile.storage.StorageBrowser
import com.example.arkmobile.storage.StorageMaintenance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class StorageBrowserTest {

    @Test
    fun filterKeepsFoldersAndSortsFiles() {
        val root = File("storage-root")
        val folder = entry(File(root, "Maps"), directory = true, size = 0, modified = 5)
        val note = entry(File(root, "notes.txt"), directory = false, size = 20, modified = 2)
        val photo = entry(File(root, "ridge.jpg"), directory = false, size = 80, modified = 9)
        val rows = listOf(photo, note, folder)

        val pictures = StorageBrowser.apply(rows, "", StorageBrowser.Kind.PICTURES, StorageBrowser.Sort.LARGEST)
        assertEquals(listOf("Maps", "ridge.jpg"), pictures.map { it.file.name })

        val byName = StorageBrowser.apply(rows, "e", StorageBrowser.Kind.ALL, StorageBrowser.Sort.NAME_ASC)
        assertEquals(listOf("notes.txt", "ridge.jpg"), byName.map { it.file.name })
    }

    @Test
    fun moveIntoItselfIsRefusedAndCopyAddsANumber() {
        val root = tempDir()
        val source = File(root, "field")
        source.mkdirs()
        File(source, "note.txt").writeText("keep")
        val nested = File(source, "inner")
        nested.mkdirs()

        val refused = StorageBrowser.transfer(source, nested, listOf(root), move = true)
        assertEquals("A folder can't be placed inside itself.", refused.second)
        assertTrue(File(source, "note.txt").exists())

        val copied = StorageBrowser.transfer(source, root, listOf(root), move = false)
        assertNull(copied.second)
        assertTrue(File(root, "field (1)/note.txt").isFile)
        assertEquals("keep", File(root, "field (1)/note.txt").readText())
        assertTrue(File(source, "note.txt").exists())
        root.deleteRecursively()
    }

    @Test
    fun moveUpdatesTheLibraryCatalogAndDeleteKeepsTheCatalogFile() {
        val root = tempDir()
        val library = File(root, "library")
        val fromDir = File(library, "documents")
        fromDir.mkdirs()
        val file = File(fromDir, "note.txt")
        file.writeText("field")
        val destDir = File(library, "maps")
        destDir.mkdirs()
        val catalog = LibraryFileIndex.catalogFile(library)
        LibraryCatalog.writeAtomically(
            catalog,
            listOf(entry("note", "note.txt", "documents\\note.txt")),
        )

        val moved = StorageBrowser.transfer(file, destDir, listOf(root), move = true)
        assertNull(moved.second)
        val dest = moved.first ?: error("missing destination")
        assertNull(StorageMaintenance.noteMove(library, file, dest))
        assertFalse(file.exists())
        assertTrue(dest.isFile)
        val listed = LibraryCatalog.read(catalog)
        assertEquals("maps\\note.txt", listed.single().relativePath)
        assertEquals("note.txt", listed.single().filename)

        val removed = StorageMaintenance.deleteEntry(library, catalog, listOf(root), FakeLibraryDocumentIndex())
        assertEquals(StorageMaintenance.KEPT_CATALOG, removed)
        assertTrue(catalog.exists())
        assertNull(StorageMaintenance.deleteEntry(library, dest, listOf(root), FakeLibraryDocumentIndex()))
        assertFalse(dest.exists())
        assertTrue(LibraryCatalog.read(catalog).isEmpty())
        root.deleteRecursively()
    }

    private fun entry(file: File, directory: Boolean, size: Long, modified: Long): StorageBrowser.Entry {
        return StorageBrowser.Entry(file, directory, size, modified)
    }

    private fun entry(id: String, filename: String, relativePath: String) = CatalogEntry(
        id = id,
        filename = filename,
        relativePath = relativePath,
        extension = ".txt",
        sizeBytes = 5,
        sizeGB = 0.0,
        category = "",
        downloadUrl = null,
    )

    private fun tempDir(): File {
        val dir = File(System.getProperty("java.io.tmpdir"), "ark-storage-${System.nanoTime()}")
        dir.mkdirs()
        return dir
    }
}
