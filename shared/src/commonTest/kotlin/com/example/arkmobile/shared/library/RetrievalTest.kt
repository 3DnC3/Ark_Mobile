package com.example.arkmobile.shared.library

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RetrievalTest {
    @Test
    fun cookDoesNotMatchCookiesAndPurifyMatchesPurification() {
        assertFalse(containsTerm("cookies and a park", "cook"))
        assertTrue(containsTerm("cooking the meat", "cook"))
        assertTrue(containsTerm("purification of water", "purify"))
    }

    @Test
    fun redMeatStaysOnTheCookingPassage() {
        val parks = Passage("Parks.pdf", "The park has trees and trails.", null, "Parks", SourceKind.DOCUMENT, "Parks.pdf")
        val cooking = Passage(
            "Cooking.txt",
            "To cook red meat, sear it in a hot pan until the outside browns.",
            null,
            "Roasting",
            SourceKind.DOCUMENT,
            "Cooking.txt",
        )
        val hits = mergeSources(listOf(parks, cooking), "How do you cook red meat?")
        assertEquals(listOf("Cooking.txt"), hits.map { it.source })
    }

    @Test
    fun shortFollowUpKeepsThePreviousQuestion() {
        val expanded = retrievalQuestion("what temperature?", "How do you cook red meat?", "Sear it hot.")
        assertTrue(expanded.contains("cook red meat"))
        assertTrue(expanded.contains("temperature"))
        val short = retrievalQuestion("How do you store rice?", "How do you cook red meat?", "Sear it.")
        assertTrue(short.contains("store rice"))
        assertTrue(short.contains("cook red meat"))
        assertEquals(
            "How do you store cooked rice?",
            retrievalQuestion("How do you store cooked rice?", "How do you cook red meat?", "Sear it."),
        )
    }

    @Test
    fun bibleIsSeparateFromASurvivalQuestion() {
        assertFalse(asksAboutBible("How do you purify water?"))
        assertTrue(asksAboutBible("What does the bible say about water?"))
        assertTrue(asksAboutBible("John 3:16"))
        val plan = planAnswer("What does the bible say about water?", emptyList(), null, null, "Not in the library.", "No Bible database.")
        assertTrue(plan.bible)
        assertTrue(plan.footer.contains("Bible"))
        assertFalse(plan.fromLibrary)
    }

    @Test
    fun missAndCitationStayExplicit() {
        val miss = planAnswer("How do you purify water?", emptyList(), null, null, "Not in the library.", "No Bible database.")
        assertEquals("Not in the library.", miss.footer)
        assertTrue(miss.prompt.contains("could not find this"))
        val hit = Passage("Manual.pdf", "Boil water for one minute.", 4, "Water", SourceKind.DOCUMENT, "Manual.pdf")
        val planned = planAnswer("How do you purify water?", listOf(hit), null, null, "Not in the library.", "No Bible database.")
        assertTrue(planned.fromLibrary)
        assertEquals("Sources: Manual.pdf · p. 4", planned.footer)
    }

    @Test
    fun pageLabelStaysOnEveryWindow() {
        val text = "[Roasting - Page 4]\n" + "word ".repeat(800)
        val passages = splitPassages("Cookbook.txt", text)
        assertTrue(passages.size > 1)
        assertTrue(passages.all { it.page == 4 && it.section == "Roasting" })
    }

    @Test
    fun htmlAndDocxDropTags() {
        assertTrue(htmlToText("<p>Boil &amp; cool</p><script>nope</script>").contains("Boil & cool"))
        assertFalse(htmlToText("<p>Boil</p><script>secret()</script>").contains("secret"))
        assertTrue(docxXmlToText("<w:p>Boil water</w:p><w:p>Cool it</w:p>").contains("Boil water"))
    }
}
