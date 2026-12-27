package com.example.arkmobile.library

import android.content.Context
import android.net.Uri
import com.example.arkmobile.DocumentSidecarPaths
import com.example.arkmobile.ai.resource.AIResourceManager
import com.example.arkmobile.ai.resource.PowerResourceManager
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

    fun isIndexable(file: File): Boolean =
        file.isFile && PassageText.isPassageSource(file.extension)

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
            PassageIndexRepository(context.applicationContext, libraryDir).use { passages ->
                runCatching {
                    LibraryIndexRecovery.recover(libraryDir, repository, passages)
                }
            }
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
            val existing = runCatching { repository.findByPath(relativePath) }.getOrNull()
            val priorExtractedSize = existing?.extractedSizeBytes ?: 0L
            val hadPrevious = if (existing == null) {
                false
            } else {
                val priorSidecar = DocumentSidecarPaths.sidecarFile(libraryDir, existing.documentId)
                KnowledgeInventory.previousIndexIntact(
                    priorExtractedSize,
                    if (priorSidecar.isFile) priorSidecar.length() else -1L,
                )
            }
            if (existing != null && existing.extractionStatus == DocumentExtractionStatus.READY) {
                val sidecar = DocumentSidecarPaths.sidecarFile(libraryDir, existing.documentId)
                val sidecarReady = sidecar.isFile &&
                    sidecar.length() == existing.extractedSizeBytes &&
                    sidecar.length() > 0L
                val fileChanged = file.length() != existing.sizeBytes ||
                    file.lastModified() != existing.lastModifiedMs
                if (sidecarReady && !fileChanged) {
                    if (existing.contentSha256.isNullOrBlank()) {
                        rememberSourceHash(repository, existing.documentId, file)
                    }
                    if (!indexPassages) return@withContext true
                    val passagesCurrent = PassageIndexRepository(
                        context.applicationContext,
                        libraryDir,
                    ).use { passages ->
                        passages.isCurrent(relativePath, file.length(), file.lastModified())
                    }
                    val passageComplete = existing.indexComplete &&
                        existing.passageIndexVersion == KnowledgeInventory.PASSAGE_INDEX_VERSION
                    val capped = !existing.indexComplete &&
                        existing.indexNote == PassageText.PASSAGE_CAP_NOTE
                    if (passagesCurrent && (passageComplete || capped)) {
                        return@withContext true
                    }
                    val written = PassageIndexer.writeSidecar(
                        context.applicationContext,
                        libraryDir,
                        relativePath,
                        existing.displayName,
                        sidecar,
                        existing.sizeBytes,
                        existing.lastModifiedMs,
                    )
                    if (!written.written) {
                        repository.recordAttemptError(existing.documentId, written.note)
                        return@withContext false
                    }
                    rememberIndexResult(repository, existing.documentId, written)
                    return@withContext true
                }
                if (fileChanged && !repository.markChanged(existing.documentId)) {
                    return@withContext false
                }
                if (fileChanged) {
                    SidecarCheckpoint.discardUncommitted(libraryDir, existing.documentId)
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
            val finalSidecar = DocumentSidecarPaths.sidecarFile(libraryDir, document.documentId)
            finalSidecar.parentFile?.mkdirs()
            val tempSidecar = File(finalSidecar.parentFile, document.documentId + ".txt.partial")
            tempSidecar.delete()
            val observedSize = file.length()
            val observedModified = file.lastModified()
            try {
                val extracted = PowerResourceManager.withExtractionSlot(
                    context.applicationContext,
                ) {
                    DocumentExtractionManager(context.applicationContext)
                        .extractDocument(Uri.fromFile(file), tempSidecar)
                }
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
                val published = SidecarCheckpoint.publish(tempSidecar, finalSidecar)
                if (!published) {
                    repository.markExtractionFailed(
                        document.documentId,
                        "Could not publish extracted text.",
                    )
                    tempSidecar.delete()
                    return@withContext false
                }
                if (indexPassages) {
                    val written = PassageIndexer.writeSidecar(
                        context.applicationContext,
                        libraryDir,
                        relativePath,
                        file.name,
                        finalSidecar,
                        observedSize,
                        observedModified,
                    )
                    if (!written.written) {
                        if (hadPrevious) {
                            SidecarCheckpoint.restoreBackup(
                                libraryDir,
                                document.documentId,
                                priorExtractedSize,
                            )
                            repository.markExtractionFailed(
                                document.documentId,
                                written.note ?: "Passage write failed.",
                            )
                            return@withContext false
                        }
                        val textReady = repository.markExtractionReady(
                            document.documentId,
                            finalSidecar.length(),
                        )
                        if (!textReady) {
                            repository.markExtractionFailed(
                                document.documentId,
                                written.note ?: "Passage write failed.",
                            )
                            return@withContext false
                        }
                        if (file.length() == observedSize && file.lastModified() == observedModified) {
                            repository.updateFileStamp(
                                document.documentId,
                                observedSize,
                                observedModified,
                            )
                            rememberSourceHash(repository, document.documentId, file)
                        }
                        repository.recordAttemptError(document.documentId, written.note)
                        SidecarCheckpoint.discardBackup(libraryDir, document.documentId)
                        return@withContext false
                    }
                    val passagesReady = repository.markExtractionReady(
                        document.documentId,
                        finalSidecar.length(),
                    )
                    if (!passagesReady) {
                        repository.markExtractionFailed(
                            document.documentId,
                            "Could not publish extracted text.",
                        )
                        return@withContext false
                    }
                    if (file.length() == observedSize && file.lastModified() == observedModified) {
                        repository.updateFileStamp(
                            document.documentId,
                            observedSize,
                            observedModified,
                        )
                        rememberSourceHash(repository, document.documentId, file)
                        rememberIndexResult(repository, document.documentId, written)
                    }
                    SidecarCheckpoint.discardBackup(libraryDir, document.documentId)
                    return@withContext true
                }
                val ready = repository.markExtractionReady(document.documentId, finalSidecar.length())
                if (!ready) {
                    if (hadPrevious) {
                        SidecarCheckpoint.restoreBackup(
                            libraryDir,
                            document.documentId,
                            priorExtractedSize,
                        )
                    }
                    repository.markExtractionFailed(
                        document.documentId,
                        "Could not publish extracted text.",
                    )
                    return@withContext false
                }
                if (file.length() == observedSize && file.lastModified() == observedModified) {
                    val stampChanged = existing == null ||
                        existing.sizeBytes != observedSize ||
                        existing.lastModifiedMs != observedModified
                    repository.updateFileStamp(
                        document.documentId,
                        observedSize,
                        observedModified,
                        resetCompleteness = stampChanged && hadPrevious,
                    )
                    rememberSourceHash(repository, document.documentId, file)
                }
                SidecarCheckpoint.discardBackup(libraryDir, document.documentId)
                ready
            } catch (e: Exception) {
                val stillExtracting = runCatching {
                    repository.findById(document.documentId)?.extractionStatus ==
                        DocumentExtractionStatus.EXTRACTING
                }.getOrDefault(false)
                if (stillExtracting && hadPrevious) {
                    SidecarCheckpoint.restoreBackup(
                        libraryDir,
                        document.documentId,
                        priorExtractedSize,
                    )
                }
                if (stillExtracting) {
                    runCatching {
                        repository.markExtractionFailed(document.documentId, e.message)
                    }
                }
                tempSidecar.delete()
                false
            }
        }

    /**
     * Writes passages for a document that is already extracted. Does not extract
     * again. Returns false when the sidecar is missing or the passage write fails.
     */
    internal suspend fun indexReadyPassages(
        context: Context,
        libraryDir: File,
        file: File,
    ): Boolean = withContext(Dispatchers.IO) {
        if (!file.isFile) return@withContext false
        if (!PassageText.isPassageSource(file.extension)) return@withContext true
        val relativePath = runCatching {
            LibraryFileAccess.relativePath(libraryDir, file)
        }.getOrNull() ?: return@withContext false
        DocumentIndexRepository(context.applicationContext, libraryDir).use { repository ->
            val row = runCatching { repository.findByPath(relativePath) }.getOrNull()
                ?: return@use false
            if (row.extractionStatus != DocumentExtractionStatus.READY) return@use false
            val sidecar = runCatching {
                DocumentSidecarPaths.sidecarFile(libraryDir, row.documentId)
            }.getOrNull() ?: return@use false
            val written = PassageIndexer.writeSidecar(
                context.applicationContext,
                libraryDir,
                relativePath,
                row.displayName,
                sidecar,
                row.sizeBytes,
                row.lastModifiedMs,
            )
            if (!written.written) {
                repository.recordAttemptError(row.documentId, written.note)
                return@use false
            }
            if (row.contentSha256.isNullOrBlank()) {
                rememberSourceHash(repository, row.documentId, file)
            }
            rememberIndexResult(repository, row.documentId, written)
            true
        }
    }

    private fun rememberSourceHash(
        repository: DocumentIndexRepository,
        documentId: String,
        file: File,
    ) {
        val hash = runCatching { LibraryIndexUpkeep.contentKey(file) }.getOrNull() ?: return
        runCatching { repository.recordSourceHash(documentId, hash) }
    }

    private fun rememberIndexResult(
        repository: DocumentIndexRepository,
        documentId: String,
        written: PassageWriteResult,
    ) {
        runCatching {
            repository.recordIndexResult(
                documentId,
                complete = written.written && written.complete,
                note = written.note,
            )
        }
    }
}
