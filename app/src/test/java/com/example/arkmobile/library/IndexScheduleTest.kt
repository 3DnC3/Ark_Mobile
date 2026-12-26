package com.example.arkmobile.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IndexScheduleTest {

    @Test
    fun unverifiedOrMismatchedDownloadIsNotIndexed() {
        assertEquals(IndexJob.SKIP, IndexSchedule.plan(request(verified = false)))
        assertEquals(IndexJob.SKIP, IndexSchedule.plan(request(readable = false, byteCount = 0)))
        assertEquals(IndexJob.SKIP, IndexSchedule.plan(request(byteCount = 40, expectedBytes = 50)))
        assertEquals(IndexJob.SKIP, IndexSchedule.plan(request(byteCount = 0, expectedBytes = 0)))
    }

    @Test
    fun verifiedPassageSourceIsKeywordWorkUntilTheIndexIsCurrent() {
        assertEquals(IndexJob.KEYWORD, IndexSchedule.plan(request()))
        assertEquals(IndexJob.NONE, IndexSchedule.plan(request(snapshot = indexed("pdf"))))
        assertEquals(
            IndexJob.KEYWORD,
            IndexSchedule.plan(
                request(
                    extension = "epub",
                    snapshot = indexed("epub").copy(fileChanged = true),
                ),
            ),
        )
        assertEquals(
            IndexJob.KEYWORD,
            IndexSchedule.plan(
                request(snapshot = indexed("pdf").copy(passageIndexVersion = 0)),
            ),
        )
        assertEquals(
            IndexJob.KEYWORD,
            IndexSchedule.plan(
                request(
                    snapshot = InventorySnapshot(
                        extension = "pdf",
                        extractionStatus = DocumentExtractionStatus.FAILED,
                    ),
                ),
            ),
        )
        assertEquals(
            IndexJob.KEYWORD,
            IndexSchedule.plan(
                request(
                    snapshot = InventorySnapshot(
                        extension = "pdf",
                        extractionStatus = DocumentExtractionStatus.EXTRACTING,
                    ),
                ),
            ),
        )
    }

    @Test
    fun passageCapUnsupportedAndMapsAreLeftAlone() {
        val capped = indexed("pdf").copy(
            indexComplete = false,
            passageIndexVersion = 0,
            indexNote = PassageText.PASSAGE_CAP_NOTE,
        )
        assertEquals(IndexJob.NONE, IndexSchedule.plan(request(snapshot = capped)))
        assertEquals(IndexJob.KEYWORD, IndexSchedule.plan(request(extension = "pptx")))
        assertEquals(IndexJob.NONE, IndexSchedule.plan(request(extension = "hgt")))
        assertEquals(IndexJob.NONE, IndexSchedule.plan(request(extension = "pmtiles")))
        assertEquals(IndexJob.NONE, IndexSchedule.plan(request(extension = "mbtiles")))
        assertEquals(IndexJob.NONE, IndexSchedule.plan(request(extension = "gpx")))
    }

    @Test
    fun zimIsDeferredOnlyAfterTheFileIsVerified() {
        assertEquals(IndexJob.SKIP, IndexSchedule.plan(request(extension = "zim", verified = false)))
        assertEquals(
            IndexJob.SKIP,
            IndexSchedule.plan(request(extension = "zim", byteCount = 10, expectedBytes = 12)),
        )
        assertEquals(IndexJob.DEFER_ARCHIVE, IndexSchedule.plan(request(extension = "zim")))
    }

    @Test
    fun missingPassageEvidenceSchedulesGenerationWhileCurrentIndexStaysUntouched() {
        val misleading = indexed("pdf").copy(passageIndexCurrent = false)
        assertEquals(IndexJob.KEYWORD, IndexSchedule.plan(request(snapshot = misleading)))

        val outdated = indexed("md").copy(
            passageIndexVersion = 0,
            passageIndexCurrent = false,
        )
        val report = IndexSchedule.reconcile(
            sources = listOf(
                source("documents/misleading.pdf", "pdf", snapshot = misleading),
                source("documents/outdated.md", "md", snapshot = outdated),
                source("documents/current.epub", "epub", snapshot = indexed("epub")),
            ),
            charging = true,
            storageLow = false,
            memoryBlocked = false,
        )

        assertEquals(
            listOf("documents/misleading.pdf", "documents/outdated.md"),
            report.keywordPaths,
        )
        assertTrue(report.withheldPaths.isEmpty())
        assertEquals(1, report.unchanged)
    }

    @Test
    fun embeddingGapIsRecordedAndNotTreatedAsKeywordWork() {
        val behind = indexed("pdf").copy(embeddingVersion = 0)
        assertEquals(IndexJob.EMBEDDING_RECORD, IndexSchedule.plan(request(snapshot = behind)))
        assertTrue(KnowledgeInventory.readyForEmbeddings(behind))
    }

    @Test
    fun backgroundWorkPausesForStorageOrMemoryAndUserWorkDoesNot() {
        assertEquals(
            IndexJob.KEYWORD,
            IndexSchedule.plan(request(background = false, storageLow = true, memoryBlocked = true)),
        )
        assertEquals(
            IndexJob.PAUSED,
            IndexSchedule.plan(request(background = true, storageLow = true)),
        )
        assertEquals(
            IndexJob.PAUSED,
            IndexSchedule.plan(request(background = true, memoryBlocked = true)),
        )
        assertEquals(
            IndexJob.NONE,
            IndexSchedule.plan(
                request(snapshot = indexed("pdf"), background = true, storageLow = true),
            ),
        )
        assertEquals(
            IndexJob.PAUSED,
            IndexSchedule.plan(
                request(
                    snapshot = indexed("pdf").copy(embeddingVersion = 0),
                    background = true,
                    storageLow = true,
                ),
            ),
        )
    }

    @Test
    fun batchIsLargerWhileChargingAndStopsWhenResourcesAreLow() {
        assertEquals(200, IndexSchedule.batchLimit(charging = true, storageLow = false, memoryBlocked = false))
        assertEquals(40, IndexSchedule.batchLimit(charging = false, storageLow = false, memoryBlocked = false))
        assertEquals(0, IndexSchedule.batchLimit(charging = true, storageLow = true, memoryBlocked = false))
        assertEquals(0, IndexSchedule.batchLimit(charging = true, storageLow = false, memoryBlocked = true))
        assertTrue(IndexSchedule.storageLow(availableBytes = 40, totalBytes = 1_000))
        assertFalse(IndexSchedule.storageLow(availableBytes = 50, totalBytes = 1_000))
        assertFalse(IndexSchedule.storageLow(availableBytes = -1, totalBytes = 1_000))
        assertFalse(IndexSchedule.storageLow(availableBytes = 10, totalBytes = 0))
    }

    @Test
    fun reconcileSchedulesOnlyTheWorkThatIsStillRequired() {
        val report = IndexSchedule.reconcile(
            sources = listOf(
                source("documents/done.pdf", "pdf", snapshot = indexed("pdf")),
                source("documents/new.pdf", "pdf"),
                source(
                    "documents/failed.pdf",
                    "pdf",
                    snapshot = InventorySnapshot(
                        extension = "pdf",
                        extractionStatus = DocumentExtractionStatus.FAILED,
                    ),
                ),
                source(
                    "documents/changed.pdf",
                    "pdf",
                    snapshot = indexed("pdf").copy(fileChanged = true),
                ),
                source(
                    "documents/capped.pdf",
                    "pdf",
                    snapshot = indexed("pdf").copy(
                        indexComplete = false,
                        passageIndexVersion = 0,
                        indexNote = PassageText.PASSAGE_CAP_NOTE,
                    ),
                ),
                source(
                    "documents/embed.pdf",
                    "pdf",
                    snapshot = indexed("pdf").copy(embeddingVersion = 0),
                ),
                source("03_ZIM_ARCHIVES/09_Other_Interests/wiki.zim", "zim"),
                source("maps/town.mbtiles", "mbtiles"),
                source("office/deck.pptx", "pptx"),
                source("documents/missing.pdf", "pdf", present = false),
            ),
            charging = true,
            storageLow = false,
            memoryBlocked = false,
        )

        assertEquals(
            listOf(
                "documents/changed.pdf",
                "documents/failed.pdf",
                "documents/new.pdf",
                "office/deck.pptx",
            ),
            report.keywordPaths,
        )
        assertTrue(report.withheldPaths.isEmpty())
        assertEquals(listOf("documents/embed.pdf"), report.embeddingPaths)
        assertEquals(listOf("03_ZIM_ARCHIVES/09_Other_Interests/wiki.zim"), report.deferredArchives)
        assertEquals(listOf("documents/missing.pdf"), report.absentPaths)
        assertEquals(3, report.unchanged)
        assertFalse(report.paused)
        assertFalse(report.keywordPaths.any { it.endsWith(".zim") })
    }

    @Test
    fun completedLibraryDoesNotScheduleWork() {
        val sources = listOf(
            source("documents/a.pdf", "pdf", snapshot = indexed("pdf")),
            source("documents/b.epub", "epub", snapshot = indexed("epub")),
        )
        val charging = IndexSchedule.reconcile(sources, charging = true, storageLow = false, memoryBlocked = false)
        val lowStorage = IndexSchedule.reconcile(sources, charging = true, storageLow = true, memoryBlocked = false)

        assertTrue(charging.keywordPaths.isEmpty())
        assertTrue(charging.withheldPaths.isEmpty())
        assertFalse(charging.paused)
        assertTrue(lowStorage.keywordPaths.isEmpty())
        assertFalse(lowStorage.paused)
    }

    @Test
    fun lowStorageHoldsKeywordWorkAndStillReportsTheArchive() {
        val sources = listOf(
            source("documents/new.pdf", "pdf"),
            source("03_ZIM_ARCHIVES/wiki.zim", "zim"),
        )
        val report = IndexSchedule.reconcile(
            sources,
            charging = true,
            storageLow = true,
            memoryBlocked = false,
        )

        assertTrue(report.keywordPaths.isEmpty())
        assertEquals(listOf("documents/new.pdf"), report.withheldPaths)
        assertEquals(listOf("03_ZIM_ARCHIVES/wiki.zim"), report.deferredArchives)
        assertTrue(report.paused)
    }

    @Test
    fun batteryBatchKeepsTheRemainderForTheNextPass() {
        val sources = (1..45).map { number ->
            source("documents/%03d.pdf".format(number), "pdf")
        }
        val report = IndexSchedule.reconcile(
            sources,
            charging = false,
            storageLow = false,
            memoryBlocked = false,
        )

        assertEquals(40, report.keywordPaths.size)
        assertEquals(5, report.withheldPaths.size)
        assertEquals("documents/001.pdf", report.keywordPaths.first())
        assertEquals("documents/040.pdf", report.keywordPaths.last())
        assertFalse(report.paused)
    }

    @Test
    fun workNameFollowsThePathAndRejectsTraversal() {
        val notes = IndexSchedule.workName("notes/guide.pdf")
        val other = IndexSchedule.workName("other/guide.pdf")
        assertEquals(notes, IndexSchedule.workName("notes\\guide.pdf"))
        assertTrue(notes != null && other != null && notes != other)
        assertFalse(notes!!.contains("guide"))
        assertTrue(notes.startsWith("library-index-"))
        assertNull(IndexSchedule.workName(""))
        assertNull(IndexSchedule.workName("../guide.pdf"))
        assertNull(IndexSchedule.workName("notes/../guide.pdf"))
        assertNull(IndexSchedule.workName("/notes/guide.pdf"))
    }

    private fun request(
        extension: String = "pdf",
        verified: Boolean = true,
        readable: Boolean = true,
        byteCount: Long = 100,
        expectedBytes: Long = 100,
        snapshot: InventorySnapshot = InventorySnapshot(
            extension = extension,
            registered = false,
            extractionStatus = null,
        ),
        background: Boolean = false,
        storageLow: Boolean = false,
        memoryBlocked: Boolean = false,
    ): IndexRequest = IndexRequest(
        extension = extension,
        verified = verified,
        readable = readable,
        byteCount = byteCount,
        expectedBytes = expectedBytes,
        snapshot = snapshot,
        background = background,
        storageLow = storageLow,
        memoryBlocked = memoryBlocked,
    )

    private fun indexed(extension: String): InventorySnapshot = InventorySnapshot(
        extension = extension,
        extractionStatus = DocumentExtractionStatus.READY,
        indexComplete = true,
        extractionVersion = KnowledgeInventory.EXTRACTION_VERSION,
        passageIndexVersion = KnowledgeInventory.PASSAGE_INDEX_VERSION,
        passageIndexCurrent = true,
        embeddingVersion = KnowledgeInventory.EMBEDDING_VERSION,
    )

    private fun source(
        path: String,
        extension: String,
        present: Boolean = true,
        snapshot: InventorySnapshot? = null,
    ): ObservedSource = ObservedSource(
        relativePath = path,
        extension = extension,
        byteCount = 100,
        readable = present,
        present = present,
        snapshot = snapshot,
    )
}
