package com.example.arkmobile.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.lang.management.ManagementFactory
import java.util.Locale
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Release checks for the offline index. Timings are this desktop JVM.
 * They are not phone, ONNX, libzim, or SQLite measurements.
 */
class IndexReliabilityTest {

    @Test
    fun lowStorageAndLowMemoryPauseBackgroundWorkOnly() {
        assertTrue(IndexSchedule.storageLow(availableBytes = 40, totalBytes = 1_000))
        assertFalse(IndexSchedule.storageLow(availableBytes = 200, totalBytes = 1_000))
        assertFalse(IndexSchedule.storageLow(availableBytes = -1, totalBytes = 1_000))
        assertEquals(IndexJob.PAUSED, IndexSchedule.plan(newPdf(background = true, memoryBlocked = true)))
        assertEquals(IndexJob.PAUSED, IndexSchedule.plan(newPdf(background = true, storageLow = true)))
        assertEquals(IndexJob.KEYWORD, IndexSchedule.plan(newPdf(background = false, memoryBlocked = true)))
        val held = IndexSchedule.reconcile(
            listOf(observed("documents/new.pdf", "pdf"), observed("03_ZIM_ARCHIVES/wiki.zim", "zim")),
            charging = true,
            storageLow = false,
            memoryBlocked = true,
        )
        assertTrue(held.keywordPaths.isEmpty())
        assertEquals(listOf("documents/new.pdf"), held.withheldPaths)
        assertEquals(listOf("03_ZIM_ARCHIVES/wiki.zim"), held.deferredArchives)
        assertTrue(held.paused)
    }

    @Test
    fun batteryUsesASmallerBatchThanCharging() {
        assertEquals(200, IndexSchedule.batchLimit(charging = true, storageLow = false, memoryBlocked = false))
        assertEquals(40, IndexSchedule.batchLimit(charging = false, storageLow = false, memoryBlocked = false))
        assertEquals(0, IndexSchedule.batchLimit(charging = true, storageLow = true, memoryBlocked = false))
        assertEquals(24, PassageEmbeddingPlan.batchLimit(charging = true))
        assertEquals(6, PassageEmbeddingPlan.batchLimit(charging = false))
    }

    @Test
    fun partialFileIsSkippedAndABrokenSidecarIsRequeued() {
        assertEquals(
            IndexJob.SKIP,
            IndexSchedule.plan(newPdf().copy(byteCount = 40, expectedBytes = 80)),
        )
        val action = KnowledgeInventory.checkpoint(
            extracting = true,
            extractedSizeBytes = 100,
            finalBytes = 40,
            backupBytes = -1,
            passagesMatchNewFile = false,
        )
        assertEquals(CheckpointAction.REQUEUE, action)
        assertNotEquals(CheckpointAction.COMMIT_NEW, action)
    }

    @Test
    fun interruptionRestoresAnIntactSidecarAndDoesNotClaimALostOne() {
        assertEquals(
            InterruptRecovery.RESTORE_PREVIOUS,
            KnowledgeInventory.recoverInterrupt(extractedSizeBytes = 100, sidecarBytes = 100),
        )
        assertTrue(
            KnowledgeInventory.indexCompleteAfterInterrupt(
                indexComplete = true,
                recovery = InterruptRecovery.RESTORE_PREVIOUS,
            ),
        )
        assertEquals(
            InterruptRecovery.REQUEUE,
            KnowledgeInventory.recoverInterrupt(extractedSizeBytes = 100, sidecarBytes = -1),
        )
        assertFalse(
            KnowledgeInventory.indexCompleteAfterInterrupt(
                indexComplete = true,
                recovery = InterruptRecovery.REQUEUE,
            ),
        )
        val longText = "Boil water for one full minute and then let it cool before anyone drinks it.\n\n".repeat(80)
        val capped = PassageText.splitResult("guide.pdf", longText, maxPassages = 1)
        assertFalse(capped.complete)
        assertEquals(PassageText.PASSAGE_CAP_NOTE, capped.note)
        assertEquals(1, capped.drafts.size)
    }

