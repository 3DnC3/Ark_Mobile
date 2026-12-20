package com.example.arkmobile.library

import com.example.arkmobile.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LibraryFileGroupTest {

    @Test
    fun sameNameDifferentExtensionsBecomeOneTitle() {
        val root = tempDir()
        try {
            val pdf = write(root, "library/documents/Guide.pdf", 30)
            val epub = write(root, "library/documents/Guide.epub", 20)
            val meta = write(root, "library/documents/Guide.pdf.json", 5)
            val otherFolder = write(root, "library/documents/other/Guide.txt", 10)

            val groups = LibraryFileGroup.group(listOf(meta, epub, pdf, otherFolder))
            assertEquals(2, groups.size)

            val guide = groups.first()
            assertEquals("Guide", guide.title)
            assertEquals(listOf(pdf, epub, meta), guide.files)
            assertEquals(55L, guide.sizeBytes)
            assertTrue(guide.isBundle)
            assertFalse(guide.metadataOnly)
            assertTrue(R.string.library_kind_pdf in guide.kindResources())
            assertTrue(R.string.library_kind_epub in guide.kindResources())
            assertTrue(R.string.library_kind_metadata in guide.kindResources())

            val other = groups.last()
            assertEquals(listOf(otherFolder), other.files)
            assertEquals(10L, other.sizeBytes)
            assertFalse(other.isBundle)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun archiveMetadataSidecarJoinsItsDocumentTitle() {
        val root = tempDir()
        try {
            val pdf = write(root, "library/02_DOCUMENTS/Health/5 AKpan_text.pdf", 40)
            val meta = write(root, "library/02_DOCUMENTS/Health/5 AKpan_text_pdfmeta.json", 4)

            val groups = LibraryFileGroup.group(listOf(pdf, meta))
            assertEquals(1, groups.size)
            assertEquals("5 AKpan text", groups.single().title)
            assertEquals(listOf(pdf, meta), groups.single().files)
            assertEquals(44L, groups.single().sizeBytes)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun metadataOnlyBundleKeepsItsSubject() {
        val root = tempDir()
        try {
            val first = write(root, "library/documents/Field Guide_pdfmeta.json", 6)
            val second = write(root, "library/documents/Field Guide.pdf.json", 6)

            val groups = LibraryFileGroup.group(listOf(first, second))
            assertEquals(1, groups.size)
            val group = groups.single()
            assertTrue(group.metadataOnly)
            assertTrue(group.isBundle)
            assertEquals("Field Guide", group.title)
            assertEquals(setOf(first, second), group.files.toSet())
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun applyGroupsSearchesTitleAndSortsByBundleSize() {
        val root = tempDir()
        try {
            val alphaPdf = write(root, "library/documents/Alpha.pdf", 100)
            val alphaEpub = write(root, "library/documents/Alpha.epub", 100)
            val beta = write(root, "library/documents/Beta.pdf", 50)

            val largest = LibraryFileQuery.applyGroups(
                libraryDir = File(root, "library"),
                files = listOf(beta, alphaPdf, alphaEpub),
                query = "",
                filterId = LibraryFileQuery.FILTER_ALL,
                sort = LibraryFileQuery.Sort.LARGEST,
            )
            assertEquals(listOf("Alpha", "Beta"), largest.map { it.title })
            assertEquals(listOf(alphaPdf, alphaEpub), largest.first().files)

            val found = LibraryFileQuery.applyGroups(
                libraryDir = File(root, "library"),
                files = listOf(beta, alphaPdf, alphaEpub),
                query = "Alpha",
                filterId = LibraryFileQuery.FILTER_ALL,
                sort = LibraryFileQuery.Sort.NAME_ASC,
            )
            assertEquals(listOf("Alpha"), found.map { it.title })

            val byExtension = LibraryFileQuery.applyGroups(
                libraryDir = File(root, "library"),
                files = listOf(beta, alphaPdf, alphaEpub),
                query = ".epub",
                filterId = LibraryFileQuery.FILTER_ALL,
                sort = LibraryFileQuery.Sort.NAME_ASC,
            )
            assertEquals(listOf("Alpha"), byExtension.map { it.title })
        } finally {
            root.deleteRecursively()
        }
    }

    private fun tempDir(): File =
        File(System.getProperty("java.io.tmpdir"), "ark-file-group-${System.nanoTime()}").apply { mkdirs() }

    private fun write(root: File, relative: String, bytes: Int): File {
        val file = File(root, relative)
        file.parentFile?.mkdirs()
        file.writeBytes(ByteArray(bytes) { 'x'.code.toByte() })
        return file
    }
}
