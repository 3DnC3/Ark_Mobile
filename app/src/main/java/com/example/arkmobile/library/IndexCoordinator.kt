package com.example.arkmobile.library

import android.content.Context
import com.example.arkmobile.DocumentSidecarPaths
import com.example.arkmobile.LibraryStorageManager
import com.example.arkmobile.ai.resource.PowerResourceManager
import com.example.arkmobile.library.work.LibraryIndexWorker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Shared indexing gate for downloads, imports, and background resume.
 *
 * A user-started download extracts immediately. Background resume is one
 * persistent job per library path. Keyword work finishes before a vector
 * batch. A ZIM is indexed one article batch at a time, and its vectors
 * start after the article walk is complete. The chat model is not loaded.
 */
internal object IndexCoordinator {

    /**
     * Indexes a download that has already been verified and moved into place.
     * An incomplete file, a size mismatch, or an unsupported type returns
     * false and does not extract. A ZIM returns false as well: it is not
     * extracted as a document. One article batch runs now, and the worker
     * continues the rest.
     */
    suspend fun indexVerifiedDownload(
        context: Context,
        libraryDir: File,
        file: File,
        expectedBytes: Long,
    ): Boolean {
        val readable = file.isFile && file.canRead() && file.length() > 0L
        val gate = IndexSchedule.plan(
            IndexRequest(
                extension = file.extension,
                verified = true,
                readable = readable,
                byteCount = if (readable) file.length() else 0L,
                expectedBytes = expectedBytes,
                snapshot = InventorySnapshot(
                    extension = file.extension,
                    registered = false,
                    extractionStatus = null,
                ),
                background = false,
                storageLow = false,
                memoryBlocked = false,
            ),
        )
        if (gate == IndexJob.DEFER_ARCHIVE) {
            val relative = runCatching { LibraryFileAccess.relativePath(libraryDir, file) }.getOrNull()
            if (relative != null) {
                try {
                    val outcome = withBackgroundSlot(context) {
                        ZimArticleIndexer.openAndIndex(
                            context,
                            libraryDir,
                            file,
                            relative,
                            PowerResourceManager.decision(context).foregroundBatchLimits.zimArticles,
                        )
                    }
                    // The first article batch is searchable now. Later batches
                    // continue without waiting for a charger. A finished or
                    // unreadable archive does not keep a job.
                    if (outcome == IndexJob.NONE || outcome == IndexJob.SKIP) {
                        LibraryIndexWorker.cancel(context, relative)
                    } else {
                        LibraryIndexWorker.enqueueNow(context, relative)
                    }
                } catch (cancelled: CancellationException) {
                    withContext(NonCancellable) {
                        LibraryIndexWorker.enqueueNow(context, relative)
                    }
                    throw cancelled
                }
            }
            return false
        }
        if (gate != IndexJob.KEYWORD) return false
        val relative = runCatching { LibraryFileAccess.relativePath(libraryDir, file) }.getOrNull()
        try {
            val indexed = DocumentIndexer.ensureIndexed(
                context,
                libraryDir,
                file,
                deferrable = false,
            )
            if (relative != null) scheduleRemainder(context, libraryDir, relative)
            return indexed
        } catch (cancelled: CancellationException) {
            if (relative != null) {
                withContext(NonCancellable) {
                    LibraryIndexWorker.enqueueNow(context, relative)
                }
            }
            throw cancelled
        }
    }

    /**
     * Keyword extraction already ran. Passage search does not need vectors,
     * so a finished document waits for a charger only when embeddings remain.
     * An unfinished extract or a ZIM with articles left is queued to run now.
     */
    private fun scheduleRemainder(context: Context, libraryDir: File, relativePath: String) {
        val file = runCatching { LibraryFileAccess.resolve(libraryDir, relativePath) }.getOrNull()
        if (file == null) {
            LibraryIndexWorker.cancel(context, relativePath)
            return
        }
        val decision = IndexSchedule.plan(
            IndexRequest(
                extension = file.extension,
                verified = true,
                readable = file.canRead() && file.length() > 0L,
                byteCount = file.length(),
                expectedBytes = file.length(),
                snapshot = snapshotAt(context.applicationContext, libraryDir, relativePath, file),
                background = false,
                storageLow = false,
                memoryBlocked = false,
            ),
        )
        when (decision) {
            IndexJob.KEYWORD, IndexJob.DEFER_ARCHIVE, IndexJob.CONTINUE ->
                LibraryIndexWorker.enqueueNow(context, relativePath)
            IndexJob.EMBEDDING_RECORD -> LibraryIndexWorker.enqueue(context, relativePath)
            else -> LibraryIndexWorker.cancel(context, relativePath)
        }
    }

