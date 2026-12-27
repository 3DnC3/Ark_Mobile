package com.example.arkmobile

import com.example.arkmobile.importing.ImportPlacement
import com.example.arkmobile.library.LibraryFileQuery
import com.example.arkmobile.library.LibraryFileVisibility
import com.example.arkmobile.library.LibraryPaths
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        assertTrue("02_Medical_Health" in LibraryPaths.categories)
    }

    @Test
    fun filterChoicesAreSharedByBothLibraryScreens() {
        assertEquals(
            listOf(
                LibraryFileQuery.FILTER_ALL,
                LibraryFileQuery.FILTER_DOCUMENTS,
                LibraryFileQuery.FILTER_ZIM,
                LibraryFileQuery.FILTER_MAPS,
            ) + LibraryPaths.categoryLabels.map { it.first } +
                LibraryFileQuery.FILTER_UNCATEGORIZED,
            LibraryFileQuery.filterChoices(),
        )
        assertFalse(LibraryFileQuery.filterChoices().contains("09_Review_Unclassified"))
        assertEquals(9, LibraryPaths.categoryLabels.size)
    }

    @Test
    fun categoryFiltersMatchBranchesLegacyFilesAndReview() {
        val root = tempDir()
        val library = File(root, "library")
        val medical = "02_Medical_Health"
        val otherInterests = "09_Other_Interests"
        val review = "09_Review_Unclassified"
        try {
            LibraryPaths.categoryLabels.forEach { (id, _) ->
                write(library, "02_DOCUMENTS/$id/$id.pdf")
            }
            write(library, "03_ZIM_ARCHIVES/$medical/medical-ref.zim")
            write(library, "04_MAPS/$medical/medical-trail.gpx")
            write(library, "02_DOCUMENTS/$medical/nested/medical-deep.pdf")
            write(library, "02_DOCUMENTS/$medical/skip.pdf.partial")
            write(library, "03_ZIM_ARCHIVES/$otherInterests/other-interests.zim")
            write(library, "02_DOCUMENTS/$review/pending.pdf")
            write(library, "04_MAPS/$review/pending-map.gpx")
            write(library, "documents/loose.txt")
            write(library, "documents/inbox/notes.txt")
            write(library, "maps/trail.gpx")
            write(library, "maps/trips/hike.gpx")
            write(library, "documents/$medical/outside.pdf")
            write(library, "custom/$medical/outside-custom.pdf")
            val extractedSidecar = write(
                library,
                "documents/extracted/by-id/00000000-0000-0000-0000-000000000001.txt",
            )
            val extractedLegacy = write(library, "documents/extracted/legacy.extracted.txt")
            val outsideLibrary = write(root, "documents/not-in-library.txt")

            assertEquals(
                listOf(
                    "loose.txt",
                    "notes.txt",
                    "pending.pdf",
                ),
                names(library, LibraryFileQuery.FILTER_UNCATEGORIZED),
            )
            listOf("maps/trail.gpx", "maps/trips/hike.gpx", "04_MAPS/$review/pending-map.gpx").forEach { relative ->
                val hidden = File(library, relative)
                assertTrue(hidden.isFile)
                assertEquals("x", hidden.readText())
                assertFalse(LibraryFileVisibility.isUserContent(library, hidden))
            }
            assertFalse(matches(library, "documents/loose.txt", medical))
            assertFalse(matches(library, "documents/inbox/notes.txt", medical))
            assertTrue(matches(library, "documents/loose.txt", LibraryFileQuery.FILTER_DOCUMENTS))
            assertTrue(matches(library, "documents/inbox/notes.txt", LibraryFileQuery.FILTER_DOCUMENTS))
            assertTrue(matches(library, "maps/trail.gpx", LibraryFileQuery.FILTER_MAPS))
            assertTrue(matches(library, "maps/trips/hike.gpx", LibraryFileQuery.FILTER_MAPS))
            assertFalse(matches(library, "maps/trail.gpx", LibraryFileQuery.FILTER_DOCUMENTS))
            assertFalse(matches(library, "documents/loose.txt", LibraryFileQuery.FILTER_MAPS))
            assertFalse(matches(library, "documents/loose.txt", LibraryFileQuery.FILTER_ZIM))

            LibraryPaths.categories.forEach { id ->
                val visibleStored = LibraryPaths.filesInCategory(library, id)
                    .filter { LibraryFileVisibility.isUserContent(library, it) }
                    .map { it.name.lowercase() }
                    .sorted()
                assertEquals(visibleStored, names(library, id))
            }
            val medicalTrail = File(library, "04_MAPS/$medical/medical-trail.gpx")
            assertTrue(medicalTrail.isFile)
            assertEquals("x", medicalTrail.readText())
            assertFalse(LibraryFileVisibility.isUserContent(library, medicalTrail))
            assertTrue(LibraryPaths.filesInCategory(library, medical).any { it.name == "medical-trail.gpx" })
            LibraryPaths.categoryLabels.forEach { (id, _) ->
                assertTrue(matches(library, "02_DOCUMENTS/$id/$id.pdf", id))
                LibraryPaths.categoryLabels
                    .map { it.first }
                    .filter { it != id }
                    .forEach { other ->
                        assertFalse(matches(library, "02_DOCUMENTS/$id/$id.pdf", other))
                    }
                assertFalse(matches(library, "02_DOCUMENTS/$id/$id.pdf", LibraryFileQuery.FILTER_UNCATEGORIZED))
            }

            assertTrue(matches(library, "03_ZIM_ARCHIVES/$otherInterests/other-interests.zim", otherInterests))
            assertTrue(matches(library, "03_ZIM_ARCHIVES/$otherInterests/other-interests.zim", LibraryFileQuery.FILTER_ZIM))
            assertFalse(
                matches(library, "03_ZIM_ARCHIVES/$otherInterests/other-interests.zim", LibraryFileQuery.FILTER_UNCATEGORIZED),
            )
            assertTrue(matches(library, "03_ZIM_ARCHIVES/$medical/medical-ref.zim", medical))
            assertTrue(matches(library, "03_ZIM_ARCHIVES/$medical/medical-ref.zim", LibraryFileQuery.FILTER_ZIM))
            assertFalse(matches(library, "03_ZIM_ARCHIVES/$medical/medical-ref.zim", LibraryFileQuery.FILTER_UNCATEGORIZED))
            assertTrue(matches(library, "04_MAPS/$medical/medical-trail.gpx", medical))
            assertTrue(matches(library, "04_MAPS/$medical/medical-trail.gpx", LibraryFileQuery.FILTER_MAPS))
            assertTrue(matches(library, "02_DOCUMENTS/$medical/nested/medical-deep.pdf", medical))
            assertTrue(matches(library, "02_DOCUMENTS/$medical/nested/medical-deep.pdf", LibraryFileQuery.FILTER_DOCUMENTS))

            assertTrue(matches(library, "02_DOCUMENTS/$review/pending.pdf", LibraryFileQuery.FILTER_UNCATEGORIZED))
            assertTrue(matches(library, "02_DOCUMENTS/$review/pending.pdf", LibraryFileQuery.FILTER_DOCUMENTS))
            assertTrue(matches(library, "04_MAPS/$review/pending-map.gpx", LibraryFileQuery.FILTER_UNCATEGORIZED))
            assertTrue(matches(library, "04_MAPS/$review/pending-map.gpx", LibraryFileQuery.FILTER_MAPS))
            LibraryPaths.categoryLabels.forEach { (id, _) ->
                assertFalse(matches(library, "02_DOCUMENTS/$review/pending.pdf", id))
            }

            assertFalse(matches(library, "documents/$medical/outside.pdf", medical))
            assertFalse(matches(library, "documents/$medical/outside.pdf", LibraryFileQuery.FILTER_UNCATEGORIZED))
            assertTrue(matches(library, "documents/$medical/outside.pdf", LibraryFileQuery.FILTER_DOCUMENTS))
            assertFalse(matches(library, "custom/$medical/outside-custom.pdf", medical))
            assertFalse(matches(library, "custom/$medical/outside-custom.pdf", LibraryFileQuery.FILTER_UNCATEGORIZED))
            assertFalse(matches(library, "custom/$medical/outside-custom.pdf", LibraryFileQuery.FILTER_DOCUMENTS))
            assertFalse(matches(library, "custom/$medical/outside-custom.pdf", LibraryFileQuery.FILTER_ZIM))
            assertFalse(matches(library, "custom/$medical/outside-custom.pdf", LibraryFileQuery.FILTER_MAPS))
            assertTrue(names(library, LibraryFileQuery.FILTER_ALL).contains("outside-custom.pdf"))

            assertFalse(LibraryFileQuery.listed(listOf(extractedLegacy)).any { it.name == extractedLegacy.name })
            assertFalse(LibraryFileVisibility.isUserContent(library, extractedSidecar))
            assertFalse(names(library, LibraryFileQuery.FILTER_ALL).any { it.contains("extracted") || it.endsWith(".partial") })
            assertFalse(LibraryPaths.filesInCategory(library, medical).any { it.name.endsWith(".partial") })

            assertFalse(LibraryFileQuery.matchesFilter(library, outsideLibrary, LibraryFileQuery.FILTER_DOCUMENTS))
            assertFalse(LibraryFileQuery.matchesFilter(library, outsideLibrary, LibraryFileQuery.FILTER_UNCATEGORIZED))
        } finally {
            root.deleteRecursively()
        }
    }

    private fun names(library: File, filterId: String): List<String> {
        return library.walkTopDown()
            .filter { it.isFile }
            .toList()
            .let { LibraryFileQuery.listed(it) }
            .filter { LibraryFileVisibility.isUserContent(library, it) }
            .filter { LibraryFileQuery.matchesFilter(library, it, filterId) }
            .map { it.name.lowercase() }
            .sorted()
    }

    private fun matches(library: File, relative: String, filterId: String): Boolean {
        return LibraryFileQuery.matchesFilter(library, File(library, relative), filterId)
    }

    private fun write(root: File, relative: String): File {
        val file = File(root, relative)
        file.parentFile?.mkdirs()
        file.writeText("x")
        return file
    }

    private fun tempDir(): File {
        return File(System.getProperty("java.io.tmpdir"), "ark-file-query-${System.nanoTime()}").apply { mkdirs() }
    }

    private fun file(path: String, bytes: Long): File {
        return object : File(path) {
            override fun isFile(): Boolean = true
            override fun length(): Long = bytes
            override fun lastModified(): Long = bytes
        }
    }
}
