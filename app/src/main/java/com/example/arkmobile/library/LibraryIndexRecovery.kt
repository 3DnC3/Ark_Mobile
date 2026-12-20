package com.example.arkmobile.library

import java.io.File

/**
 * Repairs index rows left EXTRACTING or half-published when the process died.
 * A new sidecar is kept only after its passages are stored. Otherwise the
 * previous sidecar is put back and the row can be processed again.
 */
internal object LibraryIndexRecovery {

    fun recover(
        libraryDir: File,
        repository: DocumentIndexRepository,
        passages: PassageIndexRepository,
    ) {
        val documents = runCatching { repository.listDocuments() }.getOrDefault(emptyList())
        for (document in documents) {
            if (repository.isExtractionActive(document.documentId)) continue
            if (!SidecarCheckpoint.isSafeDocumentId(document.documentId)) continue
            val directory = SidecarCheckpoint.sidecarDirectory(libraryDir)
            val finalSidecar = File(directory, "${document.documentId}.txt")
            val backup = File(directory, "${document.documentId}.txt.backup")
            val source = File(libraryDir, document.relativePath)
            val passagesMatchNew = source.isFile && passages.isCurrent(
                document.relativePath,
                source.length(),
                source.lastModified(),
            )
            val action = KnowledgeInventory.checkpoint(
                extracting = document.extractionStatus == DocumentExtractionStatus.EXTRACTING,
                extractedSizeBytes = document.extractedSizeBytes,
                finalBytes = if (finalSidecar.isFile) finalSidecar.length() else -1L,
                backupBytes = if (backup.isFile) backup.length() else -1L,
                passagesMatchNewFile = passagesMatchNew,
            )
            if (action == CheckpointAction.COMMIT_NEW) {
                commitNewSidecar(libraryDir, repository, passages, document, source, finalSidecar)
            } else {
                SidecarCheckpoint.apply(libraryDir, document, action)
            }
        }
        runCatching { repository.resetInterruptedExtractions() }
    }

    private fun commitNewSidecar(
        libraryDir: File,
        repository: DocumentIndexRepository,
        passages: PassageIndexRepository,
        document: IndexedDocument,
        source: File,
        finalSidecar: File,
    ) {
        if (!source.isFile || !finalSidecar.isFile || finalSidecar.length() <= 0L) return
        val wrote = PassageIndexer.writeSidecar(
            passages,
            document.relativePath,
            document.displayName,
            finalSidecar,
            source.length(),
            source.lastModified(),
        )
        if (!wrote.written) return
        if (!repository.markExtractionReady(document.documentId, finalSidecar.length())) return
        repository.updateFileStamp(document.documentId, source.length(), source.lastModified())
        repository.recordIndexResult(document.documentId, wrote.complete, wrote.note)
        if (document.contentSha256.isNullOrBlank()) {
            val hash = runCatching { LibraryIndexUpkeep.contentKey(source) }.getOrNull()
            if (hash != null) repository.recordSourceHash(document.documentId, hash)
        }
        SidecarCheckpoint.discardBackup(libraryDir, document.documentId)
    }
}