    /**
     * After a successful import. Schedules keyword resume when the saved
     * file is still incomplete, and schedules article resume for a ZIM.
     * A finished import does not gain another job.
     */
    fun scheduleIfNeeded(context: Context, libraryDir: File, file: File) {
        if (!file.isFile || !LibraryPaths.isInside(libraryDir, file)) return
        val relative = runCatching { LibraryFileAccess.relativePath(libraryDir, file) }.getOrNull()
            ?: return
        val appContext = context.applicationContext
        val snapshot = snapshotAt(appContext, libraryDir, relative, file)
        val decision = IndexSchedule.plan(
            IndexRequest(
                extension = file.extension,
                verified = true,
                readable = file.canRead() && file.length() > 0L,
                byteCount = file.length(),
                expectedBytes = file.length(),
                snapshot = snapshot,
                background = true,
                storageLow = false,
                memoryBlocked = false,
            ),
        )
        if (decision == IndexJob.KEYWORD ||
            decision == IndexJob.DEFER_ARCHIVE ||
            decision == IndexJob.EMBEDDING_RECORD
        ) {
            LibraryIndexWorker.enqueue(appContext, relative)
        }
    }

    /**
     * One persisted source. Returns [IndexJob.PAUSED] when background
     * resources should wait, and [IndexJob.KEYWORD] when the attempt failed
     * and should be tried again.
     */
    suspend fun resume(context: Context, relativePath: String): IndexJob {
        if (IndexSchedule.workName(relativePath) == null) return IndexJob.SKIP
        val appContext = context.applicationContext
        val libraryDir = LibraryStorageManager(appContext).libraryDir
        val file = runCatching { LibraryFileAccess.resolve(libraryDir, relativePath) }.getOrNull()
            ?: return IndexJob.NONE
        val powerDecision = PowerResourceManager.decision(appContext)
        val resources = PowerResourceManager.snapshot(appContext)
        val storageLow = IndexSchedule.storageLow(
            resources.storageAvailableBytes,
            resources.storageTotalBytes,
        )
        val memoryBlocked = !powerDecision.backgroundIndexingAllowed
        val snapshot = snapshotAt(appContext, libraryDir, relativePath, file)
        val decision = IndexSchedule.plan(
            IndexRequest(
                extension = file.extension,
                verified = true,
                readable = file.canRead() && file.length() > 0L,
                byteCount = file.length(),
                expectedBytes = file.length(),
                snapshot = snapshot,
                background = true,
                storageLow = storageLow,
                memoryBlocked = memoryBlocked,
            ),
        )
        if (decision == IndexJob.DEFER_ARCHIVE) {
            if (storageLow || memoryBlocked) return IndexJob.PAUSED
            return withBackgroundSlot(appContext) {
                val live = PowerResourceManager.decision(appContext)
                if (!live.backgroundIndexingAllowed) return@withBackgroundSlot IndexJob.PAUSED
                val liveLimits = live.batchLimits
                val articles = ZimArticleIndexer.openAndIndex(
                    appContext,
                    libraryDir,
                    file,
                    relativePath,
                    liveLimits.zimArticles,
                    shouldContinue = {
                        PowerResourceManager.decision(appContext).backgroundIndexingAllowed
                    },
                )
                if (!PowerResourceManager.decision(appContext).backgroundIndexingAllowed) {
                    return@withBackgroundSlot IndexJob.PAUSED
                }
                if (articles != IndexJob.NONE) {
                    articles
                } else {
                    PassageEmbeddingIndexer.embedLibrarySource(
                        appContext,
                        libraryDir,
                        relativePath,
                        resources.charging,
                        liveLimits.embeddingPassages,
                    )
                }
            }
        }
        if (decision == IndexJob.EMBEDDING_RECORD) {
            if (storageLow || memoryBlocked) return IndexJob.PAUSED
            return withBackgroundSlot(appContext) {
                val live = PowerResourceManager.decision(appContext)
                if (!live.backgroundIndexingAllowed) return@withBackgroundSlot IndexJob.PAUSED
                PassageEmbeddingIndexer.embedLibrarySource(
                    appContext,
                    libraryDir,
                    relativePath,
                    resources.charging,
                    live.batchLimits.embeddingPassages,
                )
            }
        }
        if (decision != IndexJob.KEYWORD) return decision
        if (!PowerResourceManager.decision(appContext).backgroundIndexingAllowed) {
            return IndexJob.PAUSED
        }
        val indexed = withBackgroundSlot(appContext) {
            if (!PowerResourceManager.decision(appContext).backgroundIndexingAllowed) {
                return@withBackgroundSlot false
            }
            indexKeyword(appContext, libraryDir, file)
        }
        if (!indexed) {
            if (!PowerResourceManager.decision(appContext).backgroundIndexingAllowed) {
                return IndexJob.PAUSED
            }
            return IndexJob.KEYWORD
        }
        val followUp = IndexSchedule.plan(
            IndexRequest(
                extension = file.extension,
                verified = true,
                readable = true,
                byteCount = file.length(),
                expectedBytes = file.length(),
                snapshot = snapshotAt(appContext, libraryDir, relativePath, file),
                background = true,
                storageLow = storageLow,
                memoryBlocked = memoryBlocked,
            ),
        )
        return if (followUp == IndexJob.EMBEDDING_RECORD) IndexJob.CONTINUE else followUp
    }

