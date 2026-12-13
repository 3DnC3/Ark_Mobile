package com.example.arkmobile.library

import com.example.arkmobile.importing.MarkerDirectoryGuard
import java.io.File
import java.util.UUID

/**
 * Small index surface needed by library file deletion.
 */
interface LibraryDocumentIndex {
    fun findByPath(path: String): IndexedDocument?
    fun removeDocument(documentId: String): Boolean
    fun isExtractionActive(documentId: String): Boolean
}

/**
 * Removes a library file from disk and from the indexes that record it.
 * Every refusal check finishes before the catalog is changed. The catalog is
 * updated before the file is deleted. A catalog that cannot be read blocks
 * the delete so the index does not keep a path to a missing file. A later
 * path lookup can still observe a different object.
 */
object LibraryFileIndex {

    fun catalogFile(libraryDir: File): File =
        File(libraryDir, "04_CATALOG/library_catalog.json")

    fun extractedSidecar(libraryDir: File, file: File): File {
        val extracted = File(File(libraryDir, "documents"), "extracted")
        return File(extracted, "${file.nameWithoutExtension}.extracted.txt")
    }

    fun delete(
        libraryDir: File,
        files: List<File>,
        documentIndex: LibraryDocumentIndex,
    ): String? = DocumentIndexRepository.withExtractionDeletion {
        synchronized(LibraryCatalog.lock) {
            val prepared = prepare(libraryDir, files, documentIndex)
            if (prepared.refusal != null) return@synchronized prepared.refusal
            val catalogError = LibraryCatalog.remove(catalogFile(libraryDir), prepared.keys)
            if (catalogError != null) return@synchronized catalogError
            for (file in prepared.targets) {
                val unlinks = prepared.unlinksByTarget.getValue(file)
                val fileCleanup = unlinkStored(unlinks)
                if (fileCleanup != null) return@synchronized fileCleanup
                val indexed = prepared.indexedByTarget[file]
                if (indexed != null) {
                    val removed = try {
                        documentIndex.removeDocument(indexed.documentId)
                    } catch (e: Exception) {
                        false
                    }
                    if (!removed) {
                        return@synchronized "The document index record could not be removed for ${file.name}."
                    }
                }
            }
            null
        }
    }

    /**
     * Runs the same refusal checks as [delete] and returns the first one.
     * It does not change the catalog or the filesystem. The caller must not
     * hold [LibraryCatalog.lock] or a repository monitor. This method takes
     * the extraction gate and then that lock. The same thread may already
     * hold the gate.
     */
    internal fun deletionRefusal(
        libraryDir: File,
        files: List<File>,
        documentIndex: LibraryDocumentIndex,
    ): String? = DocumentIndexRepository.withExtractionDeletion {
        synchronized(LibraryCatalog.lock) {
            prepare(libraryDir, files, documentIndex).refusal
        }
    }

    private class PlannedUnlink(
        val file: File,
        val failure: String,
        val clear: MarkerDirectoryGuard.Inspection.Clear,
    )

    private class DeletePreparation(
        val targets: List<File>,
        val keys: Set<String>,
        val indexedByTarget: Map<File, IndexedDocument>,
        val unlinksByTarget: Map<File, List<PlannedUnlink>>,
        val refusal: String?,
    )

