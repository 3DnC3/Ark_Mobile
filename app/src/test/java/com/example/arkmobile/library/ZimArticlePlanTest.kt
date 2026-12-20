package com.example.arkmobile.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ZimArticlePlanTest {
    @Test
    fun batchesResumeAfterTheLastPath() {
        val all = listOf("A/a", "A/b", "A/c", "A/d")
        val first = ZimArticlePlan.batch(all, last = null, limit = 2)
        assertEquals(listOf("A/a", "A/b"), first.paths)
        assertFalse(first.reachedEnd)
        val second = ZimArticlePlan.batch(all, last = "A/b", limit = 2)
        assertEquals(listOf("A/c", "A/d"), second.paths)
        assertTrue(second.reachedEnd)
    }

    @Test
    fun pathFilterDropsAssetsAndKeepsArticleNamespaces() {
        val paths = listOf(
            "A/a",
            "A/b.png",
            "A/c",
            "C/www.nhs.uk/medicines/",
            "M/skip",
            "W/mainPage",
            "meta/Title",
            "style.css",
        )
        val first = ZimArticlePlan.batch(paths, last = null, limit = 2)
        assertEquals(listOf("A/a", "A/c"), first.paths)
        assertFalse(first.reachedEnd)
        val second = ZimArticlePlan.batch(paths, last = "A/c", limit = 2)
        assertEquals(listOf("C/www.nhs.uk/medicines/"), second.paths)
        assertTrue(second.reachedEnd)
        assertFalse(ZimArticlePlan.acceptsArticlePath("A/../secret"))
        assertFalse(ZimArticlePlan.acceptsArticlePath(""))
    }

    @Test
    fun identityUsesArchiveIdAndUrlNotTitle() {
        val left = ZimArticlePlan.articleKey(ARCHIVE_A, "A/Cat")
        val right = ZimArticlePlan.articleKey(ARCHIVE_B, "A/Cat")
        assertNotEquals(left, right)
        assertEquals("A/Cat", ZimArticlePlan.articlePathOf(left!!))
        assertEquals(ARCHIVE_A, ZimArticlePlan.archiveIdOf(left))
        assertTrue(ZimArticlePlan.isArticleKey(left))
        assertEquals(left, DocumentIndexRules.normalizeRelativePath(left))
        val directory = ZimArticlePlan.articleKey(ARCHIVE_A, "C/www.nhs.uk/medicines/")
        assertEquals("C/www.nhs.uk/medicines/", ZimArticlePlan.articlePathOf(directory!!))
        assertNull(ZimArticlePlan.articleKey(ARCHIVE_A, "A/../secret"))
        assertNull(ZimArticlePlan.articleKey("not-a-uuid", "A/Cat"))
        val dashed = ZimArticlePlan.normalizeArchiveId(
            "01234567-89ab-cdef-0123-456789abcdef",
        )
        assertEquals(ARCHIVE_A, dashed)
    }

    @Test
    fun citationKeepsTitleAndArticleUrl() {
        val key = ZimArticlePlan.articleKey(ARCHIVE_A, "A/Penicillin")!!
        val citation = ZimArticlePlan.citation(
            StoredPassage(key, "Penicillin", null, "Dosage", "Take one tablet."),
        )
        assertEquals("Penicillin", citation!!.title)
        assertEquals("A/Penicillin", citation.url)
        assertEquals("Dosage", citation.sectionTitle)
    }

    @Test
    fun middleAndEndPassagesStayDistinct() {
        val words = (1..2000).joinToString(". ") { index ->
            when (index) {
                500 -> "MIDDLEMARKER"
                2000 -> "ENDMARKER"
                else -> "word$index"
            }
        } + "."
        val split = PassageText.splitResult("Penicillin", "[Uses]\n\n$words")
        assertTrue(split.drafts.size >= 3)
        val middle = split.drafts.first { it.text.contains("MIDDLEMARKER") }
        val end = split.drafts.last()
        assertTrue(end.text.contains("ENDMARKER"))
        assertTrue(middle.ordinal < end.ordinal)
        assertFalse(end.text.contains("MIDDLEMARKER"))
        val key = ZimArticlePlan.articleKey(ARCHIVE_A, "A/Penicillin")!!
        val citation = ZimArticlePlan.citation(
            StoredPassage(key, end.fileName, end.pageNumber, end.sectionTitle, end.text),
        )
        assertEquals("Penicillin", citation!!.title)
        assertEquals("A/Penicillin", citation.url)
        assertEquals("Uses", end.sectionTitle)
    }

    @Test
    fun advanceIsCompareAndSetAndRecordsEmbeddingOnlyWhenComplete() {
        val moved = ZimArticlePlan.advance(
            storedLastPath = null,
            expectedLastPath = null,
            articlesProcessed = 0,
            failureCount = 0,
            passagesGenerated = 0,
            batchLastPath = "A/b",
            batchArticles = 2,
            batchFailures = 0,
            batchPassages = 3,
            reachedEnd = false,
            capped = false,
            storedEmbeddingVersion = 0,
            requiredEmbeddingVersion = 0,
            previousNote = null,
        )
        assertEquals("A/b", moved!!.lastArticlePath)
        assertEquals(ZimArticlePlan.Phase.INDEXING, moved.phase)
        assertFalse(moved.embeddingPending)
        assertNull(
            ZimArticlePlan.advance(
                storedLastPath = "A/b",
                expectedLastPath = null,
                articlesProcessed = 2,
                failureCount = 0,
                passagesGenerated = 3,
                batchLastPath = "A/b",
                batchArticles = 2,
                batchFailures = 0,
                batchPassages = 3,
                reachedEnd = false,
                capped = false,
                storedEmbeddingVersion = 0,
                requiredEmbeddingVersion = 1,
                previousNote = null,
            ),
        )
        val done = ZimArticlePlan.advance(
            storedLastPath = "A/b",
            expectedLastPath = "A/b",
            articlesProcessed = 2,
            failureCount = 0,
            passagesGenerated = 3,
            batchLastPath = "A/d",
            batchArticles = 2,
            batchFailures = 1,
            batchPassages = 2,
            reachedEnd = true,
            capped = false,
            storedEmbeddingVersion = 0,
            requiredEmbeddingVersion = 0,
            previousNote = null,
        )
        assertEquals(ZimArticlePlan.Phase.COMPLETE, done!!.phase)
        assertFalse(done.embeddingPending)
        assertEquals(4, done.articlesProcessed)
        assertEquals(1, done.failureCount)
        val queued = done.copy(
            embeddingPending = ZimArticlePlan.advance(
                storedLastPath = "A/b",
                expectedLastPath = "A/b",
                articlesProcessed = 2,
                failureCount = 0,
                passagesGenerated = 3,
                batchLastPath = "A/d",
                batchArticles = 2,
                batchFailures = 0,
                batchPassages = 2,
                reachedEnd = true,
                capped = false,
                storedEmbeddingVersion = 0,
                requiredEmbeddingVersion = 1,
                previousNote = null,
            )!!.embeddingPending,
        )
        assertTrue(queued.embeddingPending)
        val partial = ZimArticlePlan.advance(
            storedLastPath = null,
            expectedLastPath = null,
            articlesProcessed = 0,
            failureCount = 0,
            passagesGenerated = 0,
            batchLastPath = "A/b",
            batchArticles = 2,
            batchFailures = 0,
            batchPassages = 1,
            reachedEnd = false,
            capped = false,
            storedEmbeddingVersion = 0,
            requiredEmbeddingVersion = 1,
            previousNote = null,
        )
        assertFalse(partial!!.embeddingPending)
    }

    @Test
    fun chooseArchivePrefersTheOneAlreadyStarted() {
        val started = checkpoint("b.zim", ZimArticlePlan.Phase.INDEXING)
        val fresh = ZimArchiveCandidate("a.zim", 10, 10, null)
        val chosen = ZimArticlePlan.chooseArchive(
            listOf(fresh, ZimArchiveCandidate("b.zim", 10, 10, started)),
        )
        assertEquals("b.zim", chosen)
        assertFalse(ZimArticlePlan.needsWork(checkpoint("a.zim", ZimArticlePlan.Phase.COMPLETE), 10, 10))
        assertTrue(
            ZimArticlePlan.needsWork(
                checkpoint("a.zim", ZimArticlePlan.Phase.COMPLETE).copy(embeddingPending = true),
                10,
                10,
            ),
        )
        assertTrue(ZimArticlePlan.needsWork(checkpoint("a.zim", ZimArticlePlan.Phase.COMPLETE), 11, 10))
        assertFalse(ZimArticlePlan.needsWork(checkpoint("a.zim", ZimArticlePlan.Phase.FAILED), 10, 10))
        assertTrue(ZimArticlePlan.needsWork(checkpoint("a.zim", ZimArticlePlan.Phase.INDEXING), 10, 10))
    }

    private fun checkpoint(path: String, phase: ZimArticlePlan.Phase) = ZimCheckpoint(
        archiveId = ARCHIVE_A,
        relativePath = path,
        contentSha256 = "abc",
        phase = phase,
        lastArticlePath = null,
        articlesProcessed = 1,
        failureCount = 0,
        passagesGenerated = 1,
        embeddingVersion = 0,
        embeddingPending = false,
        sourceSizeBytes = 10,
        sourceModifiedMs = 10,
        language = "en",
        indexNote = null,
        updatedAtMs = 1,
    )

    private companion object {
        const val ARCHIVE_A = "0123456789abcdef0123456789abcdef"
        const val ARCHIVE_B = "fedcba9876543210fedcba9876543210"
    }
}
