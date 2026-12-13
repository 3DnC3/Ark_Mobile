package com.example.arkmobile.library

import android.content.Context
import android.net.Uri
import com.example.arkmobile.LibraryStorageManager
import com.example.arkmobile.ai.resource.AIWorkloadScheduler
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
    ): Boolean =
        withContext(Dispatchers.IO) {
            if (!isIndexable(file)) return@withContext false
            if (deferrable) {
                val allowed = AIWorkloadScheduler.runIndexingIfAllowed(
                    context.applicationContext,
                    deferrable = true,
                ) { true }
                if (allowed != true) return@withContext false
            }
            val relativePath = runCatching {
                LibraryFileAccess.relativePath(libraryDir, file)
            }.getOrNull() ?: return@withContext false
            val storage = LibraryStorageManager(context.applicationContext)
            DocumentIndexRepository(context.applicationContext, libraryDir).use { repository ->
                val existing = runCatching { repository.findByPath(relativePath) }.getOrNull()
                if (existing != null && existing.extractionStatus == DocumentExtractionStatus.READY) {
                    val sidecar = storage.extractedSidecarFile(existing.documentId)
                    if (sidecar.isFile && sidecar.length() == existing.extractedSizeBytes && sidecar.length() > 0L) {
                        return@withContext true
                    }
                }
                runCatching { repository.resetInterruptedExtractions() }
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
}
