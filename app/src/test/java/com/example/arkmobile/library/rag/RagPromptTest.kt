package com.example.arkmobile.library.rag

import com.example.arkmobile.SourceLinkKind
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
        assertTrue(prompt.contains("Cite each claim by number or name like [1]"))
        assertTrue(prompt.contains("short headings for distinct aspects"))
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
    fun cookingQuestionDoesNotUseTheParksFile() {
        val hits = listOf(
            RagHit(
                "parks.zim · Red Rock Canyon",
                "Red Rock Canyon",
                "How visitors reach the red cliffs. The park store sells cookies and maps.",
                80.0,
            ),
            RagHit(
                "cooking.zim · Roasting red meat",
                "Roasting red meat",
                "Cook red meat until the centre reaches a safe temperature, then let it rest.",
                3.0,
            ),
        )
        val kept = RagRetriever.relevantOnly(hits, "How do you cook red meat?")
        assertEquals(listOf("cooking.zim · Roasting red meat"), kept.map { it.source })
    }

    @Test
    fun parksFileAloneDoesNotAnswerACookingQuestion() {
        val hits = listOf(
            RagHit(
                "parks.zim · Red Rock Canyon",
                "Red Rock Canyon",
                "How visitors reach the red cliffs. The park store sells cookies and maps.",
                80.0,
            ),
        )
        assertTrue(RagRetriever.relevantOnly(hits, "How do you cook red meat?").isEmpty())
    }

    @Test
    fun followUpKeepsTheCookingPassageAndDropsTheParksFile() {
        val question = RagRetriever.retrievalQuestion(
            current = "what temperature?",
            previousUser = "How do you cook red meat?",
            previousAnswer = "Cook it until the centre reaches a safe temperature, then let it rest.",
        )
        assertTrue(question.contains("what temperature?"))
        assertTrue(question.contains("How do you cook red meat?"))
        val hits = listOf(
            RagHit(
                "parks.zim · Red Rock Canyon",
                "Red Rock Canyon",
                "How visitors reach the red cliffs. The park store sells cookies and maps.",
                80.0,
            ),
            RagHit(
                "cooking.zim · Roasting red meat",
                "Roasting red meat",
                "Cook red meat until the centre reaches a safe temperature, then let it rest.",
                3.0,
            ),
        )
        val kept = RagRetriever.relevantOnly(hits, question)
        assertEquals(listOf("cooking.zim · Roasting red meat"), kept.map { it.source })
        val (prompt, _) = RagRetriever.buildPrompt(
            "what temperature?",
            kept,
            priorExchange = "Earlier question: How do you cook red meat?\nEarlier answer: Cook it until the centre reaches a safe temperature.",
        )
        assertTrue(prompt.contains("Earlier question: How do you cook red meat?"))
        assertTrue(prompt.contains("Question: what temperature?"))
        assertTrue(prompt.contains("Cite each claim by number or name like [1]"))
    }

    @Test
    fun answerInstructionCombinesAgreementsAndNamesConflicts() {
        val hits = listOf(
            RagHit("boiling.pdf", "Boiling", "Purify water by boiling it for one minute.", 4.0),
            RagHit("filters.pdf", "Filters", "Purify water with a filter and do not boil it.", 3.0),
        )
        val (prompt, label) = RagRetriever.buildPrompt("how do I purify water", hits)
        assertTrue(prompt.contains("Answer the question directly first."))
        assertTrue(prompt.contains("Combine facts the sources agree on into one answer."))
        assertTrue(prompt.contains("When sources disagree, say so and cite both."))
        assertTrue(prompt.contains("Cite each claim by number or name like [1]."))
        assertTrue(prompt.contains("Say what the sources do not cover."))
        assertTrue(prompt.contains("Do not invent facts, and do not summarize every source."))
        assertTrue(prompt.contains("Purify water by boiling it for one minute."))
        assertTrue(prompt.contains("Purify water with a filter and do not boil it."))
        assertTrue(prompt.contains("[1] boiling.pdf"))
        assertTrue(prompt.contains("[2] filters.pdf"))
        assertEquals("boiling.pdf; filters.pdf", label)
        assertFalse(prompt.contains("Edible / cooking"))
        assertFalse(prompt.contains("Medicinal uses / preparation"))
    }

    @Test
    fun newQuestionDoesNotReuseThePreviousSubject() {
        val question = RagRetriever.retrievalQuestion(
            current = "How do I construct a wooden storage box?",
            previousUser = "How do you cook red meat?",
            previousAnswer = "Cook it to a safe temperature.",
        )
        assertEquals("How do I construct a wooden storage box?", question)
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
    fun mergeKeepsFiveSourcesAndTwoPassagesEach() {
        val hits = (1..6).map { index ->
            RagHit(
                "source$index.pdf",
                "Purify water",
                "Purify water from source $index before drinking.",
                index.toDouble(),
            )
        } + listOf(
            // Same heading as the numbered passages, so relevance ties and the
            // raw score decides order. The cap then keeps this source's two
            // best passages and drops its third, plus the sixth source.
            RagHit("source6.pdf", "Purify water", "Purify water by boiling it.", 20.0),
            RagHit("source6.pdf", "Purify water", "Purify water with a clean filter.", 19.0),
        )
        val merged = RagRetriever.mergeSources(hits, "how do I purify water")
        assertEquals(
            listOf(
                "source6.pdf",
                "source6.pdf",
                "source5.pdf",
                "source4.pdf",
                "source3.pdf",
                "source2.pdf",
            ),
            merged.map { it.source },
        )
        assertFalse(merged.any { it.text.contains("source 6") })
        assertFalse(merged.any { it.source == "source1.pdf" })
    }

    @Test
    fun mergeDropsDuplicatePassageTextAndKeepsDisagreements() {
        val hits = listOf(
            RagHit("copy.pdf", "Boiling", "Purify water by boiling it for one minute.", 9.0),
            RagHit("original.pdf", "Boiling", "Purify water by boiling it for one minute.", 2.0),
            RagHit("filters.pdf", "Filters", "Purify water with a filter and do not boil it.", 4.0),
        )
        val merged = RagRetriever.mergeSources(hits, "how do I purify water")
        assertEquals(listOf("copy.pdf", "filters.pdf"), merged.map { it.source })
    }

    @Test
    fun mergeDoesNotAddAWeakPassage() {
        val hits = listOf(
            RagHit(
                "parks.zim · Red Rock Canyon",
                "Red Rock Canyon",
                "How visitors reach the red cliffs. The park store sells cookies and maps.",
                80.0,
            ),
            RagHit(
                "cooking.pdf",
                "Roasting · p. 4",
                "Cook red meat until the centre reaches a safe temperature, then let it rest.",
                3.0,
            ),
        )
        val merged = RagRetriever.mergeSources(hits, "How do you cook red meat?")
        assertEquals(listOf("cooking.pdf"), merged.map { it.source })
    }

    @Test
    fun mergeStaysInsideTheContextBudget() {
        val longText = "Purify water. " + "detail ".repeat(80)
        val hits = listOf(
            RagHit("big.pdf", "Purify water", longText, 50.0),
            RagHit("short.pdf", "Purify water", "Purify water.", 1.0),
        )
        val room = 80
        val merged = RagRetriever.mergeSources(hits, "how do I purify water", maxPromptChars = room)
        assertEquals(listOf("short.pdf"), merged.map { it.source })
        val packed = StringBuilder()
        merged.forEachIndexed { index, hit ->
            if (packed.isNotEmpty()) packed.append("\n\n")
            packed.append("[${index + 1}] ${hit.source} — ${hit.locator}: ${hit.text}")
        }
        assertTrue(packed.length <= RagRetriever.contextRoom(room))
    }

    @Test
    fun mergedDocumentZimAndBibleShareOneRank() {
        val hits = listOf(
            RagHit(
                "notes.zim · Purify water",
                "Purify water",
                "Purify water by boiling it.",
                80.0,
            ),
            RagHit(
                "Manual.pdf",
                "Filters · p. 2",
                "Purify water with a filter.",
                2.0,
            ),
            RagHit(
                "Bible (KJV)",
                "Exodus 15:25 (KJV)",
                "Purify water before drinking.",
                55.0,
            ),
        )
        val merged = RagRetriever.mergeSources(hits, "how do I purify water")
        assertEquals(
            listOf("notes.zim · Purify water", "Bible (KJV)", "Manual.pdf"),
            merged.map { it.source },
        )
        assertTrue(merged.all { it.score in 0.0..1.0 })
    }

    @Test
    fun sourceCitationsShowFileNameAndPage() {
        val hits = listOf(
            RagHit(
                "Manual.pdf",
                "Filters · p. 2",
                "Purify water with a filter.",
                3.0,
                linkKind = SourceLinkKind.DOCUMENT,
                linkTarget = "documents/Manual.pdf",
            ),
            RagHit(
                "Manual.pdf",
                "Boiling · p. 4",
                "Purify water by boiling it.",
                2.0,
                linkKind = SourceLinkKind.DOCUMENT,
                linkTarget = "documents/Manual.pdf",
            ),
            RagHit(
                "Manual.pdf",
                "Filters · p. 2",
                "A second note on the same page.",
                1.0,
                linkKind = SourceLinkKind.DOCUMENT,
                linkTarget = "documents/Manual.pdf",
            ),
            RagHit(
                "notes.zim · Purify water",
                "Purify water",
                "Purify water by boiling it.",
                4.0,
                linkKind = SourceLinkKind.ZIM_ARTICLE,
                linkTarget = "zim/notes.zim|A/Purify_water",
            ),
            RagHit(
                "Bible (KJV)",
                "Exodus 15:25 (KJV)",
                "Purify water before drinking.",
                5.0,
                linkKind = SourceLinkKind.BIBLE,
                linkTarget = "KJV:2:15:25",
            ),
            RagHit("trails.mbtiles", "trails.mbtiles", "A trail map.", 1.0),
        )
        val links = RagRetriever.sourceCitations(hits)
        assertEquals(
            listOf(
                "Manual.pdf · p. 2",
                "Manual.pdf · p. 4",
                "notes.zim · Purify water",
                "Bible (KJV) · Exodus 15:25 (KJV)",
            ),
            links.map { it.label },
        )
        assertEquals(listOf(2, 4, null, null), links.map { it.page })
        assertEquals(SourceLinkKind.DOCUMENT, links[0].kind)
        assertEquals("documents/Manual.pdf", links[0].target)
        assertEquals("KJV:2:15:25", links[3].target)
        val line = RagRetriever.sourceLine(links)
        assertTrue(line.startsWith("Sources: "))
        links.forEach { link -> assertTrue(line.contains(link.label)) }
    }

    @Test
    fun noHitsTellsTheModelTheLibraryHasNothing() {
        val (prompt, label) = RagRetriever.buildPrompt("hello", emptyList())
        assertNull(label)
        assertTrue(prompt.contains("No relevant passages were found"))
        assertTrue(prompt.contains("does not come from the library"))
        assertTrue(prompt.contains("general knowledge"))
        assertTrue(prompt.contains("Do not invent library sources"))
        assertTrue(prompt.contains("Question: hello"))
    }
}
