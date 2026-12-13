package com.example.arkmobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LibraryIdentifySearchTest {

    @Test
    fun genericPlantLabelDoesNotInventEdibility() {
        val labels = listOf(LabelScore("Plant", 0.9f), LabelScore("Flower", 0.6f))
        assertTrue(LibraryIdentifySearch.usefulLabels(labels).isEmpty())
        assertEquals(
            "Could not identify. Is there any additional information you can provide? " +
                "(color, size, location, markings, or a clearer close-up photo)",
            LibraryIdentifySearch.COULD_NOT_IDENTIFY,
        )
    }

    @Test
    fun explanationKeepsANameAndDropsAGenericWord() {
        assertEquals(listOf("dandelion"), LibraryIdentifySearch.explanationTerms("I think it is a dandelion"))
        assertEquals(listOf("death cap"), LibraryIdentifySearch.explanationTerms("death cap"))
        assertEquals(listOf("yellow flower"), LibraryIdentifySearch.explanationTerms("a yellow flower"))
        assertTrue(LibraryIdentifySearch.explanationTerms("it is a plant in a field").isEmpty())
    }

    @Test
    fun onlyTheMainObjectIsSearched() {
        val buried = listOf(
            LabelScore("Plant", 0.91f),
            LabelScore("Mobile phone", 0.82f),
            LabelScore("Food", 0.55f),
        )
        assertTrue(LibraryIdentifySearch.usefulLabels(buried).isEmpty())
        assertEquals(
            listOf("Mobile phone"),
            LibraryIdentifySearch.usefulLabels(
                listOf(LabelScore("Food", 0.55f), LabelScore("Mobile phone", 0.82f)),
            ),
        )
    }

    @Test
    fun textFilesUseIdSidecarsCategoryNotesAndSkipDatabases() {
        val root = File(System.getProperty("java.io.tmpdir"), "ark-identify-${System.nanoTime()}")
        try {
            File(root, "documents/extracted/by-id").mkdirs()
            File(root, "documents/extracted/by-id/11111111-1111-1111-1111-111111111111.txt")
                .writeText("Dandelion leaves are edible.")
            File(root, "documents/extracted/old.extracted.txt").writeText("legacy guide")
            File(root, "02_DOCUMENTS/03_Food_Cooking").mkdirs()
            File(root, "02_DOCUMENTS/03_Food_Cooking/notes.md").writeText("rosemary")
            File(root, "databases").mkdirs()
            File(root, "databases/secret.txt").writeText("hidden")
            val names = LibraryIdentifySearch.textFiles(root).map { it.name }.toSet()
            assertTrue(names.contains("11111111-1111-1111-1111-111111111111.txt"))
            assertTrue(names.contains("old.extracted.txt"))
            assertTrue(names.contains("notes.md"))
            assertFalse(names.contains("secret.txt"))
        } finally {
            root.deleteRecursively()
        }
    }
}
