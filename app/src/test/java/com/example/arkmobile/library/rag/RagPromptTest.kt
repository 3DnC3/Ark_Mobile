package com.example.arkmobile.library.rag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RagPromptTest {

    @Test
    fun promptAsksForStructuredCitedAnswer() {
        val hits = listOf(
            RagHit("edibleplantdb.zim · Dandelion", "Dandelion", "Dandelion leaves are edible.", 10.0),
        )
        val (prompt, label) = RagRetriever.buildPrompt("What is dandelion?", hits)
        assertTrue(prompt.contains("cite them by number or name like [1]"))
        assertTrue(prompt.contains("use short headings for distinct aspects"))
        // General chat must not force plant/medicine sections onto every answer.
        assertFalse(prompt.contains("Edible / cooking"))
        assertFalse(prompt.contains("Medicinal uses / preparation"))
        assertTrue(prompt.contains("[1] edibleplantdb.zim"))
        assertEquals("edibleplantdb.zim · Dandelion", label)
    }

    @Test
    fun noHitsPassesQuestionThrough() {
        val (prompt, label) = RagRetriever.buildPrompt("hello", emptyList())
        assertEquals("hello", prompt)
        assertNull(label)
    }
}
