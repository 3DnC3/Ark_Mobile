package com.example.arkmobile.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class WikipediaInstallTest {

    private fun tempDir(): File = File(System.getProperty("java.io.tmpdir"), "ark-wiki-${System.nanoTime()}").apply { mkdirs() }

    private fun entry(id: String, fileName: String, relativePath: String, bytes: Long) = CatalogEntry(
        id = id,
        filename = fileName,
        relativePath = relativePath,
        extension = ".zim",
        sizeBytes = bytes,
        sizeGB = LibraryCatalog.sizeGb(bytes),
        category = "09_Review_Unclassified",
        downloadUrl = "https://download.kiwix.org/zim/wikipedia/$fileName",
    )

    @Test
    fun replacingInstallSwapsCatalogAndDeletesOnlyAfterSuccess() {
        val root = tempDir()
        val catalog = File(root, "04_CATALOG/library_catalog.json")
        val oldName = "wikipedia_en_top_mini_2026-06.zim"
        val oldRelative = "03_ZIM_ARCHIVES\\09_Review_Unclassified\\$oldName"
        val oldFile = File(File(root, "03_ZIM_ARCHIVES/09_Review_Unclassified"), oldName).apply {
            parentFile.mkdirs()
            writeBytes(byteArrayOf(1, 2, 3))
        }
        val kept = entry("kept", "kept.pdf", "02_DOCUMENTS\\09_Review_Unclassified\\kept.pdf", 4L)
        LibraryCatalog.writeAtomically(catalog, listOf(entry("old", oldName, oldRelative, 3L), kept))

        val newName = "wikipedia_en_top1m_mini_2026-11.zim"
        val newRelative = "03_ZIM_ARCHIVES\\09_Review_Unclassified\\$newName"
        val destination = File(oldFile.parentFile, newName)
        val partial = File(oldFile.parentFile, "$newName.partial").apply { writeBytes(byteArrayOf(9, 8, 7, 6, 5)) }

        val error = LibraryCatalog.installReplacing(
            catalogFile = catalog,
            partial = partial,
            destination = destination,
            entry = entry("new", newName, newRelative, 5L),
            replacedRelativePaths = setOf(oldRelative),
            replacedFiles = listOf(oldFile),
        )
        assertNull(error)
        assertTrue(destination.isFile)
        assertEquals(5L, destination.length())
        assertFalse(partial.exists())
        assertFalse("replaced tier file must be removed after success", oldFile.exists())
        val rows = LibraryCatalog.read(catalog)
        assertEquals(listOf("kept", "new"), rows.map { it.id })
        assertEquals(5L, rows[1].sizeBytes)
    }

    @Test
    fun failedCatalogWriteKeepsTheReplacedArchiveAndRestoresThePartial() {
        val root = tempDir()
        val catalog = File(root, "04_CATALOG/library_catalog.json").apply {
            parentFile.mkdirs()
            writeText("not json")
        }
        val oldName = "wikipedia_en_top_mini_2026-06.zim"
        val oldFile = File(root, oldName).apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val newName = "wikipedia_en_top1m_mini_2026-11.zim"
        val destination = File(root, newName)
        val partial = File(root, "$newName.partial").apply { writeBytes(byteArrayOf(9, 8, 7, 6, 5)) }

        val error = LibraryCatalog.installReplacing(
            catalogFile = catalog,
            partial = partial,
            destination = destination,
            entry = entry("new", newName, "03_ZIM_ARCHIVES\\09_Review_Unclassified\\$newName", 5L),
            replacedRelativePaths = setOf("03_ZIM_ARCHIVES\\09_Review_Unclassified\\$oldName"),
            replacedFiles = listOf(oldFile),
        )
        assertTrue(error != null)
        assertTrue("previous working archive must survive a failed install", oldFile.isFile)
        assertEquals(3L, oldFile.length())
        assertFalse(destination.exists())
        assertTrue("the new download is restored as a resumable partial", partial.isFile)
        assertEquals(5L, partial.length())
    }

    @Test
    fun replacingDestinationSwapsTheFileOnlyAfterCatalogCommit() {
        val root = tempDir()
        val catalog = File(root, "library_catalog.json")
        val name = "manual.pdf"
        val relative = "02_DOCUMENTS\\09_Review_Unclassified\\$name"
        val destination = File(root, name).apply { writeBytes("old-edition".toByteArray()) }
        LibraryCatalog.writeAtomically(catalog, listOf(entry("ia", name, relative, 11L)))
        val partial = File(root, "$name.partial").apply { writeBytes("new-edition-v2".toByteArray()) }

        val error = LibraryCatalog.installReplacing(
            catalogFile = catalog,
            partial = partial,
            destination = destination,
            entry = entry("ia", name, relative, 14L),
            replacedRelativePaths = emptySet(),
            replacedFiles = emptyList(),
            replaceDestination = true,
        )
        assertNull(error)
        assertEquals("new-edition-v2", destination.readText())
        assertFalse(File(root, "$name.previous").exists())
        assertFalse(partial.exists())
        val rows = LibraryCatalog.read(catalog)
        assertEquals(1, rows.size)
        assertEquals(14L, rows[0].sizeBytes)
    }

    @Test
    fun failedCatalogWriteDuringReplacementRestoresTheOldFile() {
        val root = tempDir()
        val catalog = File(root, "library_catalog.json").apply { writeText("not json") }
        val name = "manual.pdf"
        val destination = File(root, name).apply { writeBytes("old-edition".toByteArray()) }
        val partial = File(root, "$name.partial").apply { writeBytes("new-edition-v2".toByteArray()) }

        val error = LibraryCatalog.installReplacing(
            catalogFile = catalog,
            partial = partial,
            destination = destination,
            entry = entry("ia", name, "02_DOCUMENTS\\09_Review_Unclassified\\$name", 14L),
            replacedRelativePaths = emptySet(),
            replacedFiles = emptyList(),
            replaceDestination = true,
        )
        assertTrue(error != null)
        assertEquals("old-edition", destination.readText())
        assertTrue("new download restored as resumable partial", partial.isFile)
        assertEquals("new-edition-v2", partial.readText())
        assertFalse(File(root, "$name.previous").exists())
    }

    @Test
    fun reinstallingTheSameFileIsIdempotent() {
        val root = tempDir()
        val catalog = File(root, "library_catalog.json")
        val name = "wikipedia_en_top_mini_2026-09.zim"
        val relative = "03_ZIM_ARCHIVES\\09_Review_Unclassified\\$name"
        val destination = File(root, name).apply { writeBytes(byteArrayOf(9, 8, 7, 6, 5)) }
        LibraryCatalog.writeAtomically(catalog, listOf(entry("wiki", name, relative, 5L)))
        val partial = File(root, "$name.partial").apply { writeBytes(byteArrayOf(9, 8, 7, 6, 5)) }

        val error = LibraryCatalog.installReplacing(
            catalogFile = catalog,
            partial = partial,
            destination = destination,
            entry = entry("wiki", name, relative, 5L),
            replacedRelativePaths = emptySet(),
            replacedFiles = emptyList(),
        )
        assertNull(error)
        assertFalse(partial.exists())
        assertEquals(1, LibraryCatalog.read(catalog).size)
        assertEquals(5L, destination.length())
    }
}
