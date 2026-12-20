package com.example.arkmobile.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class GutenbergEpubCatalogTest {

    @Test
    fun everySheetRowIsADistinctEpubWithALibraryName() {
        val books = GutenbergEpubCatalog.books
        assertEquals(113, books.size)
        assertEquals(113, books.map { it.ebookId }.distinct().size)
        assertEquals(113, books.map { it.fileName.lowercase() }.distinct().size)
        val library = File("library")
        for (book in books) {
            assertTrue(book.url.startsWith("https://www.gutenberg.org/ebooks/"))
            assertTrue(book.url.contains(".epub"))
            assertTrue(book.ebookId.isNotBlank())
            assertTrue(book.fileName.endsWith(".epub"))
            assertTrue(book.fileName.contains("(${book.ebookId})"))
            assertTrue(book.sizeLabel.isNotBlank())
            assertNotNull(
                LibraryPaths.place(
                    library,
                    GutenbergEpubCatalog.folderId(book.category),
                    book.fileName,
                    "epub",
                ),
            )
        }
    }

    @Test
    fun categoriesFollowTheSheetAndUseExistingLibraryFolders() {
        assertEquals(
            listOf(
                "Engineering & Technology",
                "Food & Cooking",
                "General Reference",
                "Medical & Health",
                "Nature, Outdoor & Geophagy",
                "Preparedness & Survival",
                "Other Interest",
                "Science and Education",
                "Security and Privacy",
            ),
            GutenbergEpubCatalog.categories,
        )
        assertEquals(30, GutenbergEpubCatalog.booksIn("Engineering & Technology").size)
        assertEquals(3, GutenbergEpubCatalog.booksIn("Security and Privacy").size)
        assertEquals("04_Engineering_Technology", GutenbergEpubCatalog.folderId("Engineering & Technology"))
        assertEquals("06_Nature_Outdoor_Geography", GutenbergEpubCatalog.folderId("Nature, Outdoor & Geophagy"))
        assertEquals("09_Other_Interests", GutenbergEpubCatalog.folderId("Other Interest"))
        assertEquals("05_Science_Education", GutenbergEpubCatalog.folderId("Science and Education"))
        assertEquals("07_Security_Privacy", GutenbergEpubCatalog.folderId("Security and Privacy"))
        val first = GutenbergEpubCatalog.books.first()
        assertEquals("Concrete Construction: Methods and Costs", first.title)
        assertEquals("24855", first.ebookId)
        assertEquals("17.2 MB", first.sizeLabel)
        val carving = GutenbergEpubCatalog.books.first { it.ebookId == "22107" }
        assertEquals("Wood-Carving: Design and Workmanship", carving.title)
        assertEquals("Engineering & Technology", carving.category)
        assertEquals("4.3 MB", carving.sizeLabel)
    }

    @Test
    fun gutenbergCitationsAddOneOldPublicationCaution() {
        val book = GutenbergEpubCatalog.books.first { it.ebookId == "17439" }
        val path = "02_DOCUMENTS/02_Medical_Health/${book.fileName}"
        val caution = "Caution: Old Publication Information"
        assertTrue(GutenbergEpubCatalog.isLibraryFile(path))
        assertTrue(GutenbergEpubCatalog.isLibraryFile("${book.fileName} · p. 4"))
        assertFalse(GutenbergEpubCatalog.isLibraryFile("Ready.gov.zim"))
        val answered = GutenbergEpubCatalog.answerWithOldPublicationCaution(
            "Boil the water.",
            listOf(path),
            caution,
        )
        assertEquals("Boil the water.\n\n$caution", answered)
        assertEquals(
            answered,
            GutenbergEpubCatalog.answerWithOldPublicationCaution(answered, listOf(path), caution),
        )
        assertEquals(
            "Boil the water.",
            GutenbergEpubCatalog.answerWithOldPublicationCaution(
                "Boil the water.",
                listOf("notes.pdf"),
                caution,
            ),
        )
    }
}
