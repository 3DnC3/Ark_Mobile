package com.example.arkmobile.library

import android.content.Context
import com.example.arkmobile.ai.resource.PowerResourceManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import timber.log.Timber
import java.io.File

/**
 * Centralized ingestion entry point. Every arrival path (checked downloads,
 * SAF imports, files copied into library storage over USB/computer) ends
 * up evaluating files through the same relationships + [DocumentIndexer]
 * pipeline, so indexing never depends on how a file arrived:
 *
 *  - downloads: LibraryDownloadService.publishSaved → IndexCoordinator
 *  - SAF imports: FileImportManager extracts, then IndexCoordinator schedules
 *    whatever is still incomplete
 *  - readers opening a document: ensureIndexed on open
 *  - files copied into library storage externally: [scanLibrary] below
 *    (invoked at app start). A changed file is extracted again. The previous
 *    extracted text stays until the new extract is published. A deleted
 *    path and a duplicate copy are dropped from the index. The user's
 *    own file is never deleted here. Ready document text is also stored
 *    as passages (file name, page, and section). ZIM articles are stored in
 *    that same passage index, one article at a time. The archive is not
 *    copied out to ordinary files.
 *
 * ZIM and map files are not extracted as documents. ZIM articles are indexed
 * by ZimArticleIndexer. Map files stay with their own readers.
 */
object FileIngestionManager {

    private const val TAG = "ArkLibraryIngest"

    data class ScanSummary(
        val considered: Int,
        val indexed: Int,
        val deferred: Boolean,
    )

    /**
     * Finds primary documents that still need keyword work and indexes a
     * bounded batch. A finished source is not extracted again. The batch is
     * smaller on battery. The scan pauses when storage is under the reserve
     * or memory is low, and a later scan continues whatever is still pending.
     */
    suspend fun scanLibrary(context: Context): ScanSummary {
        val appContext = context.applicationContext
        val libraryDir = com.example.arkmobile.LibraryStorageManager(appContext).libraryDir
        return scanLibrary(appContext, libraryDir)
    }

