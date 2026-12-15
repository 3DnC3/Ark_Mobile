package com.example.arkmobile.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PassageTextTest {

    @Test
    fun splitKeepsFileNamePageAndSection() {
        val text = """
            [Roasting - Page 4]
            Cook red meat until the centre reaches a safe temperature.

            [Page 2]
            Park trails and cookies are sold at the store.
        """.trimIndent()
        val passages = PassageText.split("guides/Cooking.pdf", text)
        assertEquals(2, passages.size)
        assertEquals("Cooking.pdf", passages[0].fileName)
        assertEquals("Roasting", passages[0].sectionTitle)
        assertEquals(4, passages[0].pageNumber)
        assertTrue(passages[0].text.contains("red meat"))
        assertEquals("Cooking.pdf", passages[1].fileName)
        assertNull(passages[1].sectionTitle)
        assertEquals(2, passages[1].pageNumber)
        assertEquals("Roasting · p. 4", PassageText.locator(passages[0].sectionTitle, passages[0].pageNumber))
        assertEquals("p. 2", PassageText.locator(passages[1].sectionTitle, passages[1].pageNumber))
    }

    @Test
    fun longSectionKeepsTheSamePageOnEveryWindow() {
        val body = "Cook the red meat safely. ".repeat(200)
        val text = "[Roasting - Page 9]\n$body"
        val passages = PassageText.split("Cooking.pdf", text)
        assertTrue(passages.size > 1)
        assertTrue(passages.all { it.pageNumber == 9 && it.sectionTitle == "Roasting" && it.fileName == "Cooking.pdf" })
        assertEquals(passages.indices.toList(), passages.map { it.ordinal })
    }

    @Test
    fun zimIsNotAPassageSource() {
        assertFalse(PassageText.isPassageSource("zim"))
        assertFalse(PassageText.isPassageSource(".ZIM"))
        assertFalse(PassageText.isPassageSource("mbtiles"))
        assertTrue(PassageText.isPassageSource("pdf"))
        assertTrue(PassageText.isPassageSource("md"))
    }

    @Test
    fun ftsQueryQuotesShortWordsAndPrefixesLongOnes() {
        val query = PassageText.ftsMatch(listOf("cook", "purification"))
        assertTrue(query!!.contains("\"cook\""))
        assertTrue(query.contains("\"cooking\""))
        assertFalse(query.contains("cookies"))
        assertFalse(query.contains("cook*"))
        assertTrue(query.contains("\"purif\"*"))
        assertNull(PassageText.ftsMatch(listOf("a", "of")))
    }

    @Test
    fun fallbackAcceptsCookingAndRejectsCookies() {
        assertTrue(PassageText.accepts("Cook red meat until it rests.", "cook"))
        assertTrue(PassageText.accepts("Cooking red meat takes time.", "cook"))
        assertFalse(PassageText.accepts("The park store sells cookies and maps.", "cook"))
        assertTrue(PassageText.accepts("Water purification removes germs.", "purify"))
    }
}
