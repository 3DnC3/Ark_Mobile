package com.example.arkmobile

import com.example.arkmobile.library.CheckpointAction
import com.example.arkmobile.library.DocumentExtractionStatus
import com.example.arkmobile.library.GeneratedIndex
import com.example.arkmobile.library.IndexActivity
import com.example.arkmobile.library.IndexingStatus
import com.example.arkmobile.library.InterruptRecovery
import com.example.arkmobile.library.InventorySnapshot
import com.example.arkmobile.library.KnowledgeInventory
import com.example.arkmobile.library.LibraryIndexUpkeep
import com.example.arkmobile.library.PassageText
import com.example.arkmobile.library.SidecarCheckpoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class KnowledgeInventoryTest {

    @Test
    fun completedUnchangedSourceIsFullyIndexedAndNeedsNoWork() {
        val source = indexedPdf()

        assertEquals(IndexingStatus.FULLY_INDEXED, KnowledgeInventory.status(source))
        assertFalse(KnowledgeInventory.needsProcessing(source))
        assertFalse(KnowledgeInventory.readyForEmbeddings(source))
    }

    @Test
    fun changedFileAndStaleVersionNeedReindexing() {
        assertEquals(
            IndexingStatus.NEEDS_REINDEXING,
            KnowledgeInventory.status(indexedPdf().copy(fileChanged = true)),
        )
        assertEquals(
            IndexingStatus.NEEDS_REINDEXING,
            KnowledgeInventory.status(indexedPdf().copy(passageIndexVersion = 0)),
        )
        assertTrue(KnowledgeInventory.needsProcessing(indexedPdf().copy(fileChanged = true)))
    }

    @Test
    fun deletedAndDuplicateIndexesAreDroppedWhileReindexKeepsThePrevious() {
        assertEquals(
            GeneratedIndex.DROP,
            KnowledgeInventory.generatedIndex(LibraryIndexUpkeep.Action.REMOVE),
        )
        assertEquals(
            GeneratedIndex.DROP,
            KnowledgeInventory.generatedIndex(LibraryIndexUpkeep.Action.DUPLICATE),
        )
        assertEquals(
            GeneratedIndex.KEEP,
            KnowledgeInventory.generatedIndex(LibraryIndexUpkeep.Action.REINDEX),
        )
        assertEquals(
            GeneratedIndex.KEEP,
            KnowledgeInventory.generatedIndex(LibraryIndexUpkeep.Action.UNCHANGED),
        )
    }

    @Test
    fun interruptKeepsAMatchingSidecarAndRequeuesAFirstExtract() {
        assertEquals(
            InterruptRecovery.RESTORE_PREVIOUS,
            KnowledgeInventory.recoverInterrupt(extractedSizeBytes = 120, sidecarBytes = 120),
        )
        assertTrue(
            KnowledgeInventory.indexCompleteAfterInterrupt(
                indexComplete = true,
                recovery = InterruptRecovery.RESTORE_PREVIOUS,
            ),
        )
        assertEquals(
            InterruptRecovery.REQUEUE,
            KnowledgeInventory.recoverInterrupt(extractedSizeBytes = 0, sidecarBytes = -1),
        )
        assertFalse(
            KnowledgeInventory.indexCompleteAfterInterrupt(
                indexComplete = true,
                recovery = InterruptRecovery.REQUEUE,
            ),
        )
        assertFalse(KnowledgeInventory.previousIndexIntact(extractedSizeBytes = 80, sidecarBytes = 10))
    }

    @Test
    fun checkpointRestoresThePreviousSidecarUntilPassagesCommit() {
        assertEquals(
            CheckpointAction.RESTORE_PREVIOUS,
            KnowledgeInventory.checkpoint(
                extracting = true,
                extractedSizeBytes = 40,
                finalBytes = 90,
                backupBytes = 40,
                passagesMatchNewFile = false,
            ),
        )
        assertEquals(
            CheckpointAction.COMMIT_NEW,
            KnowledgeInventory.checkpoint(
                extracting = true,
                extractedSizeBytes = 40,
                finalBytes = 90,
                backupBytes = 40,
                passagesMatchNewFile = true,
            ),
        )
        assertEquals(
            CheckpointAction.KEEP,
            KnowledgeInventory.checkpoint(
                extracting = true,
                extractedSizeBytes = 40,
                finalBytes = 40,
                backupBytes = -1,
                passagesMatchNewFile = false,
            ),
        )
        assertEquals(
            CheckpointAction.REQUEUE,
            KnowledgeInventory.checkpoint(
                extracting = true,
                extractedSizeBytes = 0,
                finalBytes = -1,
                backupBytes = -1,
                passagesMatchNewFile = false,
            ),
        )
        assertEquals(
            CheckpointAction.KEEP,
            KnowledgeInventory.checkpoint(
                extracting = false,
                extractedSizeBytes = 40,
                finalBytes = 40,
                backupBytes = 12,
                passagesMatchNewFile = true,
            ),
        )
    }

    @Test
    fun unsupportedFormatsAreUnsupportedAndZimIsNotIndexedYet() {
        assertEquals(
            IndexingStatus.UNSUPPORTED,
            KnowledgeInventory.status(InventorySnapshot(extension = "pmtiles")),
        )
        assertEquals(
            IndexingStatus.UNSUPPORTED,
            KnowledgeInventory.status(InventorySnapshot(extension = "hgt")),
        )
        assertEquals(
            IndexingStatus.QUEUED,
            KnowledgeInventory.status(InventorySnapshot(extension = "pptx")),
        )
        assertEquals(
            IndexingStatus.NOT_INDEXED,
            KnowledgeInventory.status(
                InventorySnapshot(extension = "doc", registered = false, extractionStatus = null),
            ),
        )
        val zim = InventorySnapshot(extension = "zim", extractionStatus = null, registered = true)
        assertEquals(IndexingStatus.NOT_INDEXED, KnowledgeInventory.status(zim))
        assertFalse(KnowledgeInventory.needsProcessing(zim))
    }

    @Test
    fun passageCapIsStoredButNotFullyIndexedOrRetried() {
        val capped = indexedPdf().copy(
            indexComplete = false,
            passageIndexVersion = 0,
            indexNote = PassageText.PASSAGE_CAP_NOTE,
        )

        assertEquals(IndexingStatus.KEYWORD_INDEXED, KnowledgeInventory.status(capped))
        assertFalse(KnowledgeInventory.needsProcessing(capped))
        assertFalse(KnowledgeInventory.readyForEmbeddings(capped))
        assertFalse(
            KnowledgeInventory.status(capped) == IndexingStatus.FULLY_INDEXED ||
                KnowledgeInventory.status(capped) == IndexingStatus.FAILED,
        )
    }

    @Test
    fun misleadingCompletionFlagsDoNotReplacePassageEvidence() {
        val misleading = indexedPdf().copy(passageIndexCurrent = false)

        assertEquals(IndexingStatus.QUEUED, KnowledgeInventory.status(misleading))
        assertTrue(KnowledgeInventory.needsProcessing(misleading))
        assertFalse(KnowledgeInventory.passageIndexComplete(misleading))
        assertFalse(KnowledgeInventory.readyForEmbeddings(misleading.copy(embeddingVersion = 0)))
        assertTrue(
            KnowledgeInventory.readyForEmbeddings(
                indexedPdf().copy(embeddingVersion = 0),
            ),
        )
    }

    @Test
    fun passageCapIsIgnoredWhenPassageEvidenceIsAbsent() {
        val misleadingCap = indexedPdf().copy(
            indexComplete = false,
            passageIndexCurrent = false,
            indexNote = PassageText.PASSAGE_CAP_NOTE,
        )

        assertEquals(IndexingStatus.QUEUED, KnowledgeInventory.status(misleadingCap))
        assertTrue(KnowledgeInventory.needsProcessing(misleadingCap))
    }

    @Test
    fun pendingWorkIsQueuedAndAMissingRowIsNotIndexed() {
        val queued = InventorySnapshot(extension = "md", extractionStatus = DocumentExtractionStatus.PENDING)
        assertEquals(IndexingStatus.QUEUED, KnowledgeInventory.status(queued))
        assertTrue(KnowledgeInventory.needsProcessing(queued))

        val missing = InventorySnapshot(
            extension = "txt",
            registered = false,
            extractionStatus = null,
        )
        assertEquals(IndexingStatus.NOT_INDEXED, KnowledgeInventory.status(missing))
        assertTrue(KnowledgeInventory.needsProcessing(missing))
    }

    @Test
    fun activeStagesAndEmbeddingVersionsAreDistinct() {
        assertEquals(
            IndexingStatus.EXTRACTING,
            KnowledgeInventory.status(
                indexedPdf().copy(extractionStatus = DocumentExtractionStatus.EXTRACTING),
            ),
        )
        assertEquals(
            IndexingStatus.KEYWORD_INDEXING,
            KnowledgeInventory.status(indexedPdf().copy(activity = IndexActivity.KEYWORD_INDEXING)),
        )
        assertEquals(
            IndexingStatus.EMBEDDING_PROCESSING,
            KnowledgeInventory.status(indexedPdf().copy(activity = IndexActivity.EMBEDDING_PROCESSING)),
        )
        assertEquals(
            IndexingStatus.KEYWORD_INDEXED,
            KnowledgeInventory.status(indexedPdf().copy(embeddingVersion = null)),
        )
        val pendingEmbeddings = indexedPdf().copy(embeddingVersion = 0)
        assertEquals(IndexingStatus.EMBEDDING_PENDING, KnowledgeInventory.status(pendingEmbeddings))
        assertTrue(KnowledgeInventory.readyForEmbeddings(pendingEmbeddings))
        assertEquals(
            IndexingStatus.FAILED,
            KnowledgeInventory.status(
                InventorySnapshot(extension = "pdf", extractionStatus = DocumentExtractionStatus.FAILED),
            ),
        )
    }

    @Test
    fun categoryComesFromTheFolderAndAddedTimeIsNotTheFileTime() {
        assertEquals(
            "08_General_Reference",
            KnowledgeInventory.categoryOf("02_DOCUMENTS/08_General_Reference/guide.pdf"),
        )
        assertNull(KnowledgeInventory.categoryOf("documents/guide.pdf"))
        assertEquals(50L, KnowledgeInventory.addedAtMillis(50L))
    }

    @Test
    fun publishKeepsThePreviousSidecarUntilItIsRestored() {
        val library = tempLibrary()
        try {
            val directory = SidecarCheckpoint.sidecarDirectory(library)
            directory.mkdirs()
            val id = "00000000-0000-4000-8000-000000000009"
            val finalSidecar = File(directory, "$id.txt")
            val staged = File(directory, "$id.txt.partial")
            finalSidecar.writeText("old text")
            staged.writeText("")
            assertFalse(SidecarCheckpoint.publish(staged, finalSidecar))
            assertEquals("old text", finalSidecar.readText())

            staged.writeText("new text")
            assertTrue(SidecarCheckpoint.publish(staged, finalSidecar))
            assertEquals("new text", finalSidecar.readText())
            val backup = File(directory, "$id.txt.backup")
            assertEquals("old text", backup.readText())
            assertTrue(
                SidecarCheckpoint.restoreBackup(library, id, "old text".toByteArray().size.toLong()),
            )
            assertEquals("old text", finalSidecar.readText())
            assertFalse(backup.exists())
        } finally {
            library.deleteRecursively()
        }
    }

    @Test
    fun committedBackupIsDroppedAndUncommittedFilesDoNotRemoveTheSidecar() {
        val library = tempLibrary()
        try {
            val directory = SidecarCheckpoint.sidecarDirectory(library)
            directory.mkdirs()
            val id = "00000000-0000-4000-8000-00000000000a"
            val finalSidecar = File(directory, "$id.txt")
            finalSidecar.writeText("kept")
            val backup = File(directory, "$id.txt.backup")
            backup.writeText("stale")
            File(directory, "$id.txt.partial").writeText("partial")
            File(directory, "$id.txt.publishing").writeText("publishing")
            SidecarCheckpoint.discardUncommitted(library, id)
            assertEquals("kept", finalSidecar.readText())
            assertTrue(backup.exists())
            assertFalse(File(directory, "$id.txt.partial").exists())
            assertFalse(File(directory, "$id.txt.publishing").exists())

            val document = com.example.arkmobile.library.IndexedDocument(
                documentId = id,
                relativePath = "documents/note.txt",
                displayName = "note.txt",
                extension = "txt",
                mimeType = null,
                sizeBytes = finalSidecar.length(),
                lastModifiedMs = 1L,
                extractionStatus = DocumentExtractionStatus.READY,
                sidecarName = "$id.txt",
                extractedSizeBytes = finalSidecar.length(),
                extractedAtMs = 1L,
                errorMessage = null,
            )
            SidecarCheckpoint.apply(library, document, CheckpointAction.KEEP)
            assertFalse(backup.exists())
            assertEquals("kept", finalSidecar.readText())
            assertFalse(SidecarCheckpoint.restoreBackup(library, "../$id", finalSidecar.length()))
        } finally {
            library.deleteRecursively()
        }
    }

    private fun indexedPdf(): InventorySnapshot = InventorySnapshot(
        extension = "pdf",
        extractionStatus = DocumentExtractionStatus.READY,
        indexComplete = true,
        extractionVersion = KnowledgeInventory.EXTRACTION_VERSION,
        passageIndexVersion = KnowledgeInventory.PASSAGE_INDEX_VERSION,
        passageIndexCurrent = true,
        embeddingVersion = KnowledgeInventory.EMBEDDING_VERSION,
    )

    private fun tempLibrary(): File =
        File(System.getProperty("java.io.tmpdir"), "ark-inventory-${System.nanoTime()}").apply { mkdirs() }
}