    /**
     * Inspects the selected files, their sibling partials, and every planned
     * path. The first refusal wins. Nothing in here removes a catalog row or
     * unlinks a file. Callers hold [LibraryCatalog.lock].
     */
    private fun prepare(
        libraryDir: File,
        files: List<File>,
        documentIndex: LibraryDocumentIndex,
    ): DeletePreparation {
        if (files.isEmpty()) {
            return DeletePreparation(emptyList(), emptySet(), emptyMap(), emptyMap(), null)
        }
        val root = libraryDir
        // Inspect every selected path and its sibling partial before returning.
        // The first refusal still wins. A later Java delete is a separate path operation.
        var blocked: String? = null
        for (file in files) {
            val refusal = when (val inspection = MarkerDirectoryGuard.inspect(libraryDir, file)) {
                is MarkerDirectoryGuard.Inspection.Protected -> MarkerDirectoryGuard.PROTECTED_MESSAGE
                is MarkerDirectoryGuard.Inspection.Unresolved -> MarkerDirectoryGuard.UNRESOLVED_MESSAGE
                is MarkerDirectoryGuard.Inspection.Clear -> when {
                    inspection.followedIntermediate -> MarkerDirectoryGuard.UNRESOLVED_MESSAGE
                    inspection.directory -> "Folders stay in the library."
                    else -> {
                        val parent = file.parentFile
                        if (parent == null) {
                            MarkerDirectoryGuard.UNRESOLVED_MESSAGE
                        } else {
                            MarkerDirectoryGuard.refusal(libraryDir, File(parent, file.name + ".partial"))
                        }
                    }
                }
            }
            if (blocked == null) blocked = refusal
        }
        if (blocked != null) {
            return DeletePreparation(emptyList(), emptySet(), emptyMap(), emptyMap(), blocked)
        }
        val targets = ArrayList<File>(files.size)
        val keys = HashSet<String>(files.size)
        val indexedByTarget = LinkedHashMap<File, IndexedDocument>()
        for (file in files) {
            val relativePath = try {
                DocumentIndexRules.normalizeRelativePath(file.relativeTo(root).path)
            } catch (e: Exception) {
                return DeletePreparation(
                    emptyList(),
                    emptySet(),
                    emptyMap(),
                    emptyMap(),
                    "That file is outside the library.",
                )
            }
            if (relativePath == "04_CATALOG/library_catalog.json") {
                return DeletePreparation(
                    emptyList(),
                    emptySet(),
                    emptyMap(),
                    emptyMap(),
                    "That file is outside the library.",
                )
            }
            val indexed = try {
                documentIndex.findByPath(relativePath)
            } catch (e: Exception) {
                return DeletePreparation(
                    emptyList(),
                    emptySet(),
                    emptyMap(),
                    emptyMap(),
                    "The document index could not be read.",
                )
            }
            if (isProtected(file.name) && indexed == null) {
                return DeletePreparation(
                    emptyList(),
                    emptySet(),
                    emptyMap(),
                    emptyMap(),
                    "That file is managed by the library and cannot be deleted directly.",
                )
            }
            targets += file
            keys += LibraryCatalog.pathKey(relativePath)
            indexed?.let { indexedByTarget[file] = it }
        }

        for ((file, document) in indexedByTarget) {
            if (document.extractionStatus == DocumentExtractionStatus.EXTRACTING) {
                return DeletePreparation(
                    emptyList(),
                    emptySet(),
                    emptyMap(),
                    emptyMap(),
                    "Text extraction is still active for ${file.name}. Stop it before deleting the document.",
                )
            }
            val extractionActive = try {
                documentIndex.isExtractionActive(document.documentId)
            } catch (e: Exception) {
                return DeletePreparation(
                    emptyList(),
                    emptySet(),
                    emptyMap(),
                    emptyMap(),
                    "The extraction state could not be checked.",
                )
            }
            if (extractionActive) {
                return DeletePreparation(
                    emptyList(),
                    emptySet(),
                    emptyMap(),
                    emptyMap(),
                    "Text extraction is still active for ${file.name}. Stop it before deleting the document.",
                )
            }
        }

        var plannedBlocked: String? = null
        val unlinksByTarget = LinkedHashMap<File, List<PlannedUnlink>>()
        for (file in targets) {
            val (planned, planningError) = buildPlanned(
                root,
                file,
                indexedByTarget[file],
                deleteDocument = true,
            )
            if (planningError != null) {
                if (plannedBlocked == null) plannedBlocked = planningError
                continue
            }
            val stored = ArrayList<PlannedUnlink>(planned.size)
            var fileRefused = false
            for ((candidate, failure) in planned) {
                val inspection = MarkerDirectoryGuard.inspect(root, candidate)
                val refusal = inspectionRefusal(inspection)
                if (refusal != null) {
                    fileRefused = true
                    if (plannedBlocked == null) plannedBlocked = refusal
                    continue
                }
                if (inspection is MarkerDirectoryGuard.Inspection.Clear) {
                    stored += PlannedUnlink(candidate, failure, inspection)
                } else {
                    fileRefused = true
                    if (plannedBlocked == null) plannedBlocked = MarkerDirectoryGuard.UNRESOLVED_MESSAGE
                }
            }
            if (!fileRefused) unlinksByTarget[file] = stored
        }
        return DeletePreparation(targets, keys, indexedByTarget, unlinksByTarget, plannedBlocked)
    }

