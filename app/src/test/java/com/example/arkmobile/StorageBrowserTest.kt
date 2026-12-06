package com.example.arkmobile

import com.example.arkmobile.importing.MarkerDirectoryGuard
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

        val library = File(root, "library")
        library.mkdirs()
        val refused = StorageBrowser.transfer(source, nested, listOf(root), move = true, library)
        assertEquals("A folder can't be placed inside itself.", refused.second)
        assertTrue(File(source, "note.txt").exists())

        val copied = StorageBrowser.transfer(source, root, listOf(root), move = false, library)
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

        val moved = StorageBrowser.transfer(file, destDir, listOf(root), move = true, library)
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

    @Test
    fun protectedMarkerDirectoriesAreLeftUnchanged() {
        val root = tempDir()
        val library = File(root, "library")
        val documents = File(library, "documents")
        val databases = File(library, "databases")
        documents.mkdirs()
        databases.mkdirs()
        val source = File(documents, "note.txt")
        source.writeText("keep")
        val movable = File(documents, "move-me.txt")
        movable.writeText("move")
        val pending = File(databases, "categorize-pending")
        pending.mkdirs()
        val held = File(databases, "categorize-held")
        held.mkdirs()
        val heldFile = File(held, "kept.txt")
        heldFile.writeText("held")

        assertEquals(
            MarkerDirectoryGuard.PROTECTED_MESSAGE,
            StorageBrowser.createFolder(databases, "categorize-staging", listOf(root), library),
        )
        assertFalse(File(databases, "categorize-staging").exists())
        assertNull(StorageBrowser.createFolder(databases, "categorize-pending-extra", listOf(root), library))

        val transferred = StorageBrowser.transfer(source, pending, listOf(root), move = true, library)
        assertEquals(MarkerDirectoryGuard.PROTECTED_MESSAGE, transferred.second)
        assertEquals("keep", source.readText())
        assertFalse(File(pending, "note.txt").exists())

        val renamed = StorageBrowser.rename(heldFile, "other.txt", listOf(root), library)
        assertEquals(MarkerDirectoryGuard.PROTECTED_MESSAGE, renamed.second)
        assertTrue(heldFile.isFile)
        assertFalse(File(held, "other.txt").exists())

        val staging = File(databases, "categorize-staging")
        val stagedChild = File(staging, "child.bin")
        stagedChild.parentFile?.mkdirs()
        stagedChild.writeText("child")
        assertEquals(MarkerDirectoryGuard.PROTECTED_MESSAGE, StorageBrowser.deleteTree(staging, listOf(root), library))
        assertEquals("child", stagedChild.readText())

        val nested = File(databases, "categorize-invalid/nested.txt")
        nested.parentFile?.mkdirs()
        nested.writeText("nested")
        val sibling = File(databases, "plain.txt")
        sibling.writeText("db")
        assertEquals(
            MarkerDirectoryGuard.PROTECTED_MESSAGE,
            StorageMaintenance.deleteEntry(library, databases, listOf(root), FakeLibraryDocumentIndex()),
        )
        assertTrue(nested.isFile)
        assertTrue(sibling.isFile)
        assertTrue(stagedChild.isFile)

        val lookalikeDir = File(databases, "categorize-pending-extra")
        val lookalike = File(lookalikeDir, "ok.txt")
        lookalike.parentFile?.mkdirs()
        lookalike.writeText("ok")
        assertNull(StorageBrowser.deleteTree(lookalike, listOf(root), library))
        assertFalse(lookalike.exists())
        assertTrue(lookalikeDir.isDirectory)
        val lookalikeKept = File(lookalikeDir, "still.txt")
        lookalikeKept.writeText("still")
        assertNull(StorageMaintenance.preflightDelete(library, listOf(lookalikeKept)))

        val catalog = LibraryFileIndex.catalogFile(library)
        LibraryCatalog.writeAtomically(
            catalog,
            listOf(entry("held", "kept.txt", "databases\\categorize-held\\kept.txt")),
        )
        val before = catalog.readText()
        assertEquals(
            MarkerDirectoryGuard.PROTECTED_MESSAGE,
            StorageMaintenance.noteMove(library, heldFile, File(documents, "kept.txt")),
        )
        assertEquals(before, catalog.readText())
        assertTrue(heldFile.isFile)

        val secret = File(pending, "secret.txt")
        secret.writeText("secret")
        val absent = File(pending, "gone.txt")
        listOf(listOf(movable, secret), listOf(secret, movable)).forEach { batch ->
            assertEquals(MarkerDirectoryGuard.PROTECTED_MESSAGE, StorageMaintenance.preflightDelete(library, batch))
        }
        assertEquals(MarkerDirectoryGuard.PROTECTED_MESSAGE, StorageMaintenance.preflightDelete(library, listOf(absent)))
        assertFalse(File(pending, "gone.txt.partial").exists())
        assertTrue(movable.isFile)
        assertTrue(secret.isFile)
        assertTrue(lookalikeKept.isFile)

        val maps = File(library, "maps")
        maps.mkdirs()
        val moved = StorageBrowser.transfer(movable, maps, listOf(root), move = true, library)
        assertNull(moved.second)
        assertFalse(movable.exists())
        assertTrue(moved.first?.isFile == true)
        root.deleteRecursively()
    }

    @Test
    fun protectedDescendantRefusesDirectoryDeleteAndCopy() {
        val zone = tempDir()
        val source = File(zone, "bundle")
        source.mkdirs()
        val early = File(source, "early.txt")
        early.writeText("early")
        val library = File(source, "library")
        val secret = File(library, "databases/categorize-pending/secret.txt")
        secret.parentFile?.mkdirs()
        secret.writeText("secret")
        val destParent = File(zone, "dest")
        destParent.mkdirs()

        assertEquals(
            MarkerDirectoryGuard.PROTECTED_MESSAGE,
            StorageBrowser.deleteTree(source, listOf(zone), library),
        )
        assertEquals("early", early.readText())
        assertEquals("secret", secret.readText())

        val copied = StorageBrowser.transfer(source, destParent, listOf(zone), move = false, library)
        assertEquals(MarkerDirectoryGuard.PROTECTED_MESSAGE, copied.second)
        assertFalse(File(destParent, "bundle").exists())
        assertEquals("early", early.readText())
        assertEquals("secret", secret.readText())
        zone.deleteRecursively()
    }

    @Test
    fun cleanupLeavesADestinationThatContainsAProtectedDescendant() {
        val zone = tempDir()
        val dest = File(zone, "partial-copy")
        dest.mkdirs()
        val early = File(dest, "early.txt")
        early.writeText("partial")
        val library = File(dest, "library")
        val secret = File(library, "databases/categorize-pending/secret.txt")
        secret.parentFile?.mkdirs()
        secret.writeText("secret")

        assertEquals(
            MarkerDirectoryGuard.PROTECTED_MESSAGE,
            MarkerDirectoryGuard.cleanupFailedCopy(library, dest),
        )
        assertEquals("partial", early.readText())
        assertEquals("secret", secret.readText())
        zone.deleteRecursively()
    }

    @Test
    fun nullLibraryRootRefusesTransferRenameCreateAndDelete() {
        val root = tempDir()
        val parent = File(root, "parent")
        parent.mkdirs()
        val file = File(parent, "note.txt")
        file.writeText("keep")
        val dest = File(root, "dest")
        dest.mkdirs()

        assertEquals(
            MarkerDirectoryGuard.UNRESOLVED_MESSAGE,
            StorageBrowser.transfer(file, dest, listOf(root), move = false, null).second,
        )
        assertFalse(File(dest, "note.txt").exists())
        assertEquals("keep", file.readText())

        assertEquals(
            MarkerDirectoryGuard.UNRESOLVED_MESSAGE,
            StorageBrowser.rename(file, "other.txt", listOf(root), null).second,
        )
        assertTrue(file.isFile)
        assertFalse(File(parent, "other.txt").exists())

        assertEquals(
            MarkerDirectoryGuard.UNRESOLVED_MESSAGE,
            StorageBrowser.createFolder(parent, "folder", listOf(root), null),
        )
        assertFalse(File(parent, "folder").exists())

        assertEquals(
            MarkerDirectoryGuard.UNRESOLVED_MESSAGE,
            StorageBrowser.deleteTree(file, listOf(root), null),
        )
        assertEquals("keep", file.readText())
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