    /** Queues vector work for keyword-complete documents. ZIM archives are queued by their own scan. */
    fun enqueueEmbeddingBacklog(
        context: Context,
        libraryDir: File,
        present: List<Pair<String, File>>,
        limit: Int,
    ) {
        if (limit <= 0) return
        if (!PowerResourceManager.decision(context.applicationContext).backgroundIndexingAllowed) return
        val files = present.toMap()
        var queued = 0
        DocumentIndexRepository(context.applicationContext, libraryDir).use { repository ->
            PassageIndexRepository(context.applicationContext, libraryDir).use { passages ->
                for (row in repository.listDocuments()) {
                    val live = PowerResourceManager.decision(context.applicationContext)
                    if (!live.backgroundIndexingAllowed) break
                    if (queued >= minOf(limit, live.batchLimits.documents)) break
                    val file = files[row.relativePath] ?: continue
                    val decision = IndexSchedule.plan(
                        IndexRequest(
                            extension = row.extension,
                            verified = true,
                            readable = file.canRead() && file.length() > 0L,
                            byteCount = file.length(),
                            expectedBytes = file.length(),
                            snapshot = snapshotOf(row, file, passages),
                            background = true,
                            storageLow = false,
                            memoryBlocked = false,
                        ),
                    )
                    if (decision != IndexJob.EMBEDDING_RECORD) continue
                    LibraryIndexWorker.enqueue(context.applicationContext, row.relativePath)
                    queued += 1
                }
            }
        }
    }

    suspend fun <T> withBackgroundSlot(context: Context, block: suspend () -> T): T =
        PowerResourceManager.withBackgroundSlot(context.applicationContext, block)

    private suspend fun indexKeyword(context: Context, libraryDir: File, file: File): Boolean {
        val relative = runCatching { LibraryFileAccess.relativePath(libraryDir, file) }.getOrNull()
            ?: return false
        val ready = DocumentIndexRepository(context, libraryDir).use { repository ->
            val row = repository.findByPath(relative) ?: return@use false
            if (row.extractionStatus != DocumentExtractionStatus.READY) return@use false
            val changed = file.length() != row.sizeBytes || file.lastModified() != row.lastModifiedMs
            if (changed) return@use false
            val sidecar = DocumentSidecarPaths.sidecarFile(libraryDir, row.documentId)
            sidecar.isFile && sidecar.length() > 0L && sidecar.length() == row.extractedSizeBytes
        }
        return if (ready) {
            DocumentIndexer.indexReadyPassages(context, libraryDir, file)
        } else {
            DocumentIndexer.ensureIndexed(context, libraryDir, file, deferrable = true)
        }
    }

    private fun snapshotAt(
        context: Context,
        libraryDir: File,
        relativePath: String,
        file: File,
    ): InventorySnapshot =
        DocumentIndexRepository(context, libraryDir).use { repository ->
            PassageIndexRepository(context, libraryDir).use { passages ->
                snapshotOf(repository.findByPath(relativePath), file, passages)
            }
        }

    private fun snapshotOf(
        row: IndexedDocument?,
        file: File,
        passages: PassageIndexRepository,
    ): InventorySnapshot {
        val changed = row != null &&
            (row.sizeBytes != file.length() || row.lastModifiedMs != file.lastModified())
        val passageIndexCurrent = row != null &&
            !changed &&
            file.isFile &&
            passages.isCurrent(row.relativePath, file.length(), file.lastModified())
        return InventorySnapshot(
            extension = row?.extension ?: file.extension,
            registered = row != null,
            extractionStatus = row?.extractionStatus,
            indexComplete = row?.indexComplete ?: false,
            extractionVersion = row?.extractionVersion ?: 0,
            passageIndexVersion = row?.passageIndexVersion ?: 0,
            passageIndexCurrent = passageIndexCurrent,
            embeddingVersion = row?.embeddingVersion ?: 0,
            fileChanged = changed,
            indexNote = row?.indexNote,
        )
    }
}