    /**
     * Unlinks planned paths from inspections taken before catalog removal.
     * Stops at the first failed delete. Earlier paths in this list may already
     * be gone, and the catalog row may already be removed. Each [File.delete]
     * is still a separate path lookup and can hit a different object.
     */
    private fun unlinkStored(unlinks: List<PlannedUnlink>): String? {
        for (unlink in unlinks) {
            if (unlink.clear.absent) continue
            if (!unlink.file.delete()) return unlink.failure
        }
        return null
    }

    /**
     * Removes an orphaned path row before a new import reserves the same path.
     * Existing files are left untouched. A persisted EXTRACTING row stays until
     * its status changes. An in-memory active extraction is also preserved.
     */
    fun recoverStaleDocument(
        libraryDir: File,
        file: File,
        documentIndex: LibraryDocumentIndex,
    ): String? = DocumentIndexRepository.withExtractionDeletion {
        synchronized(LibraryCatalog.lock) {
            when (val inspection = MarkerDirectoryGuard.inspect(libraryDir, file)) {
                is MarkerDirectoryGuard.Inspection.Protected ->
                    return@synchronized MarkerDirectoryGuard.PROTECTED_MESSAGE
                is MarkerDirectoryGuard.Inspection.Unresolved ->
                    return@synchronized MarkerDirectoryGuard.UNRESOLVED_MESSAGE
                is MarkerDirectoryGuard.Inspection.Clear -> {
                    if (inspection.followedIntermediate) {
                        return@synchronized MarkerDirectoryGuard.UNRESOLVED_MESSAGE
                    }
                    if (!inspection.absent) return@synchronized null
                }
            }
            val root = libraryDir
            val relativePath = try {
                DocumentIndexRules.normalizeRelativePath(file.relativeTo(root).path)
            } catch (e: Exception) {
                return@synchronized "That file is outside the library."
            }
            val indexed = try {
                documentIndex.findByPath(relativePath)
            } catch (e: Exception) {
                return@synchronized "The document index could not be read."
            } ?: return@synchronized null
            if (indexed.extractionStatus == DocumentExtractionStatus.EXTRACTING) {
                return@synchronized "Text extraction is still active for ${file.name}; its stale record was preserved."
            }
            val extractionActive = try {
                documentIndex.isExtractionActive(indexed.documentId)
            } catch (e: Exception) {
                return@synchronized "The extraction state could not be checked."
            }
            if (extractionActive) {
                return@synchronized "Text extraction is still active for ${file.name}; its stale record was preserved."
            }
            val fileCleanup = cleanupFiles(root, file, indexed, deleteDocument = false)
            if (fileCleanup != null) return@synchronized fileCleanup
            val removed = try {
                documentIndex.removeDocument(indexed.documentId)
            } catch (e: Exception) {
                false
            }
            if (!removed) {
                return@synchronized "The stale document-index record could not be removed for ${file.name}."
            }
            null
        }
    }

    private fun cleanupFiles(
        root: File,
        document: File,
        indexed: IndexedDocument?,
        deleteDocument: Boolean = true,
    ): String? {
        val (planned, planningError) = buildPlanned(root, document, indexed, deleteDocument)
        if (planningError != null) return planningError
        return deletePlanned(root, planned)
    }

