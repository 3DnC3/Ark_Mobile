package com.example.arkmobile.library

import android.content.Context
import com.example.arkmobile.ai.resource.AIResourceManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
 *    (invoked at app start; idempotent — READY documents are skipped)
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
        val candidates = libraryDir.walkTopDown()
            .onEnter { dir -> dir.name != "databases" && dir.name != "extracted" }
            .filter { file ->
                file.isFile &&
                    DocumentIndexer.isIndexable(file) &&
                    FileRelationshipManager.isPrimary(libraryDir, file)
            }
            .take(MAX_SCAN_FILES)
            .toList()
        var indexed = 0
        DocumentIndexRepository(appContext, libraryDir).use { repository ->
            // One batch reset per scan instead of one per file.
            runCatching { repository.resetInterruptedExtractions() }
            for (file in candidates) {
                try {
                    if (DocumentIndexer.ensureIndexed(repository, appContext, libraryDir, file)) indexed += 1
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (throwable: Throwable) {
                    Timber.tag(TAG).w(throwable, "scan indexing failed for %s", file.name)
                }
            }
        }
        if (candidates.isNotEmpty()) {
            Timber.tag(TAG).i("scan considered=%s indexed=%s", candidates.size, indexed)
        }
        ScanSummary(candidates.size, indexed, deferred = false)
    }
}