    /** Same scan as [scanLibrary], using [libraryDir] instead of the app library. */
    internal suspend fun scanLibrary(context: Context, libraryDir: File): ScanSummary =
        withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        if (!libraryDir.isDirectory) return@withContext ScanSummary(0, 0, deferred = false)
        val resources = PowerResourceManager.snapshot(appContext)
        val decision = PowerResourceManager.decision(appContext)
        val storageLow = IndexSchedule.storageLow(
            resources.storageAvailableBytes,
            resources.storageTotalBytes,
        )
        val memoryBlocked = !decision.backgroundIndexingAllowed
        val maxFiles = IndexSchedule.batchLimit(decision, storageLow)
        if (maxFiles == 0) {
            Timber.tag(TAG).i(
                "scan paused (storageLow=%s memoryBlocked=%s charging=%s profile=%s)",
                storageLow,
                memoryBlocked,
                resources.charging,
                decision.requestedProfile,
            )
            return@withContext ScanSummary(0, 0, deferred = true)
        }
        val present = presentPrimaryFiles(libraryDir)
        val presentByPath = present.associate { (path, file) -> path to file }
        var considered = 0
        var indexed = 0
        var paused = false
        var actions = emptyMap<String, LibraryIndexUpkeep.Action>()
        DocumentIndexRepository(appContext, libraryDir).use { repository ->
            LibraryAnalysisRepository(appContext, libraryDir).use { analysis ->
                PassageIndexRepository(appContext, libraryDir).use { passages ->
                    LibraryIndexRecovery.recover(libraryDir, repository, passages)
                    val documents = runCatching { repository.listDocuments() }.getOrDefault(emptyList())
                    val documentsByPath = documents.associateBy { it.relativePath }
                    actions = LibraryIndexUpkeep.decide(
                tracked = documents.map { row ->
                    LibraryIndexUpkeep.Tracked(row.relativePath, row.sizeBytes, row.lastModifiedMs)
                },
                present = present.map { (path, file) ->
                    LibraryIndexUpkeep.Present(path, file.length(), file.lastModified())
                },
                contentKey = { path ->
                    val file = presentByPath[path]
                    if (file == null) {
                        path
                    } else {
                        val row = documentsByPath[path]
                        val stored = row?.contentSha256
                        if (!stored.isNullOrBlank() &&
                            row.sizeBytes == file.length() &&
                            row.lastModifiedMs == file.lastModified()
                        ) {
                            stored
                        } else {
                            runCatching { LibraryIndexUpkeep.contentKey(file) }.getOrElse { path }
                        }
                    }
                },
            )
                    applyUpkeep(
                        repository,
                        analysis,
                        passages,
                        libraryDir,
                        documentsByPath,
                        presentByPath.keys,
                        actions,
                    )
                }
                for ((relative, file) in present) {
                    val liveDecision = PowerResourceManager.decision(appContext)
                    if (!liveDecision.backgroundIndexingAllowed) {
                        paused = true
                        break
                    }
                    if (considered >= minOf(maxFiles, liveDecision.batchLimits.documents)) break
                    if (!DocumentIndexer.isIndexable(file)) continue
                    val action = actions[relative]
                    if (action == LibraryIndexUpkeep.Action.REMOVE ||
                        action == LibraryIndexUpkeep.Action.DUPLICATE
                    ) {
                        continue
                    }
                    val existing = runCatching { repository.findByPath(relative) }.getOrNull()
                    if (existing != null && repository.isExtractionActive(existing.documentId)) continue
                    val sidecarReady = existing != null &&
                        existing.extractionStatus == DocumentExtractionStatus.READY &&
                        readySidecar(libraryDir, existing)
                    if (sidecarReady && action != LibraryIndexUpkeep.Action.REINDEX) continue
                    considered += 1
                    try {
                        var skippedForPower = false
                        val extracted = IndexCoordinator.withBackgroundSlot(appContext) {
                            // Conditions can change while waiting for the single
                            // background slot; do not start new work if they did.
                            if (!PowerResourceManager.decision(appContext).backgroundIndexingAllowed) {
                                skippedForPower = true
                                return@withBackgroundSlot false
                            }
                            DocumentIndexer.ensureIndexed(
                                repository,
                                appContext,
                                libraryDir,
                                file,
                                indexPassages = false,
                            )
                        }
                        if (skippedForPower) {
                            paused = true
                            break
                        }
                        if (extracted) indexed += 1
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (throwable: Throwable) {
                        Timber.tag(TAG).w(throwable, "scan indexing failed for %s", file.name)
                    }
                }
                if (!paused && !analyzeUnanalyzedFiles(
                        appContext,
                        libraryDir,
                        present,
                        actions,
                        analysis,
                        maxFiles,
                    )
                ) {
                    paused = true
                }
                if (!paused) {
                    // Filing moves paths after [present] was captured. Read the
                    // library again so the new passage path is kept and the old
                    // one is dropped.
                    val filed = presentPrimaryFiles(libraryDir)
                    PassageIndexRepository(appContext, libraryDir).use { passages ->
                        if (!indexMissingPassages(
                                appContext,
                                libraryDir,
                                filed,
                                actions,
                                repository,
                                passages,
                                analysis,
                                maxFiles,
                            )
                        ) {
                            paused = true
                        }
                    }
                }
            }
        }
        if (considered > 0) {
            Timber.tag(TAG).i("scan considered=%s indexed=%s", considered, indexed)
        }
        if (!paused) {
            try {
                val liveDecision = PowerResourceManager.decision(appContext)
                if (!liveDecision.backgroundIndexingAllowed) {
                    paused = true
                } else {
                    ZimArticleIndexer.maintain(
                        appContext,
                        libraryDir,
                        present,
                        charging = PowerResourceManager.snapshot(appContext).charging,
                        archiveLimit = maxFiles,
                        decision = liveDecision,
                    )
                    if (!PowerResourceManager.decision(appContext).backgroundIndexingAllowed) {
                        paused = true
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                Timber.tag(TAG).w(error, "zim article indexing failed")
            }
        }
        if (!paused && PowerResourceManager.decision(appContext).backgroundIndexingAllowed) {
            try {
                IndexCoordinator.enqueueEmbeddingBacklog(appContext, libraryDir, present, maxFiles)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                Timber.tag(TAG).w(error, "embedding backlog was not queued")
            }
        }
        ScanSummary(considered, indexed, deferred = paused)
    }

    /**
     * Files copied in from outside the app, and files whose saved profile no
     * longer matches the file, are analyzed. Loose files and the review folder
     * are moved into the detected category. A file already in a subject folder
     * keeps that folder. Duplicate copies are skipped. Each scan handles a
     * bounded batch and continues on the next start.
     */
    private suspend fun analyzeUnanalyzedFiles(
        context: Context,
        libraryDir: File,
        present: List<Pair<String, File>>,
        actions: Map<String, LibraryIndexUpkeep.Action>,
        analysis: LibraryAnalysisRepository,
        maxFiles: Int,
    ): Boolean {
        var analyzed = 0
        for ((relative, file) in present) {
            val liveDecision = PowerResourceManager.decision(context)
            if (!liveDecision.backgroundIndexingAllowed) return false
            if (analyzed >= minOf(maxFiles, liveDecision.batchLimits.documents)) break
            val action = actions[relative]
            if (action == LibraryIndexUpkeep.Action.DUPLICATE ||
                action == LibraryIndexUpkeep.Action.REMOVE
            ) {
                continue
            }
            try {
                val existing = analysis.find(relative)
                if (existing != null &&
                    existing.fullAnalysisDone &&
                    existing.searchTerms.isNotEmpty() &&
                    existing.matchesFile(file)
                ) {
                    continue
                }
                val staging = existing == null && isStaging(libraryDir, file)
                analyzed += 1
                val ran = PowerResourceManager.withBackgroundSlot(context) {
                    if (!PowerResourceManager.decision(context).backgroundIndexingAllowed) {
                        return@withBackgroundSlot false
                    }
                    LibraryAnalysisService.analyzeFile(
                        context = context,
                        libraryDir = libraryDir,
                        file = file,
                        fileIntoCategory = staging,
                    )
                    true
                }
                if (!ran) return false
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (throwable: Throwable) {
                Timber.tag(TAG).w(throwable, "scan analysis failed for %s", file.name)
            }
        }
        return true
    }

    private fun presentPrimaryFiles(libraryDir: File): List<Pair<String, File>> =
        libraryDir.walkTopDown()
            .onEnter { dir -> dir.name != "databases" && dir.name != "extracted" }
            .filter { file -> file.isFile && FileRelationshipManager.isPrimary(libraryDir, file) }
            .mapNotNull { file ->
                val relative = runCatching {
                    DocumentIndexRules.normalizeRelativePath(
                        LibraryFileAccess.relativePath(libraryDir, file),
                    )
                }.getOrNull() ?: return@mapNotNull null
                relative to file
            }
            .toList()

    /**
     * Applies index-only changes. [LibraryIndexUpkeep.Action.REMOVE] and
     * [LibraryIndexUpkeep.Action.DUPLICATE] drop rows and generated text.
     * The file in the library is left where it is.
     */
    private fun applyUpkeep(
        repository: DocumentIndexRepository,
        analysis: LibraryAnalysisRepository,
        passages: PassageIndexRepository,
        libraryDir: File,
        documentsByPath: Map<String, IndexedDocument>,
        presentPaths: Set<String>,
        actions: Map<String, LibraryIndexUpkeep.Action>,
    ) {
        var removed = 0
        var duplicates = 0
        var reindexed = 0
        for ((path, action) in actions) {
            try {
                val document = documentsByPath[path]
                when (action) {
                    LibraryIndexUpkeep.Action.REMOVE ->
                        if (dropIndexedCopy(repository, analysis, passages, libraryDir, document, path)) removed += 1
                    LibraryIndexUpkeep.Action.DUPLICATE ->
                        if (dropIndexedCopy(repository, analysis, passages, libraryDir, document, path)) duplicates += 1
                    LibraryIndexUpkeep.Action.REINDEX ->
                        if (markForReindex(repository, analysis, libraryDir, document)) reindexed += 1
                    LibraryIndexUpkeep.Action.UNCHANGED -> Unit
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (throwable: Throwable) {
                Timber.tag(TAG).w(throwable, "index upkeep failed for %s", path)
            }
        }
        for (row in runCatching { analysis.all() }.getOrDefault(emptyList())) {
            if (row.relativePath in presentPaths) continue
            runCatching { analysis.remove(row.relativePath) }
                .onFailure { error ->
                    if (error is CancellationException) throw error
                    Timber.tag(TAG).w(error, "could not drop analysis for %s", row.relativePath)
                }
        }
        if (removed > 0 || duplicates > 0 || reindexed > 0) {
            Timber.tag(TAG).i(
                "upkeep removed=%s duplicates=%s reindex=%s",
                removed,
                duplicates,
                reindexed,
            )
        }
    }

    /** Drops the index row, its generated text, its passages, and the analysis row. */
    private fun dropIndexedCopy(
        repository: DocumentIndexRepository,
        analysis: LibraryAnalysisRepository,
        passages: PassageIndexRepository,
        libraryDir: File,
        document: IndexedDocument?,
        relativePath: String,
    ): Boolean {
        if (document != null && !repository.removeDocument(document.documentId)) return false
        if (document != null) deleteGeneratedText(libraryDir, document)
        passages.remove(relativePath)
        val analysisRemoved = analysis.remove(relativePath)
        return document != null || analysisRemoved
    }

    /**
     * Marks a changed document for extraction. The previous sidecar and
     * passages stay until the new extract is published.
     */
    private fun markForReindex(
        repository: DocumentIndexRepository,
        analysis: LibraryAnalysisRepository,
        libraryDir: File,
        document: IndexedDocument?,
    ): Boolean {
        if (document == null || repository.isExtractionActive(document.documentId)) return false
        var changed = false
        if (document.extractionStatus == DocumentExtractionStatus.READY) {
            if (!repository.markChanged(document.documentId)) return false
            SidecarCheckpoint.discardUncommitted(libraryDir, document.documentId)
            changed = true
        }
        if (analysis.invalidate(document.relativePath)) changed = true
        return changed
    }

    /**
     * Stores passages for ready documents that are not in the passage index
     * yet, or whose saved stamp no longer matches. At most [maxFiles]
     * documents per scan. ZIM packs are skipped.
     */
    private suspend fun indexMissingPassages(
        context: Context,
        libraryDir: File,
        present: List<Pair<String, File>>,
        actions: Map<String, LibraryIndexUpkeep.Action>,
        repository: DocumentIndexRepository,
        passages: PassageIndexRepository,
        analysis: LibraryAnalysisRepository,
        maxFiles: Int,
    ): Boolean {
        val presentPaths = present.map { it.first }.toHashSet()
        for (path in passages.indexedDocumentPaths()) {
            if (ZimArticlePlan.isArticleKey(path)) continue
            if (path !in presentPaths) passages.remove(path)
        }
        var built = 0
        for ((relative, file) in present) {
            val liveDecision = PowerResourceManager.decision(context)
            if (!liveDecision.backgroundIndexingAllowed) return false
            if (built >= minOf(maxFiles, liveDecision.batchLimits.documents)) break
            yield()
            val action = actions[relative]
            if (action == LibraryIndexUpkeep.Action.REMOVE ||
                action == LibraryIndexUpkeep.Action.DUPLICATE
            ) {
                continue
            }
            if (!PassageText.isPassageSource(file.extension)) continue
            val row = runCatching { repository.findByPath(relative) }.getOrNull() ?: continue
            if (row.extractionStatus != DocumentExtractionStatus.READY) continue
            if (file.length() != row.sizeBytes || file.lastModified() != row.lastModifiedMs) continue
            // Completion is decided by the stored passage rows and stamp, not
            // by an old index_complete flag. A misleading flag with no rows
            // still falls through and rebuilds the passage index.
            val passageCurrent = passages.isCurrent(
                relative,
                row.sizeBytes,
                row.lastModifiedMs,
            )
            val passageComplete = row.indexComplete &&
                row.passageIndexVersion == KnowledgeInventory.PASSAGE_INDEX_VERSION
            val capped = !row.indexComplete &&
                row.indexNote == PassageText.PASSAGE_CAP_NOTE
            if (passageCurrent && (passageComplete || capped)) {
                analysis.markPassagesIndexed(relative)
                SidecarCheckpoint.discardBackup(libraryDir, row.documentId)
                continue
            }
            val sidecar = File(libraryDir, "documents/extracted/by-id/${row.documentId}.txt")
            if (!sidecar.isFile || sidecar.length() <= 0L) continue
            val wrote = PowerResourceManager.withBackgroundSlot(context) {
                if (!PowerResourceManager.decision(context).backgroundIndexingAllowed) {
                    return@withBackgroundSlot null
                }
                PassageIndexer.writeSidecar(
                    passages,
                    relative,
                    row.displayName,
                    sidecar,
                    row.sizeBytes,
                    row.lastModifiedMs,
                )
            } ?: return false
            if (!wrote.written) {
                repository.recordAttemptError(row.documentId, wrote.note)
                continue
            }
            repository.recordIndexResult(row.documentId, wrote.complete, wrote.note)
            if (row.contentSha256.isNullOrBlank()) {
                runCatching {
                    repository.recordSourceHash(row.documentId, LibraryIndexUpkeep.contentKey(file))
                }
            }
            SidecarCheckpoint.discardBackup(libraryDir, row.documentId)
            analysis.markPassagesIndexed(relative)
            built += 1
        }
        if (built > 0) Timber.tag(TAG).i("passages built=%s", built)
        return true
    }

    private fun readySidecar(libraryDir: File, document: IndexedDocument): Boolean {
        val sidecar = File(libraryDir, "documents/extracted/by-id/${document.documentId}.txt")
        return sidecar.isFile && sidecar.length() > 0L
    }

    /** Deletes only the generated text for this document id. */
    private fun deleteGeneratedText(libraryDir: File, document: IndexedDocument) {
        val id = document.documentId
        if (id.isBlank() || id.any { it == '/' || it == '\\' || it == '.' }) return
        if (document.sidecarName != "$id.txt") return
        val directory = File(File(File(libraryDir, "documents"), "extracted"), "by-id")
        File(directory, "$id.txt").delete()
        File(directory, "$id.txt.partial").delete()
        File(directory, "$id.txt.backup").delete()
        File(directory, "$id.txt.publishing").delete()
    }

    private fun isStaging(libraryDir: File, file: File): Boolean {
        val relative = runCatching { LibraryFileAccess.relativePath(libraryDir, file) }.getOrNull()
            ?: return false
        val parts = relative.split('/')
        val stagingRoots = LibraryPaths.storageBranches + setOf("documents", "maps")
        if (parts.size == 2 && parts[0] in stagingRoots) return true
        return LibraryPaths.categoryId(relative) == "09_Review_Unclassified"
    }
}
