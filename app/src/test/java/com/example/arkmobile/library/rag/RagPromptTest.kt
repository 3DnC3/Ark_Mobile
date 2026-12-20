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

    @Test
    fun plainHitEvidenceStaysOneLine() {
        val hit = RagHit("boiling.pdf", "Boiling", "Purify water by boiling it.", 4.0)
        assertEquals(
            "[1] boiling.pdf \u2014 Boiling: Purify water by boiling it.",
            RagRetriever.evidenceBlock(1, hit),
        )
    }

    @Test
    fun pdfEvidenceCitesThePage() {
        val hit = RagHit(
            source = "Guide.pdf",
            locator = "Boiling",
            text = "Boil water for one minute.",
            score = 1.0,
            linkKind = SourceLinkKind.DOCUMENT,
            linkTarget = "02_DOCUMENTS/02_Medical_Health/Guide.pdf",
            fileName = "Guide.pdf",
            sourceId = "doc-1",
            articleId = "41",
            pageNumber = 4,
            heading = "Boiling",
        )
        val links = RagRetriever.sourceCitations(listOf(hit))
        assertEquals("Guide.pdf \u00b7 p. 4", links.single().label)
        assertEquals(4, links.single().page)
        assertEquals("02_DOCUMENTS/02_Medical_Health/Guide.pdf", links.single().target)
        val (prompt, _) = RagRetriever.buildPrompt("How long do I boil water?", listOf(hit))
        assertTrue(prompt.contains("page: 4"))
        assertTrue(prompt.contains("file: Guide.pdf"))
        assertTrue(prompt.contains("source: doc-1"))
        assertTrue(prompt.contains("article: 41"))
        assertTrue(prompt.contains("heading: Boiling"))
        assertTrue(prompt.contains("Boil water for one minute."))
        assertTrue(prompt.contains("Do not invent a citation"))
        assertTrue(prompt.contains("[1] Guide.pdf"))
    }

    @Test
    fun epubEvidenceCitesTheFileAndHeading() {
        val hit = RagHit(
            source = "recipes.epub",
            locator = "Rice",
            text = "Rinse the rice, then simmer it until the water is absorbed.",
            score = 1.0,
            linkKind = SourceLinkKind.DOCUMENT,
            linkTarget = "02_DOCUMENTS/03_Food_Cooking/recipes.epub",
            fileName = "recipes.epub",
            sourceId = "doc-rice",
            articleId = "12",
            heading = "Rice",
        )
        val (prompt, _) = RagRetriever.buildPrompt("How do I cook rice?", listOf(hit))
        assertTrue(prompt.contains("file: recipes.epub"))
        assertTrue(prompt.contains("heading: Rice"))
        assertTrue(prompt.contains("Rinse the rice, then simmer it until the water is absorbed."))
        assertTrue(prompt.contains("[1] recipes.epub"))
        assertFalse(prompt.contains("page:"))
    }

    @Test
    fun zimEvidenceCitesTheArticleUrl() {
        val target = "03_ZIM_ARCHIVES/02_Medical_Health/medicines.zim|A/Water"
        val hit = RagHit(
            source = "medicines.zim \u00b7 Water purification",
            locator = "A/Water \u00b7 Boiling",
            text = "Heat water until it rolls.",
            score = 1.0,
            linkKind = SourceLinkKind.ZIM_ARTICLE,
            linkTarget = target,
            fileName = "medicines.zim",
            sourceId = "0123456789abcdef0123456789abcdef",
            articleId = "A/Water",
            heading = "Boiling",
            zimUrl = "A/Water",
        )
        val links = RagRetriever.sourceCitations(listOf(hit))
        assertEquals("medicines.zim \u00b7 Water purification", links.single().label)
        assertNull(links.single().page)
        assertEquals(target, links.single().target)
        assertEquals(SourceLinkKind.ZIM_ARTICLE, links.single().kind)
        val (prompt, _) = RagRetriever.buildPrompt("How do I purify water?", listOf(hit))
        assertTrue(prompt.contains("zim: A/Water"))
        assertTrue(prompt.contains("heading: Boiling"))
        assertTrue(prompt.contains("Heat water until it rolls."))
        assertTrue(prompt.contains("[1] medicines.zim"))
        assertFalse(prompt.contains("http://"))
        assertFalse(prompt.contains("https://"))
    }

    @Test
    fun promptCombinesPdfAndZimEvidence() {
        val hits = listOf(
            RagHit(
                source = "Guide.pdf",
                locator = "Boiling",
                text = "Boil water for one minute.",
                score = 2.0,
                linkKind = SourceLinkKind.DOCUMENT,
                linkTarget = "documents/Guide.pdf",
                fileName = "Guide.pdf",
                pageNumber = 4,
                heading = "Boiling",
            ),
            RagHit(
                source = "medicines.zim \u00b7 Water purification",
                locator = "A/Water \u00b7 Boiling",
                text = "Heat water until it rolls.",
                score = 1.0,
                linkKind = SourceLinkKind.ZIM_ARTICLE,
                linkTarget = "03_ZIM_ARCHIVES/02_Medical_Health/medicines.zim|A/Water",
                fileName = "medicines.zim",
                zimUrl = "A/Water",
                heading = "Boiling",
            ),
        )
        val (prompt, label) = RagRetriever.buildPrompt("How do I purify water?", hits)
        assertTrue(prompt.contains("[1] Guide.pdf"))
        assertTrue(prompt.contains("[2] medicines.zim"))
        assertTrue(prompt.contains("page: 4"))
        assertTrue(prompt.contains("zim: A/Water"))
        assertEquals("Guide.pdf; medicines.zim \u00b7 Water purification", label)
    }

    @Test
    fun conflictInstructionForbidsMergingContradictions() {
        val hits = listOf(
            RagHit("boiling.pdf", "Boiling", "Purify water by boiling it for one minute.", 4.0),
            RagHit("filters.pdf", "Filters", "Purify water with a filter and do not boil it.", 3.0),
        )
        val (prompt, _) = RagRetriever.buildPrompt("how do I purify water", hits)
        assertTrue(prompt.contains("Do not merge conflicting statements into one fact."))
        assertTrue(prompt.contains("When sources disagree, say so and cite both."))
        assertTrue(prompt.contains("Cite each claim by number or name like [1]."))
        assertTrue(prompt.contains("[1] boiling.pdf"))
        assertTrue(prompt.contains("[2] filters.pdf"))
        assertTrue(prompt.contains("Purify water by boiling it for one minute."))
        assertTrue(prompt.contains("Purify water with a filter and do not boil it."))
    }

    @Test
    fun emptyHitsSayTheLibraryEvidenceIsInsufficient() {
        val (prompt, label) = RagRetriever.buildPrompt("hello", emptyList())
        assertNull(label)
        assertTrue(prompt.contains("library evidence is insufficient"))
        assertTrue(prompt.contains("No relevant passages were found"))
        assertTrue(prompt.contains("does not come from the library"))
        assertTrue(prompt.contains("general knowledge"))
        assertTrue(prompt.contains("Do not invent library sources"))
        assertTrue(prompt.contains("Question: hello"))
    }

    @Test
    fun builtPromptDoesNotCallTheNetwork() {
        val hit = RagHit(
            source = "Guide.pdf",
            locator = "Boiling",
            text = "Boil water for one minute.",
            score = 1.0,
            fileName = "Guide.pdf",
            sourceId = "doc-1",
            articleId = "41",
            pageNumber = 4,
            heading = "Boiling",
        )
        val (prompt, _) = RagRetriever.buildPrompt("How long do I boil water?", listOf(hit))
        assertFalse(prompt.contains("http://"))
        assertFalse(prompt.contains("https://"))
    }

    @Test
    fun chapterPhraseStaysBesideTheFullHeading() {
        assertEquals("Chapter 3", RagRetriever.chapterOf("Chapter 3 Boiling"))
        assertEquals("chapter 12b", RagRetriever.chapterOf("See chapter 12b for rice"))
        assertNull(RagRetriever.chapterOf("Boiling"))
        assertNull(RagRetriever.chapterOf(null))
        val hit = RagHit(
            source = "Guide.pdf",
            locator = "Chapter 3 Boiling",
            text = "Boil water for one minute.",
            score = 1.0,
            fileName = "Guide.pdf",
            pageNumber = 9,
            chapter = RagRetriever.chapterOf("Chapter 3 Boiling"),
            heading = "Chapter 3 Boiling",
        )
        val block = RagRetriever.evidenceBlock(1, hit)
        assertTrue(block.contains("chapter: Chapter 3"))
        assertTrue(block.contains("heading: Chapter 3 Boiling"))
        assertTrue(block.contains("page: 9"))
        val links = RagRetriever.sourceCitations(
            listOf(hit.copy(linkKind = SourceLinkKind.DOCUMENT, linkTarget = "documents/Guide.pdf")),
        )
        assertEquals("Guide.pdf \u00b7 p. 9", links.single().label)
        assertEquals(9, links.single().page)
    }
}
