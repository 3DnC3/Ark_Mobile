package com.example.arkmobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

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
        val report = LibraryIdentifySearch.report(
            labels = listOf(LabelScore("death cap", 0.8f)),
            hits = hits,
            libraryHasText = true,
            labelingFailed = false,
        )
        assertTrue(report.contains("Avoid"))
        assertTrue(report.contains("deadly poisonous"))
    }

    @Test
    fun genericPlantLabelDoesNotInventEdibility() {
        val labels = listOf(LabelScore("Plant", 0.9f), LabelScore("Flower", 0.6f))
        assertTrue(LibraryIdentifySearch.usefulLabels(labels).isEmpty())
        val report = LibraryIdentifySearch.report(
            labels = labels,
            hits = emptyList(),
            libraryHasText = true,
            labelingFailed = false,
        )
        assertTrue(report.contains("too general"))
        assertTrue(report.contains("Do not eat it"))
    }

    @Test
    fun emptyLibraryTellsTheUserToImportAGuide() {
        val report = LibraryIdentifySearch.report(
            labels = listOf(LabelScore("Dandelion", 0.7f)),
            hits = emptyList(),
            libraryHasText = false,
            labelingFailed = false,
        )
        assertTrue(report.contains("no extracted text"))
        assertTrue(report.contains("Do not eat it"))
    }
}
