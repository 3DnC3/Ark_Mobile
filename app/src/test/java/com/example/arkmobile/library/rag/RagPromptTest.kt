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
    fun relevantOnlyDropsSingleTermMatches() {
        val hits = listOf(
            RagHit("plant.zim · Bauhinia", "Bauhinia", "A blood purifier used for fevers.", 10.0),
            RagHit("wiki.zim · Purified water", "Purified water", "Water purification methods.", 5.0),
        )
        val kept = RagRetriever.relevantOnly(hits, "how do I purify water")
        assertEquals(listOf("wiki.zim · Purified water"), kept.map { it.source })
    }

    @Test
    fun relevantOnlyReturnsNothingWhenNoPassageQualifies() {
        val hits = listOf(
            RagHit(
                "woodworking.zim · Red cedar storage box",
                "Red cedar storage box",
                "Sand it properly and attach the lid with brass screws.",
                80.0,
            ),
        )
        // One weak adjective ("red") plus a generic adverb must not admit a
        // woodworking passage for a cooking question.
        assertTrue(RagRetriever.relevantOnly(hits, "How do I properly cook red meat?").isEmpty())
    }

    @Test
    fun relevantOnlyKeepsCookingMaterialForCookingQuestion() {
        val hits = listOf(
            RagHit(
                "woodworking.zim · Red cedar storage box",
                "Red cedar storage box",
                "Sand it properly and attach the lid with brass screws.",
                80.0,
            ),
            RagHit(
                "cooking.zim · Roasting red meat",
                "Roasting red meat",
                "Cook red meat properly: use a thermometer and let it rest.",
                3.0,
            ),
        )
        val kept = RagRetriever.relevantOnly(hits, "How do I properly cook red meat?")
        assertEquals(listOf("cooking.zim · Roasting red meat"), kept.map { it.source })
    }

    @Test
    fun relevantOnlyKeepsWoodworkingMaterialForWoodworkingQuestion() {
        val hits = listOf(
            RagHit(
                "cooking.zim · Food storage and lunch box ideas",
                "Food storage and lunch box ideas",
                "Cook the meat first, then store it in a sealed box.",
                80.0,
            ),
            RagHit(
                "woodworking.zim · Build a storage box",
                "Build a storage box",
                "Construct a wooden storage box from these plans.",
                2.0,
            ),
        )
        val kept = RagRetriever.relevantOnly(hits, "How do I construct a wooden storage box?")
        assertEquals(listOf("woodworking.zim · Build a storage box"), kept.map { it.source })
    }

    @Test
    fun relevantOnlyIgnoresTermsTheLibraryCannotMatch() {
        val hits = listOf(
            RagHit(
                "woodworking.zim · Red cedar box",
                "Red cedar box",
                "Use red cedar and brass screws.",
                80.0,
            ),
            RagHit(
                "cooking.zim · Roasting red meat",
                "Roasting red meat",
                "Cook red meat until the centre reaches a safe temperature.",
                3.0,
            ),
        )
        // "properly" appears in no passage; it must not dilute the coverage of
        // the terms the library can match.
        val kept = RagRetriever.relevantOnly(hits, "How do I cook red meat properly?")
        assertEquals(listOf("cooking.zim · Roasting red meat"), kept.map { it.source })
    }

    @Test
    fun rankByRelevanceStopsZimFromOutrankingABetterDocument() {
        val zim = RagHit(
            "survival.zim · Red Cross first aid",
            "Red Cross first aid",
            "Boil water for one minute before drinking.",
            80.0, // the old hard-coded ZIM score
        )
        val document = RagHit(
            "Water Treatment Manual",
            "Water Treatment Manual · Page 4",
            "Purify water by boiling or filtering it.",
            2.0, // a modest BM25 score
        )
        val ranked = RagRetriever.rankByRelevance(listOf(zim, document), "how do I purify water")
        assertEquals("Water Treatment Manual", ranked.first().source)
        assertTrue(ranked.first().score > ranked.last().score)
        assertTrue(ranked.all { it.score in 0.0..1.0 })
    }

    @Test
    fun noHitsTellsTheModelTheLibraryHasNothing() {
        val (prompt, label) = RagRetriever.buildPrompt("hello", emptyList())
        assertNull(label)
        assertTrue(prompt.contains("No relevant passages were found"))
        assertTrue(prompt.contains("does not come from the library"))
        assertTrue(prompt.contains("Question: hello"))
    }
}