    @Test
    fun deletionAndReplacementChangeTheIndexAndLeaveTheDecisionOnThePath() {
        val removed = LibraryIndexUpkeep.decide(
            tracked = listOf(LibraryIndexUpkeep.Tracked("documents/gone.pdf", 10, 1)),
            present = emptyList(),
            contentKey = { error("a missing file is not hashed") },
        )
        assertEquals(LibraryIndexUpkeep.Action.REMOVE, removed.getValue("documents/gone.pdf"))
        assertEquals(GeneratedIndex.DROP, KnowledgeInventory.generatedIndex(removed.getValue("documents/gone.pdf")))

        val replaced = LibraryIndexUpkeep.decide(
            tracked = listOf(LibraryIndexUpkeep.Tracked("documents/guide.pdf", 10, 1)),
            present = listOf(LibraryIndexUpkeep.Present("documents/guide.pdf", 20, 2)),
            contentKey = { error("a unique size is not hashed") },
        )
        assertEquals(LibraryIndexUpkeep.Action.REINDEX, replaced.getValue("documents/guide.pdf"))
        assertEquals(GeneratedIndex.KEEP, KnowledgeInventory.generatedIndex(LibraryIndexUpkeep.Action.REINDEX))
    }

    @Test
    fun unchangedAndDuplicateCopiesAreNotIndexedAgain() {
        val actions = LibraryIndexUpkeep.decide(
            tracked = listOf(
                LibraryIndexUpkeep.Tracked("documents/a.pdf", 10, 1),
                LibraryIndexUpkeep.Tracked("documents/b.pdf", 10, 1),
            ),
            present = listOf(
                LibraryIndexUpkeep.Present("documents/a.pdf", 10, 1),
                LibraryIndexUpkeep.Present("documents/b.pdf", 10, 1),
            ),
            contentKey = { "same-bytes" },
        )
        assertEquals(LibraryIndexUpkeep.Action.UNCHANGED, actions.getValue("documents/a.pdf"))
        assertEquals(LibraryIndexUpkeep.Action.DUPLICATE, actions.getValue("documents/b.pdf"))
        assertEquals(GeneratedIndex.DROP, KnowledgeInventory.generatedIndex(LibraryIndexUpkeep.Action.DUPLICATE))
        val indexed = ready("pdf")
        assertEquals(IndexingStatus.FULLY_INDEXED, KnowledgeInventory.status(indexed))
        assertFalse(KnowledgeInventory.needsProcessing(indexed))
        assertEquals(IndexJob.NONE, IndexSchedule.plan(newPdf(snapshot = indexed)))
    }

    @Test
    fun cappedOrFailedWorkIsNotReportedAsFullyIndexed() {
        val capped = ready("pdf").copy(
            indexComplete = false,
            passageIndexVersion = 0,
            embeddingVersion = 0,
            indexNote = PassageText.PASSAGE_CAP_NOTE,
        )
        assertEquals(IndexingStatus.KEYWORD_INDEXED, KnowledgeInventory.status(capped))
        assertFalse(KnowledgeInventory.readyForEmbeddings(capped))
        assertFalse(KnowledgeInventory.needsProcessing(capped))
        val failed = InventorySnapshot(
            extension = "pdf",
            extractionStatus = DocumentExtractionStatus.FAILED,
        )
        assertEquals(IndexingStatus.FAILED, KnowledgeInventory.status(failed))
        assertNotEquals(IndexingStatus.FULLY_INDEXED, KnowledgeInventory.status(failed))
        assertEquals(IndexJob.KEYWORD, IndexSchedule.plan(newPdf(snapshot = failed)))
    }

    @Test
    fun severalArchivesStayDeferredAndTheEarliestUnfinishedOneIsChosen() {
        val archives = listOf(
            observed("03_ZIM_ARCHIVES/b.zim", "zim"),
            observed("03_ZIM_ARCHIVES/a.zim", "zim"),
            observed("03_ZIM_ARCHIVES/c.zim", "zim"),
        )
        val report = IndexSchedule.reconcile(archives, charging = true, storageLow = false, memoryBlocked = false)
        assertTrue(report.keywordPaths.isEmpty())
        assertEquals(
            listOf("03_ZIM_ARCHIVES/a.zim", "03_ZIM_ARCHIVES/b.zim", "03_ZIM_ARCHIVES/c.zim"),
            report.deferredArchives,
        )
        val chosen = ZimArticlePlan.chooseArchive(
            archives.map { ZimArchiveCandidate(it.relativePath, it.byteCount, 1, null) },
        )
        assertEquals("03_ZIM_ARCHIVES/a.zim", chosen)
    }

    @Test
    fun defaultSearchKeepsEveryCategoryAndARestartKeepsTheSameJobName() {
        val query = HybridSearch.parse("how do I purify water")
        assertNull(query.categoryId)
        assertNull(query.pathPrefix)
        assertNull(query.fileName)
        val flat = passage(1, "documents/note.txt", "Purify water by boiling it.")
        val article = passage(
            2,
            "zim/0123456789abcdef0123456789abcdef/A%2FWater",
            "Heat water until it rolls.",
        )
        assertTrue(HybridSearch.allowed(flat, query))
        assertTrue(HybridSearch.allowed(article, query))
        val medical = HybridSearch.parse("purify water", categoryId = "02_Medical_Health")
        assertFalse(HybridSearch.allowed(flat, medical))
        val name = IndexSchedule.workName("documents/guide.pdf")
        assertEquals(name, IndexSchedule.workName("documents/guide.pdf"))
        assertEquals(name, IndexSchedule.workName("documents\\guide.pdf"))
    }

