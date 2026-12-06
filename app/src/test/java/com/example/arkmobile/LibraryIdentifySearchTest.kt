package com.example.arkmobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LibraryIdentifySearchTest {

    @Test
    fun edibleLibraryNoteIsQuoted() {
        val hits = LibraryIdentifySearch.search(
            passages = listOf(
                LibraryPassage(
                    "wild-edibles.extracted.txt",
                    "Dandelion leaves are edible and can be eaten raw. The root can be roasted.",
                ),
            ),
            labels = listOf("Dandelion"),
        )
        assertEquals("wild-edibles", hits.single().sourceName)
        assertTrue(hits.single().eatNotes.single().contains("edible"))
        assertTrue(hits.single().avoidNotes.isEmpty())
    }

    @Test
    fun doNotEatIsAnAvoidNote() {
        val hits = LibraryIdentifySearch.search(
            passages = listOf(
                LibraryPassage(
                    "fungi.txt",
                    "The death cap is deadly poisonous. Do not eat it.",
                ),
            ),
            labels = listOf("death cap"),
        )
        assertTrue(hits.single().avoidNotes.isNotEmpty())
        assertTrue(hits.single().eatNotes.isEmpty())
        val report = LibraryIdentifySearch.report(hits)
        assertTrue(report.contains("fungi"))
        assertTrue(report.contains("deadly poisonous"))
        assertFalse(report.contains("Could not identify"))
    }

    @Test
    fun genericPlantLabelDoesNotInventEdibility() {
        val labels = listOf(LabelScore("Plant", 0.9f), LabelScore("Flower", 0.6f))
        assertTrue(LibraryIdentifySearch.usefulLabels(labels).isEmpty())
        assertEquals(LibraryIdentifySearch.COULD_NOT_IDENTIFY, LibraryIdentifySearch.report(emptyList()))
    }

    @Test
    fun noPassageSaysCouldNotIdentify() {
        assertEquals(
            LibraryIdentifySearch.COULD_NOT_IDENTIFY,
            LibraryIdentifySearch.report(emptyList()),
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
    fun oneMentionInsideABroadGuideIsNotAMatch() {
        val guide = "Mushrooms can be dangerous. Fire starting uses tinder. " +
            "Food procurement follows the season. A radio is useful in camp. " +
            "Carry water and a shelter plan for the night ahead. " +
            "Pack a paper map and a spare cord. ".repeat(30)
        val hits = LibraryIdentifySearch.search(
            passages = listOf(LibraryPassage("survival-manual.txt", guide)),
            labels = listOf("radio"),
        )
        assertTrue(hits.isEmpty())
        assertFalse(LibraryIdentifySearch.isAbout("survival-manual.txt", guide, "radio"))
    }

    @Test
    fun aPassageAboutTheObjectIsQuotedWithoutNeighboringTopics() {
        val handbook = "The radio needs a charged battery. Use the radio on a clear channel. " +
            "Mushrooms and fire starting are covered in another chapter. " +
            "Pack a paper map and a spare cord. ".repeat(30)
        val hits = LibraryIdentifySearch.search(
            passages = listOf(LibraryPassage("field-notes.txt", handbook)),
            labels = listOf("radio"),
        )
        assertEquals("field-notes", hits.single().sourceName)
        assertTrue(hits.single().excerpt.contains("charged battery"))
        assertFalse(hits.single().excerpt.contains("Mushrooms"))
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
