package com.example.arkmobile.library

import android.content.Context
import android.net.Uri
import com.example.arkmobile.LibraryStorageManager
import com.example.arkmobile.ai.resource.AIResourceManager
import com.example.arkmobile.document.DocumentExtractionManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Shared ingestion entry point: registers a library file in the document
 * index (if needed) and extracts its text into the by-id sidecar the AI
 * retriever searches. Idempotent — already-READY documents with a valid
 * sidecar are left untouched. Called after downloads complete and when a
 * reader first opens a document, so indexed content is usable immediately.
 */
object DocumentIndexer {

    private val indexableExtensions = setOf(
        "pdf", "txt", "md", "markdown", "mdown", "docx", "epub",
        "html", "htm", "csv", "json", "xml", "yaml", "yml",
    )

    fun isIndexable(file: File): Boolean =
        file.isFile && file.extension.lowercase() in indexableExtensions

    /**
     * @param deferrable background indexing (downloads, scans) may be
     * deferred under memory/thermal pressure; user-initiated opens pass
     * false so the document indexes immediately.
     */
    suspend fun ensureIndexed(
        context: Context,
        libraryDir: File,
        file: File,
        deferrable: Boolean = true,
    ): Boolean {
        if (!isIndexable(file)) return false
        return DocumentIndexRepository(context.applicationContext, libraryDir).use { repository ->
            // Standalone call (reader open, download): recover work left
            // EXTRACTING by a process that died before finishing.
            runCatching { repository.resetInterruptedExtractions() }
            ensureIndexed(repository, context, libraryDir, file, deferrable)
        }
    }

    /**
     * Indexes [file] with an already-open [repository]. A library scan creates
     * one repository for the whole batch and resets interrupted extractions
     * once, instead of constructing a helper (and running a global UPDATE) per
     * file.
     */
    internal suspend fun ensureIndexed(
        repository: DocumentIndexRepository,
        context: Context,
        libraryDir: File,
        file: File,
        deferrable: Boolean = true,
        indexPassages: Boolean = true,
    ): Boolean =
        withContext(Dispatchers.IO) {
            if (!isIndexable(file)) return@withContext false
            if (deferrable && !AIResourceManager.shouldIndexNow(context.applicationContext, deferrable)) {
                return@withContext false
            }
            val relativePath = runCatching {
                LibraryFileAccess.relativePath(libraryDir, file)
            }.getOrNull() ?: return@withContext false
            val storage = LibraryStorageManager(context.applicationContext)
            val existing = runCatching { repository.findByPath(relativePath) }.getOrNull()
            if (existing != null && existing.extractionStatus == DocumentExtractionStatus.READY) {
                val sidecar = storage.extractedSidecarFile(existing.documentId)
                val sidecarReady = sidecar.isFile &&
                    sidecar.length() == existing.extractedSizeBytes &&
                    sidecar.length() > 0L
                val fileChanged = file.length() != existing.sizeBytes ||
                    file.lastModified() != existing.lastModifiedMs
                if (sidecarReady && !fileChanged) return@withContext true
                if (fileChanged && !repository.markChanged(existing.documentId)) {
                    return@withContext false
                }
                if (fileChanged) {
                    sidecar.delete()
                    File(sidecar.parentFile, existing.documentId + ".txt.partial").delete()
                    runCatching {
                        LibraryAnalysisRepository(context.applicationContext, libraryDir).use { analysis ->
                            analysis.invalidate(relativePath)
                        }
                    }
                }
            }
            val document = existing ?: repository.registerDocument(file)
            if (!repository.markExtractionStarted(document.documentId)) {
                // Another extraction is already running (or it just became READY).
                return@withContext runCatching { repository.findById(document.documentId) }
                    .getOrNull()?.extractionStatus == DocumentExtractionStatus.READY
            }
            val finalSidecar = storage.extractedSidecarFile(document.documentId)
            finalSidecar.parentFile?.mkdirs()
            val tempSidecar = File(finalSidecar.parentFile, document.documentId + ".txt.partial")
            tempSidecar.delete()
            val observedSize = file.length()
            val observedModified = file.lastModified()
            try {
                val extracted = DocumentExtractionManager(context.applicationContext)
                    .extractDocument(Uri.fromFile(file), tempSidecar)
                extracted.exceptionOrNull()?.let { error ->
                    repository.markExtractionFailed(
                        document.documentId,
                        error.message ?: "Text extraction failed.",
                    )
                    tempSidecar.delete()
                    return@withContext false
                }
                if (!tempSidecar.isFile || tempSidecar.length() <= 0L) {
                    repository.markExtractionFailed(document.documentId, "Extracted text is empty.")
                    tempSidecar.delete()
                    return@withContext false
                }
                if (finalSidecar.exists()) finalSidecar.delete()
                val moved = tempSidecar.renameTo(finalSidecar) || run {
                    tempSidecar.copyTo(finalSidecar, overwrite = true)
                    tempSidecar.delete()
                    true
                }
                if (!moved) {
                    repository.markExtractionFailed(document.documentId, "Could not publish extracted text.")
                    return@withContext false
                }
                val ready = repository.markExtractionReady(document.documentId, finalSidecar.length())
                if (!ready) {
                    repository.markExtractionFailed(document.documentId, "Could not publish extracted text.")
                } else if (file.length() == observedSize && file.lastModified() == observedModified) {
                    repository.updateFileStamp(document.documentId, observedSize, observedModified)
                    if (indexPassages) {
                        PassageIndexer.writeSidecar(
                            context.applicationContext,
                            libraryDir,
                            relativePath,
                            file.name,
                            finalSidecar,
                            observedSize,
                            observedModified,
                        )
                    }
                }
                ready
            } catch (e: Exception) {
                runCatching {
                    repository.markExtractionFailed(document.documentId, e.message)
                }
                tempSidecar.delete()
                false
            }
        }
}