    private fun buildPlanned(
        root: File,
        document: File,
        indexed: IndexedDocument?,
        deleteDocument: Boolean,
    ): Pair<List<Pair<File, String>>, String?> {
        val planned = ArrayList<Pair<File, String>>()
        if (indexed == null) {
            val legacy = extractedSidecar(root, document)
            if (legacyMayBelongToDocument(root, document, legacy)) {
                planned += legacy to "The legacy extracted text could not be deleted for ${document.name}."
            }
            val parent = document.parentFile
                ?: return emptyList<Pair<File, String>>() to
                    "The partial document could not be deleted for ${document.name}."
            planned += File(parent, "${document.name}.partial") to
                "The partial document could not be deleted for ${document.name}."
            if (deleteDocument) planned += document to "The file could not be deleted."
            return planned to null
        }
        val indexedSidecar = sidecarFile(root, indexed)
            ?: return emptyList<Pair<File, String>>() to
                "The UUID sidecar association is invalid for ${document.name}."
        planned += indexedSidecar to "The extracted text could not be deleted for ${document.name}."
        val indexedPartial = File(indexedSidecar.parentFile, "${indexed.documentId}.txt.partial")
        planned += indexedPartial to "The partial extracted text could not be deleted for ${document.name}."
        val legacy = extractedSidecar(root, document)
        if (legacyMayBelongToDocument(root, document, legacy)) {
            planned += legacy to "The legacy extracted text could not be deleted for ${document.name}."
        }
        val parent = document.parentFile
            ?: return emptyList<Pair<File, String>>() to
                "The partial document could not be deleted for ${document.name}."
        planned += File(parent, "${document.name}.partial") to
            "The partial document could not be deleted for ${document.name}."
        if (deleteDocument) planned += document to "The file could not be deleted."
        return planned to null
    }

    private fun inspectionRefusal(inspection: MarkerDirectoryGuard.Inspection): String? = when (inspection) {
        is MarkerDirectoryGuard.Inspection.Clear ->
            if (inspection.followedIntermediate) MarkerDirectoryGuard.UNRESOLVED_MESSAGE else null
        is MarkerDirectoryGuard.Inspection.Protected -> MarkerDirectoryGuard.PROTECTED_MESSAGE
        is MarkerDirectoryGuard.Inspection.Unresolved -> MarkerDirectoryGuard.UNRESOLVED_MESSAGE
    }

    /**
     * Checks every planned delete before unlinking any of them.
     * Used by stale recovery, which does not remove a catalog row.
     * The check and the later delete are still separate path operations.
     */
    private fun deletePlanned(root: File, planned: List<Pair<File, String>>): String? {
        val inspections = ArrayList<MarkerDirectoryGuard.Inspection>(planned.size)
        for ((file, _) in planned) {
            val inspection = MarkerDirectoryGuard.inspect(root, file)
            val blocked = inspectionRefusal(inspection)
            if (blocked != null) return blocked
            inspections += inspection
        }
        for (index in planned.indices) {
            val (file, failure) = planned[index]
            val clear = inspections[index] as MarkerDirectoryGuard.Inspection.Clear
            if (clear.absent) continue
            // Path-based unlink. It can remove a different object if an intermediate
            // component changes after the inspection above.
            if (!file.delete()) return failure
        }
        return null
    }

    private fun sidecarFile(root: File, indexed: IndexedDocument): File? {
        val id = indexed.documentId
        val uuid = runCatching { UUID.fromString(id).toString() }.getOrNull() ?: return null
        if (!uuid.equals(id, ignoreCase = true) || indexed.sidecarName != "$id.txt") return null
        val directory = File(File(File(root, "documents"), "extracted"), "by-id")
        return File(directory, indexed.sidecarName)
    }

    private fun legacyMayBelongToDocument(root: File, document: File, legacy: File): Boolean {
        if (!legacy.isFile || !LibraryPaths.isInside(root, legacy)) return true
        // Resolve the two known paths once, and only canonicalize candidates
        // whose base name matches: the old walk resolved up to three
        // canonical paths for every file in the library.
        val documentCanonical = runCatching { document.canonicalFile }.getOrNull()
        val legacyCanonical = runCatching { legacy.canonicalFile }.getOrNull()
        return root.walkTopDown().none { candidate ->
            candidate.isFile &&
                !candidate.name.endsWith(".partial") &&
                !candidate.name.endsWith(".extracted.txt") &&
                candidate.nameWithoutExtension == document.nameWithoutExtension &&
                runCatching { candidate.canonicalFile }.getOrNull().let { canonical ->
                    canonical != documentCanonical && canonical != legacyCanonical
                }
        }
    }

    private fun isProtected(name: String): Boolean {
        return name == "library_catalog.json" ||
            name.endsWith(".json.tmp") ||
            name.endsWith(".partial") ||
            name.endsWith(".extracted.txt")
    }
}
