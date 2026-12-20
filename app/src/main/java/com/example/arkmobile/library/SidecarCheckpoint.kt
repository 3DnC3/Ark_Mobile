package com.example.arkmobile.library

import java.io.File

/**
 * Publishes an extracted sidecar without dropping the previous file until the
 * new one is in place. A backup stays until the caller commits the row.
 * The user's source file is never touched.
 */
internal object SidecarCheckpoint {

    fun publish(temp: File, finalSidecar: File): Boolean {
        if (!temp.isFile || temp.length() <= 0L) return false
        val parent = finalSidecar.parentFile ?: return false
        if (!parent.isDirectory && !parent.mkdirs()) return false
        val staging = File(parent, finalSidecar.name + ".publishing")
        val backup = File(parent, finalSidecar.name + ".backup")
        if (staging.exists() && !staging.delete()) return false
        if (!temp.renameTo(staging)) {
            temp.copyTo(staging, overwrite = true)
            if (!staging.isFile || staging.length() <= 0L) return false
            temp.delete()
        }
        if (!finalSidecar.exists()) {
            return staging.renameTo(finalSidecar) && finalSidecar.isFile
        }
        if (backup.exists() && !backup.delete()) {
            staging.delete()
            return false
        }
        if (!finalSidecar.renameTo(backup)) {
            staging.delete()
            return false
        }
        if (!staging.renameTo(finalSidecar)) {
            backup.renameTo(finalSidecar)
            staging.delete()
            return false
        }
        return finalSidecar.isFile && finalSidecar.length() > 0L
    }

    /** Puts a backup back when it is still the recorded extract. */
    fun restoreBackup(libraryDir: File, documentId: String, previousSize: Long): Boolean {
        if (!isSafeDocumentId(documentId) || previousSize <= 0L) return false
        val directory = sidecarDirectory(libraryDir)
        val finalSidecar = File(directory, "$documentId.txt")
        val backup = File(directory, "$documentId.txt.backup")
        if (!backup.isFile || backup.length() != previousSize) return false
        if (finalSidecar.exists() && !finalSidecar.delete()) return false
        return backup.renameTo(finalSidecar) &&
            finalSidecar.isFile &&
            finalSidecar.length() == previousSize
    }

    /**
     * Repairs one document before the database row leaves EXTRACTING.
     * Returns the action that was applied. Backup deletion for [CheckpointAction.KEEP]
     * happens only when the published sidecar still matches the row.
     */
    fun apply(
        libraryDir: File,
        document: IndexedDocument,
        action: CheckpointAction,
    ) {
        if (!isSafeDocumentId(document.documentId) || document.sidecarName != "${document.documentId}.txt") {
            return
        }
        val directory = sidecarDirectory(libraryDir)
        val finalSidecar = File(directory, "${document.documentId}.txt")
        val backup = File(directory, "${document.documentId}.txt.backup")
        when (action) {
            CheckpointAction.RESTORE_PREVIOUS ->
                restoreBackup(libraryDir, document.documentId, document.extractedSizeBytes)
            CheckpointAction.KEEP -> {
                if (backup.isFile &&
                    finalSidecar.isFile &&
                    finalSidecar.length() == document.extractedSizeBytes &&
                    document.extractedSizeBytes > 0L
                ) {
                    backup.delete()
                }
            }
            CheckpointAction.COMMIT_NEW,
            CheckpointAction.REQUEUE,
            -> Unit
        }
    }

    fun discardUncommitted(libraryDir: File, documentId: String) {
        if (!isSafeDocumentId(documentId)) return
        val directory = sidecarDirectory(libraryDir)
        File(directory, "$documentId.txt.partial").delete()
        File(directory, "$documentId.txt.publishing").delete()
    }

    fun discardBackup(libraryDir: File, documentId: String) {
        if (!isSafeDocumentId(documentId)) return
        File(sidecarDirectory(libraryDir), "$documentId.txt.backup").delete()
    }

    fun sidecarDirectory(libraryDir: File): File =
        File(File(File(libraryDir, "documents"), "extracted"), "by-id")

    fun isSafeDocumentId(id: String): Boolean =
        id.isNotBlank() && id.none { it == '/' || it == '\\' || it == '.' }
}
