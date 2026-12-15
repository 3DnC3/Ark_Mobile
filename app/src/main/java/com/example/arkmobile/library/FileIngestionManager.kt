package com.example.arkmobile.library

import android.content.Context
import com.example.arkmobile.ai.resource.AIResourceManager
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
 *  - downloads: LibraryDownloadService.publishSaved → ensureIndexed
 *  - SAF imports: FileImportManager registers + extracts inline
 *  - readers opening a document: ensureIndexed on open
 *  - files copied into library storage externally: [scanLibrary] below
 *    (invoked at app start). A changed file is extracted again. A deleted
 *    path and a duplicate copy are dropped from the index. The user's
 *    own file is never deleted here. Ready document text is also stored
 *    as passages (file name, page, and section). ZIM packs are not copied
 *    into that passage index.
 *
 * ZIM/map archives need no extraction: they are searched natively
 * (ZimReference / map metadata readers) once present in the library.
 */
object FileIngestionManager {

    private const val TAG = "ArkLibraryIngest"
    private const val MAX_SCAN_FILES = 200

    data class ScanSummary(
        val considered: Int,
        val indexed: Int,
        val deferred: Boolean,
    )

    /**
     * Finds indexable primary documents in the library that are not yet
     * READY and indexes them (bounded, resumable: a later scan retries
     * whatever is still pending). Defers entirely when the resource
     * manager reports low-memory/emergency mode.
     */
    suspend fun scanLibrary(context: Context): ScanSummary = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val libraryDir = com.example.arkmobile.LibraryStorageManager(appContext).libraryDir
        if (!libraryDir.isDirectory) return@withContext ScanSummary(0, 0, deferred = false)
        if (!AIResourceManager.shouldIndexNow(appContext, deferrable = true)) {
            Timber.tag(TAG).i("scan deferred by resource policy (mode=%s)", AIResourceManager.mode(appContext))
            return@withContext ScanSummary(0, 0, deferred = true)
        }
        val present = presentPrimaryFiles(libraryDir)
        val presentByPath = present.associate { (path, file) -> path to file }
        var considered = 0
        var indexed = 0
        DocumentIndexRepository(appContext, libraryDir).use { repository ->
            // One batch reset per scan instead of one per file.
            runCatching { repository.resetInterruptedExtractions() }
            val documents = runCatching { repository.listDocuments() }.getOrDefault(emptyList())
            val documentsByPath = documents.associateBy { it.relativePath }
            val actions = LibraryIndexUpkeep.decide(
                tracked = documents.map { row ->
                    LibraryIndexUpkeep.Tracked(row.relativePath, row.sizeBytes, row.lastModifiedMs)
                },
                present = present.map { (path, file) ->
                    LibraryIndexUpkeep.Present(path, file.length(), file.lastModified())
                },
                contentKey = { path ->
                    val file = presentByPath[path]
                    if (file == null) path else runCatching { LibraryIndexUpkeep.contentKey(file) }.getOrElse { path }
                },
            )
            LibraryAnalysisRepository(appContext, libraryDir).use { analysis ->
                PassageIndexRepository(appContext, libraryDir).use { passages ->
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
                    if (considered >= MAX_SCAN_FILES) break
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
                        if (DocumentIndexer.ensureIndexed(
                                repository,
                                appContext,
                                libraryDir,
                                file,
                                indexPassages = false,
                            )
                        ) {
                            indexed += 1
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (throwable: Throwable) {
                        Timber.tag(TAG).w(throwable, "scan indexing failed for %s", file.name)
                    }
                }
                analyzeUnanalyzedFiles(appContext, libraryDir, present, actions, analysis)
                // Filing moves paths after [present] was captured. Read the
                // library again so the new passage path is kept and the old
                // one is dropped.
                val filed = presentPrimaryFiles(libraryDir)
                PassageIndexRepository(appContext, libraryDir).use { passages ->
                    indexMissingPassages(libraryDir, filed, actions, repository, passages)
                }
            }
        }
        if (considered > 0) {
            Timber.tag(TAG).i("scan considered=%s indexed=%s", considered, indexed)
        }
        ScanSummary(considered, indexed, deferred = false)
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
    ) {
        var analyzed = 0
        for ((relative, file) in present) {
            if (analyzed >= MAX_SCAN_FILES) break
            val action = actions[relative]
            if (action == LibraryIndexUpkeep.Action.DUPLICATE ||
                action == LibraryIndexUpkeep.Action.REMOVE
            ) {
                continue
            }
            try {
                val existing = analysis.find(relative)
                if (existing != null &&
                    existing.searchTerms.isNotEmpty() &&
                    existing.matchesFile(file)
                ) {
                    continue
                }
                val staging = existing == null && isStaging(libraryDir, file)
                analyzed += 1
                LibraryAnalysisService.analyzeFile(
                    context = context,
                    libraryDir = libraryDir,
                    file = file,
                    fileIntoCategory = staging,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (throwable: Throwable) {
                Timber.tag(TAG).w(throwable, "scan analysis failed for %s", file.name)
            }
        }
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
                        if (markForReindex(repository, analysis, passages, libraryDir, document)) reindexed += 1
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

    /** Marks a changed document for extraction and clears its search words. */
    private fun markForReindex(
        repository: DocumentIndexRepository,
        analysis: LibraryAnalysisRepository,
        passages: PassageIndexRepository,
        libraryDir: File,
        document: IndexedDocument?,
    ): Boolean {
        if (document == null || repository.isExtractionActive(document.documentId)) return false
        var changed = false
        if (document.extractionStatus == DocumentExtractionStatus.READY) {
            if (!repository.markChanged(document.documentId)) return false
            deleteGeneratedText(libraryDir, document)
            changed = true
        }
        passages.remove(document.relativePath)
        if (analysis.invalidate(document.relativePath)) changed = true
        return changed
    }

    /**
     * Stores passages for ready documents that are not in the passage index
     * yet, or whose saved stamp no longer matches. At most [MAX_SCAN_FILES]
     * documents per scan. ZIM packs are skipped.
     */
    private suspend fun indexMissingPassages(
        libraryDir: File,
        present: List<Pair<String, File>>,
        actions: Map<String, LibraryIndexUpkeep.Action>,
        repository: DocumentIndexRepository,
        passages: PassageIndexRepository,
    ) {
        val presentPaths = present.map { it.first }.toHashSet()
        for (path in passages.indexedPaths()) {
            if (path !in presentPaths) passages.remove(path)
        }
        var built = 0
        for ((relative, file) in present) {
            if (built >= MAX_SCAN_FILES) break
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
            if (passages.isCurrent(relative, row.sizeBytes, row.lastModifiedMs)) continue
            val sidecar = File(libraryDir, "documents/extracted/by-id/${row.documentId}.txt")
            if (!sidecar.isFile || sidecar.length() <= 0L) continue
            PassageIndexer.writeSidecar(
                passages,
                relative,
                row.displayName,
                sidecar,
                row.sizeBytes,
                row.lastModifiedMs,
            )
            built += 1
        }
        if (built > 0) Timber.tag(TAG).i("passages built=%s", built)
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
