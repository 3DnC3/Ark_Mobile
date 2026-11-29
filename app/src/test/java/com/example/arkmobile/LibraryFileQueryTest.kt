package com.example.arkmobile

import com.example.arkmobile.importing.ImportPlacement
import com.example.arkmobile.library.LibraryFileQuery
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LibraryFileQueryTest {

    @Test
    fun searchFilterAndSort() {
        val root = File("library-root")
        val guide = file("library-root/02_DOCUMENTS/02_Medical_Health/Guide.pdf", 300)
        val note = file("library-root/documents/notes.txt", 20)
        val map = file("library-root/04_MAPS/06_Nature_Outdoor_Geography/trail.gpx", 80)
        val files = listOf(guide, note, map)

        val medical = LibraryFileQuery.apply(
            root,
            files,
            query = "guide",
            filterId = LibraryFileQuery.FILTER_ALL,
            sort = LibraryFileQuery.Sort.NAME_ASC,
        )
        assertEquals(listOf(guide), medical)

        val documents = LibraryFileQuery.apply(
            root,
            files,
            query = "",
            filterId = LibraryFileQuery.FILTER_DOCUMENTS,
            sort = LibraryFileQuery.Sort.LARGEST,
        )
        assertEquals(listOf(guide, note), documents)

        val bySize = LibraryFileQuery.sortFiles(files, LibraryFileQuery.Sort.SMALLEST)
        assertEquals(listOf(note, map, guide), bySize)
    }

    @Test
    fun hidesPartialAndCatalogFiles() {
        val files = LibraryFileQuery.listed(
            listOf(
                file("library/a.pdf", 10),
                file("library/a.pdf.partial", 4),
                file("library/04_CATALOG/library_catalog.json", 2),
                file("library/documents/extracted/a.extracted.txt", 2),
            ),
        )
        assertEquals(listOf("a.pdf"), files.map { it.name })
    }

    @Test
    fun importFolderFollowsCategory() {
        val root = File("library")
        assertEquals(
            File("library/documents"),
            ImportPlacement.directory(root, "", "pdf"),
        )
        assertEquals(
            File("library/maps"),
            ImportPlacement.directory(root, "", "gpx"),
        )
        assertEquals(
            File("library/02_DOCUMENTS/02_Medical_Health"),
            ImportPlacement.directory(root, "02_Medical_Health", "pdf"),
        )
        assertNull(ImportPlacement.directory(root, "not-a-category", "pdf"))
        assertNull(ImportPlacement.directory(root, "", "exe"))
        assertTrue("02_Medical_Health" in com.example.arkmobile.library.LibraryPaths.categories)
    }

    private fun file(path: String, bytes: Long): File {
        return object : File(path) {
            override fun isFile(): Boolean = true
            override fun length(): Long = bytes
            override fun lastModified(): Long = bytes
        }
    }
}