    @Test
    fun measuredDesktopThroughput() {
        val paragraph = "Boil water for one minute then cool it in a clean jar before drinking.\n\n"
        val text = paragraph.repeat(20_000)
        val words = text.split(Regex("\\s+")).count { it.isNotEmpty() }
        val splitStart = System.nanoTime()
        val split = PassageText.splitResult("large.pdf", text)
        val splitMs = elapsedMs(splitStart)
        assertTrue(split.complete)
        assertTrue(split.drafts.size > 50)
        assertNull(split.note)

        val sources = (1..3_000).map { number -> observed("documents/%04d.pdf".format(number), "pdf") }
        val reconcileStart = System.nanoTime()
        val report = IndexSchedule.reconcile(sources, charging = true, storageLow = false, memoryBlocked = false)
        val reconcileMs = elapsedMs(reconcileStart)
        assertEquals(200, report.keywordPaths.size)
        assertEquals(2_800, report.withheldPaths.size)
        assertFalse(report.paused)

        val body = "Purify water by boiling."
        val many = ArrayList<LibraryPassage>(PASSAGE_COUNT)
        for (index in 0 until PASSAGE_COUNT) {
            many += passage(index.toLong(), "documents/n$index.txt", body)
        }
        val openQuery = HybridSearch.parse("how do I purify water")
        val scanStart = System.nanoTime()
        var openKept = 0
        for (row in many) if (HybridSearch.allowed(row, openQuery)) openKept += 1
        val scanMs = elapsedMs(scanStart)
        assertEquals(PASSAGE_COUNT, openKept)
        val filtered = HybridSearch.parse("purify water", categoryId = "02_Medical_Health")
        var filteredKept = 0
        for (row in many) if (HybridSearch.allowed(row, filtered)) filteredKept += 1
        assertEquals(0, filteredKept)
        many.clear()

        val keyword = (1..50).map {
            passage(it.toLong(), "documents/k$it.txt", "Purify water from source $it by boiling it.")
        }
        val semantic = (51..100).map {
            passage(it.toLong(), "documents/s$it.txt", "Heat water from source $it until it rolls.")
        }
        val fuseStart = System.nanoTime()
        val fused = HybridSearch.fuse(keyword, semantic, openQuery)
        val fuseMs = elapsedMs(fuseStart)
        assertEquals(8, fused.size)

        val exact = vectors(EXACT_COUNT, seed = 11)
        val exactQuery = exact.first().values
        val cpu = ManagementFactory.getThreadMXBean()
        val cpuSupported = cpu.isCurrentThreadCpuTimeSupported
        if (cpuSupported) cpu.setThreadCpuTimeEnabled(true)
        val exactCpuStart = if (cpuSupported) cpu.currentThreadCpuTime else 0L
        val exactStart = System.nanoTime()
        val exactHits = PassageEmbeddingPlan.rank(exactQuery, exact, limit = 8)
        val exactMs = elapsedMs(exactStart)
        val exactCpuMs = if (cpuSupported) (cpu.currentThreadCpuTime - exactCpuStart) / 1_000_000.0 else -1.0
        assertEquals(0L, exactHits.first().passageId)
        assertTrue(exactHits.size <= 8)

        val wide = vectors(PROBE_COUNT, seed = 29)
        val wideQuery = wide.first().values
        val probeStart = System.nanoTime()
        val probeHits = PassageEmbeddingPlan.rank(wideQuery, wide, limit = 8)
        val probeMs = elapsedMs(probeStart)
        assertEquals(0L, probeHits.first().passageId)
        assertTrue(probeHits.size <= 8)
        val heapBytes = Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()

        val exactPayload = EXACT_COUNT.toLong() * PassageEmbeddingPlan.DIMENSION * 4L
        val probePayload = PROBE_COUNT.toLong() * PassageEmbeddingPlan.DIMENSION * 4L
        assertEquals(12_288_000L, exactPayload)
        val lines = listOf(
            "host=jvm",
            "device=not_run",
            "onnx_embedding=not_run",
            "libzim_articles=not_run",
            "sqlite_fts=not_run",
            "sqlite_growth=not_run",
            "battery=not_measured",
            "passage_words=$words",
            "passage_count=${split.drafts.size}",
            "passage_split_ms=${format(splitMs)}",
            "passage_words_per_sec=${format(words / (splitMs / 1_000.0))}",
            "reconcile_sources=3000",
            "reconcile_ms=${format(reconcileMs)}",
            "reconcile_scheduled=${report.keywordPaths.size}",
            "passage_allow_count=$PASSAGE_COUNT",
            "passage_allow_ms=${format(scanMs)}",
            "fusion_candidates=50+50",
            "fusion_ms=${format(fuseMs)}",
            "fusion_hits=${fused.size}",
            "vector_exact_count=$EXACT_COUNT",
            "vector_exact_ms=${format(exactMs)}",
            "vector_exact_cpu_ms=${format(exactCpuMs)}",
            "vector_exact_payload_bytes=$exactPayload",
            "vector_probe_count=$PROBE_COUNT",
            "vector_probe_ms=${format(probeMs)}",
            "vector_probe_payload_bytes=$probePayload",
            "jvm_heap_bytes_after_vectors=$heapBytes",
        )
        File("build").mkdirs()
        val out = File("build/phase8-benchmark.txt")
        out.writeText(lines.joinToString("\n") + "\n")
        val written = out.readText()
        assertTrue(written.contains("host=jvm"))
        assertTrue(written.contains("battery=not_measured"))
        assertTrue(written.contains("onnx_embedding=not_run"))
        assertTrue(splitMs < 30_000.0)
        assertTrue(scanMs < 30_000.0)
        assertTrue(exactMs < 30_000.0)
        assertTrue(probeMs < 30_000.0)
        assertTrue(reconcileMs < 10_000.0)
    }

