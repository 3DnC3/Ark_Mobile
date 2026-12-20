package com.example.arkmobile.library

import com.example.arkmobile.library.rag.RagHit
import com.example.arkmobile.library.rag.RagRetriever
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class HybridSearchTest {
    @Test
    fun parseKeepsAQuotedPhraseAndATechnicalToken() {
        val query = HybridSearch.parse("use h2o and \"potable water\" now")
        assertEquals(listOf("potable water"), query.phrases)
        assertTrue(query.terms.contains("h2o"))
        assertTrue(query.terms.contains("use"))
        assertFalse(query.terms.contains("potable"))
        assertFalse(query.terms.contains("water"))
        assertFalse(query.terms.contains("and"))
        assertNull(query.categoryId)
    }

    @Test
    fun defaultQuerySearchesEveryFormatCategoryAndUncategorizedZimArticle() {
        val rows = sampleLibrary()
        val query = HybridSearch.parse("how do I purify water")
        val fused = HybridSearch.fuse(rows, emptyList(), query, HybridSearch.Limits(results = 10))
        assertEquals(setOf("guide.pdf", "recipes.epub", "note.txt", "notes.md"), fused.map { it.passage.fileName }.filter { it.endsWith("pdf") || it.endsWith("epub") || it.endsWith("txt") || it.endsWith("md") }.toSet())
        assertEquals(setOf(1L, 2L, 3L, 4L, 5L), fused.map { it.passage.passageId }.toSet())
        assertTrue(fused.any { ZimArticlePlan.isArticleKey(it.passage.relativePath) })
        assertTrue(fused.any { KnowledgeInventory.categoryOf(it.passage.relativePath) == null && !ZimArticlePlan.isArticleKey(it.passage.relativePath) })
    }

    @Test
    fun categoryFileAndPathFiltersAreOptIn() {
        val rows = sampleLibrary()
        val limits = HybridSearch.Limits(results = 10)
        val medical = HybridSearch.parse("how do I purify water", categoryId = "02_Medical_Health")
        assertEquals(
            listOf(1L),
            HybridSearch.fuse(rows, emptyList(), medical, limits).map { it.passage.passageId },
        )
        val named = HybridSearch.parse("how do I purify water", fileName = "recipes.epub")
        assertEquals(
            listOf(2L),
            HybridSearch.fuse(rows, emptyList(), named, limits).map { it.passage.passageId },
        )
        val prefix = HybridSearch.parse("how do I purify water", pathPrefix = "02_DOCUMENTS/08_General_Reference")
        assertEquals(
            listOf(4L),
            HybridSearch.fuse(rows, emptyList(), prefix, limits).map { it.passage.passageId },
        )
    }

    @Test
    fun zimCitationUsesTheArticleUrl() {
        val passage = sampleLibrary().first { it.passageId == 5L }
        val citation = HybridSearch.citation(passage)
        assertNotNull(citation)
        assertEquals("Water purification", citation!!.title)
        assertEquals("A/Water", citation.url)
        assertEquals("Boiling", citation.sectionTitle)
    }

    @Test
    fun hybridRanksAParaphraseTheKeywordListMisses() {
        val paraphrase = passage(
            1,
            "documents/field.txt",
            "Field notes.txt",
            "Heat the liquid until the organisms are dead and then let it cool before anyone consumes it.",
        )
        val keyword = passage(
            2,
            "documents/camp.txt",
            "Camp.txt",
            "Purify drinking water now.",
        )
        val query = HybridSearch.parse("how do I purify drinking water")
        val keywordOnly = HybridSearch.fuse(listOf(keyword), emptyList(), query)
        val hybrid = HybridSearch.fuse(listOf(keyword), listOf(paraphrase), query)
        assertEquals(listOf(2L), keywordOnly.map { it.passage.passageId })
        assertFalse(keywordOnly.any { it.passage.passageId == 1L })
        assertEquals(1L, hybrid.first().passage.passageId)
        assertTrue(hybrid.first().fromSemantic)
        assertFalse(hybrid.first().fromKeyword)
    }

    @Test
    fun quotedPhraseOutranksAPartialTermHit() {
        val exact = passage(
            1,
            "documents/a.txt",
            "a.txt",
            "Repair the potable water still before the next trip into the field.",
        )
        val partial = passage(
            2,
            "documents/b.txt",
            "b.txt",
            "Repair the potable supply and the water tank before leaving camp today.",
        )
        val query = HybridSearch.parse("repair the \"potable water\" still")
        val fused = HybridSearch.fuse(listOf(partial, exact), emptyList(), query)
        assertEquals(1L, fused.first().passage.passageId)
        assertTrue(fused.first().score > fused.last().score)
    }

    @Test
    fun neighborsAreAddedBesideTheSelectedHit() {
        val anchor = passage(
            10,
            "documents/manual.txt",
            "manual.txt",
            "Purify water by boiling it, then store the result in a clean jar.",
            ordinal = 2,
        )
        val before = anchor.copy(
            passageId = 9,
            text = "Gather clean containers before you start the treatment.",
            ordinal = 1,
        )
        val after = anchor.copy(
            passageId = 11,
            text = "Label the container with the date and the method used.",
            ordinal = 3,
        )
        val otherFile = after.copy(passageId = 12, relativePath = "documents/other.txt", ordinal = 2)
        val hits = HybridSearch.fuse(listOf(anchor), emptyList(), HybridSearch.parse("purify water"))
        val expanded = HybridSearch.expand(hits, listOf(before, anchor, after, otherFile))
        assertEquals(10L, expanded.first().passage.passageId)
        assertFalse(expanded.first().context)
        assertEquals(listOf(9L, 11L), expanded.drop(1).map { it.passage.passageId })
        assertTrue(expanded.drop(1).all { it.context })
        assertEquals(hits.first().score * 0.85, expanded[1].score, 0.000001)
        assertFalse(expanded.any { it.passage.passageId == 12L })
    }

    @Test
    fun secondPassIsSingleAndOnlyWhenKeywordEvidenceIsMissing() {
        val query = HybridSearch.parse("how do I purify drinking water")
        val keywordHit = HybridSearch.fuse(
            listOf(
                passage(
                    3,
                    "documents/a.txt",
                    "a.txt",
                    "Purify drinking water before you store it for later use in camp.",
                ),
            ),
            emptyList(),
            query,
        )
        assertNull(HybridSearch.secondQuery(query, keywordHit))

        val semantic = HybridSearch.fuse(
            emptyList(),
            listOf(
                passage(
                    4,
                    "documents/b.txt",
                    "Boiling notes.txt",
                    "Heat the liquid until the organisms are dead and then let it cool completely.",
                ),
            ),
            query,
        )
        val followUp = HybridSearch.secondQuery(query, semantic)
        assertNotNull(followUp)
        assertTrue(followUp!!.contains("boiling"))
        assertNull(HybridSearch.secondQuery(HybridSearch.parse(followUp), semantic))
        assertNull(HybridSearch.secondQuery(query, semantic, HybridSearch.Limits(maxPasses = 1)))
    }

    @Test
    fun identicalPassageTextKeepsTheHigherScore() {
        val text = "Purify water by boiling it for one minute before drinking."
        val better = passage(1, "documents/a.txt", "a.txt", text)
        val copy = passage(2, "documents/b.txt", "b.txt", "Purify  water by boiling it for one minute before drinking.")
        val query = HybridSearch.parse("purify water")
        val fused = HybridSearch.fuse(listOf(better), listOf(better, copy), query)
        assertEquals(1, fused.size)
        assertEquals(1L, fused.single().passage.passageId)
        assertTrue(fused.single().fromKeyword)
        assertTrue(fused.single().fromSemantic)
    }

    @Test
    fun fusionOfFiftyAndFiveHundredCandidatesStaysWithinTheJvmBudget() {
        val query = HybridSearch.parse("how do I purify water")
        val fiftyKeyword = (1..50).map { row(it.toLong()) }
        val fiftySemantic = (26..75).map { row(it.toLong()) }
        val fiftyStart = System.nanoTime()
        val fifty = HybridSearch.fuse(fiftyKeyword, fiftySemantic, query)
        val fiftyMs = (System.nanoTime() - fiftyStart) / 1_000_000.0
        val wideKeyword = (1..500).map { row(it.toLong()) }
        val wideSemantic = (251..750).map { row(it.toLong()) }
        val wideStart = System.nanoTime()
        val wide = HybridSearch.fuse(wideKeyword, wideSemantic, query)
        val wideMs = (System.nanoTime() - wideStart) / 1_000_000.0
        assertEquals(8, fifty.size)
        assertEquals(8, wide.size)
        assertTrue("fuse 50+50 took $fiftyMs ms", fiftyMs < 2_000.0)
        assertTrue("fuse 500+500 took $wideMs ms", wideMs < 2_000.0)
        File("build").mkdirs()
        File("build/hybrid-fuse-timing.txt").writeText(
            "fuse50ms=$fiftyMs\nfuse500ms=$wideMs\n",
        )
    }

    @Test
    fun semanticHitsBypassTheTermCoverageFloorAndKeepTheirScore() {
        val paraphrase = RagHit(
            source = "Field notes",
            locator = "Potable",
            text = "Heat the liquid until the organisms are dead and then let it cool before anyone consumes it.",
            score = 0.82,
            semantic = true,
        )
        val unrelated = RagHit(
            source = "Parks",
            locator = "Trails",
            text = "The park trail is open.",
            score = 80.0,
        )
        val kept = RagRetriever.relevantOnly(
            listOf(unrelated, paraphrase),
            "how do I purify drinking water",
        )
        assertEquals(listOf("Field notes"), kept.map { it.source })
        val ranked = RagRetriever.rankByRelevance(
            listOf(unrelated, paraphrase),
            "how do I purify drinking water",
        )
        assertEquals("Field notes", ranked.first().source)
        assertEquals(0.82, ranked.first().score, 0.0001)
        assertTrue(ranked.all { it.score in 0.0..1.0 })
    }

    private fun sampleLibrary(): List<LibraryPassage> {
        val zim = ZimArticlePlan.articleKey(ARCHIVE, "A/Water")!!
        return listOf(
            passage(1, "02_DOCUMENTS/02_Medical_Health/guide.pdf", "guide.pdf", "Purify water before drinking it from a stream."),
            passage(2, "02_DOCUMENTS/03_Food_Cooking/recipes.epub", "recipes.epub", "Purify water for cooking rice and beans."),
            passage(3, "documents/note.txt", "note.txt", "Purify water stored in a bottle overnight."),
            passage(4, "02_DOCUMENTS/08_General_Reference/notes.md", "notes.md", "Purify water and record the method in the log."),
            passage(5, zim, "Water purification", "Purify water by heating it until it rolls.", section = "Boiling"),
        )
    }

    private fun row(id: Long): LibraryPassage = passage(
        id,
        "documents/note$id.txt",
        "note$id.txt",
        "Passage $id discusses purification storage and field treatment of drinking supplies in detail.",
        ordinal = id.toInt(),
    )

    private fun passage(
        id: Long,
        path: String,
        name: String,
        text: String,
        section: String? = null,
        ordinal: Int = 0,
    ): LibraryPassage = LibraryPassage(
        passageId = id,
        relativePath = path,
        fileName = name,
        pageNumber = null,
        sectionTitle = section,
        text = text,
        ordinal = ordinal,
    )

    private companion object {
        const val ARCHIVE = "0123456789abcdef0123456789abcdef"
    }
}
