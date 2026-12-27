package com.example.arkmobile.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ZimArticleIndexerTest {
    @Test
    fun resumeDoesNotDuplicateArticles() {
        val file = tempZim()
        val source = fake(
            ARCHIVE_A,
            listOf("A/a", "A/b", "A/c", "A/d"),
        )
        val passages = MemoryPassages()
        val checkpoints = MemoryCheckpoints()
        var hashes = 0
        val first = index(source, file, passages, checkpoints) { hashes += 1; "abc" }
        assertEquals(IndexJob.CONTINUE, first.job)
        assertEquals(ZimArticlePlan.Phase.INDEXING, first.phase)
        assertEquals("A/b", checkpoints.row!!.lastArticlePath)
        assertEquals(1, hashes)
        val reads = source.reads
        val second = index(source, file, passages, checkpoints) { hashes += 1; "abc" }
        assertEquals(IndexJob.NONE, second.job)
        assertEquals(ZimArticlePlan.Phase.COMPLETE, second.phase)
        assertFalse(second.embeddingPending)
        assertEquals(1, hashes)
        assertEquals(4, passages.rows.size)
        assertTrue(source.reads > reads)
        val afterSecond = source.reads
        val again = index(source, file, passages, checkpoints) { hashes += 1; "abc" }
        assertEquals(IndexJob.NONE, again.job)
        assertEquals(afterSecond, source.reads)
        assertEquals(1, hashes)
        file.delete()
    }

    @Test
    fun sameTitleInTwoArchivesDoesNotCollide() {
        val fileA = tempZim()
        val fileB = tempZim()
        val leftPassages = MemoryPassages()
        val rightPassages = MemoryPassages()
        val left = fake(ARCHIVE_A, listOf("A/Cat"), title = "Cat")
        val right = fake(ARCHIVE_B, listOf("A/Cat"), title = "Cat")
        index(left, fileA, leftPassages, MemoryCheckpoints(), limit = 4) { "a" }
        index(right, fileB, rightPassages, MemoryCheckpoints(), limit = 4) { "b" }
        val leftKey = leftPassages.rows.keys.single()
        val rightKey = rightPassages.rows.keys.single()
        assertTrue(leftKey != rightKey)
        val leftCitation = ZimArticlePlan.citation(
            StoredPassage(leftKey, "Cat", null, null, leftPassages.rows.getValue(leftKey).single().text),
        )
        val rightCitation = ZimArticlePlan.citation(
            StoredPassage(rightKey, "Cat", null, null, rightPassages.rows.getValue(rightKey).single().text),
        )
        assertEquals("Cat", leftCitation!!.title)
        assertEquals("Cat", rightCitation!!.title)
        assertEquals("A/Cat", leftCitation.url)
        assertEquals("A/Cat", rightCitation.url)
        fileA.delete()
        fileB.delete()
    }

    @Test
    fun oversizedAndEmptyArticlesAdvanceWithoutStalling() {
        val file = tempZim()
        val source = FakeArchive(
            ARCHIVE_A,
            listOf("A/big", "A/empty", "A/ok"),
            "en",
            mapOf(
                "A/big" to ZimArticleBody("A/big", "Big", "text/html", ByteArray(0), tooLarge = true),
                "A/empty" to ZimArticleBody(
                    "A/empty",
                    "Empty",
                    "text/html",
                    "<html><script>secret</script></html>".toByteArray(),
                    tooLarge = false,
                ),
                "A/ok" to ZimArticleBody(
                    "A/ok",
                    "Ready",
                    "text/plain",
                    "A readable note.".toByteArray(),
                    tooLarge = false,
                ),
            ),
        )
        val passages = MemoryPassages()
        val checkpoints = MemoryCheckpoints()
        val outcome = index(source, file, passages, checkpoints, limit = 4) { "abc" }
        assertEquals(IndexJob.NONE, outcome.job)
        assertEquals(1, outcome.failureCount)
        assertEquals(3, outcome.articlesProcessed)
        assertEquals(1, passages.rows.size)
        assertTrue(passages.rows.keys.single().contains("A%2Fok") || ZimArticlePlan.articlePathOf(passages.rows.keys.single()) == "A/ok")
        file.delete()
    }

    @Test
    fun changedStampClearsOnlyThatArchive() {
        val file = tempZim()
        val source = fake(ARCHIVE_A, listOf("A/a", "A/b"))
        val passages = MemoryPassages()
        val checkpoints = MemoryCheckpoints()
        var hashes = 0
        index(source, file, passages, checkpoints, limit = 4) { hashes += 1; "abc" }
        assertEquals(2, passages.rows.size)
        assertTrue(file.setLastModified(file.lastModified() + 60_000))
        val again = index(source, file, passages, checkpoints, limit = 4) { hashes += 1; "def" }
        assertEquals(listOf(ARCHIVE_A), passages.removed)
        assertEquals(2, hashes)
        assertEquals(IndexJob.NONE, again.job)
        assertEquals(2, passages.rows.size)
        assertEquals("def", checkpoints.row!!.contentSha256)
        file.delete()
    }

    @Test
    fun lostCompareAndSetDoesNotRewindTheCursor() {
        val file = tempZim()
        val source = fake(ARCHIVE_A, listOf("A/a", "A/b"))
        val passages = MemoryPassages()
        val checkpoints = MemoryCheckpoints()
        checkpoints.failNextSet = true
        val lost = index(source, file, passages, checkpoints, limit = 1) { "abc" }
        assertEquals(IndexJob.CONTINUE, lost.job)
        assertEquals(null, checkpoints.row!!.lastArticlePath)
        val kept = index(source, file, passages, checkpoints, limit = 1) { "abc" }
        assertEquals(IndexJob.CONTINUE, kept.job)
        assertEquals("A/a", checkpoints.row!!.lastArticlePath)
        assertEquals(1, passages.rows.size)
        file.delete()
    }

    @Test
    fun embeddingPendingFollowsTheRequiredVersion() {
        val file = tempZim()
        val source = fake(ARCHIVE_A, listOf("A/a"))
        val queued = index(
            source,
            file,
            MemoryPassages(),
            MemoryCheckpoints(),
            limit = 4,
            requiredEmbeddingVersion = 1,
        ) { "abc" }
        assertEquals(IndexJob.NONE, queued.job)
        assertTrue(queued.embeddingPending)
        val idle = index(
            source,
            file,
            MemoryPassages(),
            MemoryCheckpoints(),
            limit = 4,
            requiredEmbeddingVersion = 0,
        ) { "abc" }
        assertFalse(idle.embeddingPending)
        file.delete()
    }

    @Test
    fun powerPauseStopsBetweenArticlesAndResumesFromTheCheckpoint() {
        val file = tempZim()
        val source = fake(ARCHIVE_A, listOf("A/a", "A/b", "A/c", "A/d"))
        val passages = MemoryPassages()
        val checkpoints = MemoryCheckpoints()
        var checks = 0
        val first = ZimArticleIndexer.indexBatch(
            source = source,
            file = file,
            relativePath = "03_ZIM_ARCHIVES/09_Other_Interests/sample.zim",
            passages = passages,
            checkpoints = checkpoints,
            articleLimit = 4,
            requiredEmbeddingVersion = 0,
            nowMillis = 1_700_000_000_000,
            contentHash = { "abc" },
            shouldContinue = { checks += 1; checks <= 2 },
        )
        assertEquals(IndexJob.CONTINUE, first.job)
        assertEquals(2, first.articlesProcessed)
        assertEquals("A/b", checkpoints.row!!.lastArticlePath)
        assertEquals(ZimArticlePlan.Phase.INDEXING, checkpoints.row!!.phase)
        assertEquals(2, passages.rows.size)

        val second = index(source, file, passages, checkpoints, limit = 4) { "abc" }
        assertEquals(IndexJob.NONE, second.job)
        assertEquals(4, second.articlesProcessed)
        assertEquals(ZimArticlePlan.Phase.COMPLETE, second.phase)
        assertEquals(4, passages.rows.size)
        file.delete()
    }

    private fun index(
        source: FakeArchive,
        file: File,
        passages: MemoryPassages,
        checkpoints: MemoryCheckpoints,
        limit: Int = 2,
        requiredEmbeddingVersion: Int = 0,
        contentHash: (File) -> String,
    ) = ZimArticleIndexer.indexBatch(
        source = source,
        file = file,
        relativePath = "03_ZIM_ARCHIVES/09_Other_Interests/sample.zim",
        passages = passages,
        checkpoints = checkpoints,
        articleLimit = limit,
        requiredEmbeddingVersion = requiredEmbeddingVersion,
        nowMillis = 1_700_000_000_000,
        contentHash = contentHash,
    )

    private fun fake(archiveId: String, paths: List<String>, title: String = "Cat") = FakeArchive(
        archiveId,
        paths,
        "en",
        paths.associateWith { path ->
            ZimArticleBody(path, title, "text/plain", "Cats drink water and rest.".toByteArray(), false)
        },
    )

    private fun tempZim(): File {
        val file = File.createTempFile("zim-article-", ".zim")
        file.writeBytes(byteArrayOf(1, 2, 3, 4))
        return file
    }

    private class FakeArchive(
        override val archiveId: String,
        private val paths: List<String>,
        override val language: String?,
        private val bodies: Map<String, ZimArticleBody>,
    ) : ZimArticleSource {
        var reads: Int = 0
        override fun batch(afterPath: String?, limit: Int) = ZimArticlePlan.batch(paths, afterPath, limit)
        override fun read(path: String): ZimArticleBody? {
            reads += 1
            return bodies[path]
        }
        override fun close() = Unit
    }

    private class MemoryPassages : ZimPassageWriter {
        val rows = linkedMapOf<String, List<PassageText.Draft>>()
        val removed = mutableListOf<String>()
        override fun replace(
            articleKey: String,
            title: String,
            drafts: List<PassageText.Draft>,
            sizeBytes: Long,
            modifiedMs: Long,
        ) {
            rows[articleKey] = drafts
        }
        override fun removeArchive(archiveId: String) {
            removed += archiveId
            val prefix = ZimArticlePlan.passagePrefix(archiveId) ?: return
            rows.keys.removeAll { it.startsWith(prefix) }
        }
    }

    private class MemoryCheckpoints : ZimCheckpointStore {
        var row: ZimCheckpoint? = null
        var failNextSet = false
        override fun findByPath(relativePath: String) = row?.takeIf { it.relativePath == relativePath }
        override fun findByArchive(archiveId: String) =
            row?.takeIf { it.archiveId == ZimArticlePlan.normalizeArchiveId(archiveId) }
        override fun insertIfAbsent(row: ZimCheckpoint): Boolean {
            if (this.row != null) return false
            this.row = row
            return true
        }
        override fun save(row: ZimCheckpoint) {
            this.row = row
        }
        override fun compareAndSet(expectedLastPath: String?, row: ZimCheckpoint): Boolean {
            val current = this.row ?: return false
            if (current.lastArticlePath != expectedLastPath) return false
            if (failNextSet) {
                failNextSet = false
                return false
            }
            this.row = row
            return true
        }
        override fun delete(archiveId: String) {
            if (row?.archiveId == archiveId) row = null
        }
        override fun listRows(): List<ZimCheckpoint> = listOfNotNull(row)
    }

    private companion object {
        const val ARCHIVE_A = "0123456789abcdef0123456789abcdef"
        const val ARCHIVE_B = "fedcba9876543210fedcba9876543210"
    }
}