    private fun newPdf(
        snapshot: InventorySnapshot = InventorySnapshot(
            extension = "pdf",
            registered = false,
            extractionStatus = null,
        ),
        background: Boolean = false,
        storageLow: Boolean = false,
        memoryBlocked: Boolean = false,
    ): IndexRequest = IndexRequest(
        extension = "pdf",
        verified = true,
        readable = true,
        byteCount = 100,
        expectedBytes = 100,
        snapshot = snapshot,
        background = background,
        storageLow = storageLow,
        memoryBlocked = memoryBlocked,
    )

    private fun ready(extension: String): InventorySnapshot = InventorySnapshot(
        extension = extension,
        extractionStatus = DocumentExtractionStatus.READY,
        indexComplete = true,
        extractionVersion = KnowledgeInventory.EXTRACTION_VERSION,
        passageIndexVersion = KnowledgeInventory.PASSAGE_INDEX_VERSION,
        passageIndexCurrent = true,
        embeddingVersion = KnowledgeInventory.EMBEDDING_VERSION,
    )

    private fun observed(path: String, extension: String): ObservedSource = ObservedSource(
        relativePath = path,
        extension = extension,
        byteCount = 100,
        readable = true,
        present = true,
    )

    private fun passage(id: Long, path: String, text: String): LibraryPassage = LibraryPassage(
        passageId = id,
        relativePath = path,
        fileName = path.substringAfterLast('/'),
        pageNumber = null,
        sectionTitle = null,
        text = text,
        ordinal = 0,
    )

    private fun vectors(count: Int, seed: Int): List<StoredVector> {
        val rows = ArrayList<StoredVector>(count)
        val random = Random(seed)
        for (index in 0 until count) {
            val values = unitVector(random)
            rows += StoredVector(
                passageId = index.toLong(),
                relativePath = "documents/v$index.txt",
                modelName = PassageEmbeddingPlan.MODEL_NAME,
                modelVersion = PassageEmbeddingPlan.MODEL_VERSION,
                values = values,
                bucket = PassageEmbeddingPlan.bucket(values),
            )
        }
        return rows
    }

    private fun unitVector(random: Random): FloatArray {
        val values = FloatArray(PassageEmbeddingPlan.DIMENSION)
        var energy = 0.0
        for (index in values.indices) {
            val sample = random.nextFloat() - 0.5f
            values[index] = sample
            energy += sample.toDouble() * sample.toDouble()
        }
        if (energy <= 0.0) {
            values[0] = 1f
            return values
        }
        val scale = sqrt(energy).toFloat()
        for (index in values.indices) values[index] = values[index] / scale
        return values
    }

    private fun elapsedMs(startNs: Long): Double = (System.nanoTime() - startNs) / 1_000_000.0

    private fun format(value: Double): String = String.format(Locale.US, "%.4f", value)

    private companion object {
        const val PASSAGE_COUNT = 200_000
        const val EXACT_COUNT = 8_000
        const val PROBE_COUNT = 16_000
    }
}
