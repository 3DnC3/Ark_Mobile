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
        assertFalse(PassageText.isPassageSource("pmtiles"))
        assertFalse(PassageText.isPassageSource("hgt"))
        assertFalse(PassageText.isPassageSource("gguf"))
        assertFalse(PassageText.isPassageSource("zip"))
        assertTrue(PassageText.isPassageSource("pdf"))
        assertTrue(PassageText.isPassageSource("md"))
        assertTrue(PassageText.isPassageSource("docx"))
        assertTrue(PassageText.isPassageSource("doc"))
        assertTrue(PassageText.isPassageSource("rtf"))
        assertTrue(PassageText.isPassageSource("odt"))
        assertTrue(PassageText.isPassageSource("mobi"))
        assertTrue(PassageText.isPassageSource("xlsx"))
        assertTrue(PassageText.isPassageSource("xls"))
        assertTrue(PassageText.isPassageSource("ods"))
        assertTrue(PassageText.isPassageSource("pptx"))
        assertTrue(PassageText.isPassageSource("ppt"))
        assertTrue(PassageText.isPassageSource("html"))
        assertTrue(PassageText.isPassageSource("csv"))
        assertTrue(PassageText.isPassageSource("json"))
        assertTrue(PassageText.isPassageSource("xml"))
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

    @Test
    fun theEndOfALongDocumentStaysSearchable() {
        val opening = "Carry water up the hill. ".repeat(180)
        val text = "[Haul - Page 12]\n${opening}The closing marker is ENDSTONE.\n"
        val passages = PassageText.split("water.txt", text)
        assertTrue(passages.size > 1)
        assertTrue(passages.last().text.contains("ENDSTONE"))
        assertTrue(passages.all { it.pageNumber == 12 && it.sectionTitle == "Haul" && it.fileName == "water.txt" })
    }

    @Test
    fun aNumberedStepAndATableStayWhole() {
        val middle = "Hold direct pressure on the wound. ".repeat(120)
        val procedure = """
            [Bleeding]
            1. Check the airway.
            2. STEP2START ${middle.trim()} STEP2END
            3. Treat for shock.
        """.trimIndent()
        val passages = PassageText.split("aid.txt", procedure)
        val step = passages.single { it.text.contains("STEP2START") }
        assertTrue(step.text.contains("STEP2END"))
        assertTrue(step.text.contains("2."))
        val shock = passages.single { it.text.contains("3. Treat for shock") }
        assertFalse(shock.text.contains("STEP2START"))

        val small = """
            [Supplies]
            | Item | Amount |
            | --- | --- |
            | Water | 2 liters |
            | Salt | 1 pinch |
        """.trimIndent()
        val together = PassageText.split("pack.txt", small)
        assertEquals(1, together.size)
        assertTrue(together[0].text.contains("| Item | Amount |"))
        assertTrue(together[0].text.contains("| Water | 2 liters |"))

        val rows = (1..80).joinToString("\n") {
            "| Bandage $it | $it rolls of sterile cloth for the field kit |"
        }
        val large = "[Supplies]\n| Item | Amount |\n| --- | --- |\n$rows\n"
        val parts = PassageText.split("pack.txt", large)
        assertTrue(parts.size > 1)
        assertTrue(parts.all { it.sectionTitle == "Supplies" && it.text.contains("| Item | Amount |") })
        assertTrue(parts.any { it.text.contains("Bandage 1 |") })
        assertTrue(parts.any { it.text.contains("Bandage 80 |") })
    }

    @Test
    fun aNewSectionDoesNotKeepThePreviousWords() {
        val filler = "Boil the water for one full minute. ".repeat(80)
        val text = "[Boiling]\n$filler\n\n[Camp]\nOnly the ridge route remains.\n"
        val passages = PassageText.split("guide.txt", text)
        val camp = passages.filter { it.sectionTitle == "Camp" }
        assertTrue(camp.isNotEmpty())
        assertTrue(camp.all { !it.text.contains("Boil the water") })
        assertTrue(camp.any { it.text.contains("ridge route") })
    }

    @Test
    fun passageCapStopsBeforeTheEndAndClearsWhenComplete() {
        val text = "[Notes]\n" + "Carry water up the hill. ".repeat(400)
        val capped = PassageText.splitResult("notes.txt", text, maxPassages = 1)
        assertFalse(capped.complete)
        assertEquals(1, capped.drafts.size)
        assertEquals(PassageText.PASSAGE_CAP_NOTE, capped.note)
        assertTrue(PassageText.split("notes.txt", text).size > 1)
        assertNull(PassageText.storedIndexNote(true, capped.note))
        assertEquals(capped.note, PassageText.storedIndexNote(false, capped.note))
        assertEquals(PassageText.INDEX_NOTE_LIMIT, PassageText.storedIndexNote(false, "n".repeat(800))!!.length)
    }
}
