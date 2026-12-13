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
    fun rankForChatPrefersTitleMatchesOverRawBm25() {
        val hits = listOf(
            RagHit(
                "edibleplantdb.zim · Bauhinia forficata",
                "Bauhinia forficata",
                "An infusion of the leaves is used as a general tonic and blood purifier; soak the seeds in water.",
                99.0,
            ),
            RagHit("wikipedia.zim · Purified water", "Purified water", "Water treatment removes impurities.", 1.0),
        )
        val ranked = RagRetriever.rankForChat(hits, "how do I purify water")
        assertEquals("wikipedia.zim · Purified water", ranked.first().source)
    }

    @Test
    fun limitPerSourceKeepsTheSourceMixBroad() {
        val hits = listOf(
            RagHit("plant.zim · A", "A", "", 10.0),
            RagHit("plant.zim · B", "B", "", 9.0),
            RagHit("plant.zim · C", "C", "", 8.0),
            RagHit("wiki.zim · Water", "Water", "", 7.0),
        )
        val limited = RagRetriever.limitPerSource(hits, perSource = 2)
        assertEquals(
            listOf("plant.zim · A", "plant.zim · B", "wiki.zim · Water"),
            limited.map { it.source },
        )
    }

    @Test
    fun bestEffortRelevantDropsSingleWordMatches() {
        val hits = listOf(
            RagHit("plant.zim · Bauhinia", "Bauhinia", "A blood purifier used for fevers.", 10.0),
            RagHit("wiki.zim · Purified water", "Purified water", "Water purification methods.", 5.0),
        )
        val kept = RagRetriever.bestEffortRelevant(hits, "how do I purify water")
        assertEquals(listOf("wiki.zim · Purified water"), kept.map { it.source })
    }

    @Test
    fun noHitsPassesQuestionThrough() {
        val (prompt, label) = RagRetriever.buildPrompt("hello", emptyList())
        assertEquals("hello", prompt)
        assertNull(label)
    }
}
