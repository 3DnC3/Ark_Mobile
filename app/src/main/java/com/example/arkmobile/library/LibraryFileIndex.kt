package com.example.arkmobile.library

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
 * The catalog is updated before the file is deleted. A catalog that cannot be
 * read blocks the delete so the index does not keep a path to a missing file.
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
    ): String? = synchronized(LibraryCatalog.lock) {
        if (files.isEmpty()) return@synchronized null
        val root = libraryDir.canonicalFile
        val catalog = catalogFile(root)
        val targets = ArrayList<File>(files.size)
        val keys = HashSet<String>(files.size)
        val indexedByTarget = LinkedHashMap<File, IndexedDocument>()
        for (file in files) {
            if (file.isDirectory) return@synchronized "Folders stay in the library."
            val canonical = try {
                file.canonicalFile
            } catch (e: Exception) {
                return@synchronized "That file could not be removed."
            }
            if (!LibraryPaths.isInside(root, canonical)) {
                return@synchronized "That file is outside the library."
            }
            val relativePath = try {
                DocumentIndexRules.normalizeRelativePath(canonical.relativeTo(root).path)
            } catch (e: Exception) {
                return@synchronized "That file is outside the library."
            }
            if (relativePath == "04_CATALOG/library_catalog.json") {
                return@synchronized "That file is outside the library."
            }
            val indexed = try {
                documentIndex.findByPath(relativePath)
            } catch (e: Exception) {
                return@synchronized "The document index could not be read."
            }
            if (isProtected(canonical.name) && indexed == null) {
                return@synchronized "That file is managed by the library and cannot be deleted directly."
            }
            targets += canonical
            keys += LibraryCatalog.pathKey(relativePath)
            indexed?.let { indexedByTarget[canonical] = it }
        }

        for ((file, document) in indexedByTarget) {
            val extractionActive = try {
                documentIndex.isExtractionActive(document.documentId)
            } catch (e: Exception) {
                return@synchronized "The extraction state could not be checked."
            }
            if (document.extractionStatus == DocumentExtractionStatus.EXTRACTING && extractionActive) {
                return@synchronized "Text extraction is still active for ${file.name}. Stop it before deleting the document."
            }
        }

        val catalogError = LibraryCatalog.remove(catalog, keys)
        if (catalogError != null) return@synchronized catalogError

        for (file in targets) {
            val indexed = indexedByTarget[file]
            val fileCleanup = cleanupFiles(root, file, indexed)
            if (fileCleanup != null) return@synchronized fileCleanup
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
        return@synchronized null
    }

    /**
     * Removes an orphaned path row before a new import reserves the same path.
     * Existing files and in-process active extraction records are left untouched.
     */
    fun recoverStaleDocument(
        libraryDir: File,
        file: File,
        documentIndex: LibraryDocumentIndex,
    ): String? = synchronized(LibraryCatalog.lock) {
        val root = libraryDir.canonicalFile
        val canonical = try {
            file.canonicalFile
        } catch (e: Exception) {
            return@synchronized "That file could not be checked for stale index data."
        }
        if (!LibraryPaths.isInside(root, canonical)) {
            return@synchronized "That file is outside the library."
        }
        if (canonical.exists()) return@synchronized null

        val relativePath = try {
            DocumentIndexRules.normalizeRelativePath(canonical.relativeTo(root).path)
        } catch (e: Exception) {
            return@synchronized "That file is outside the library."
        }
        val indexed = try {
            documentIndex.findByPath(relativePath)
        } catch (e: Exception) {
            return@synchronized "The document index could not be read."
        } ?: return@synchronized null
        val extractionActive = try {
            documentIndex.isExtractionActive(indexed.documentId)
        } catch (e: Exception) {
            return@synchronized "The extraction state could not be checked."
        }
        if (extractionActive) {
            return@synchronized "Text extraction is still active for ${canonical.name}; its stale record was preserved."
        }
        val fileCleanup = cleanupFiles(root, canonical, indexed, deleteDocument = false)
        if (fileCleanup != null) return@synchronized fileCleanup
        val removed = try {
            documentIndex.removeDocument(indexed.documentId)
        } catch (e: Exception) {
            false
        }
        if (!removed) {
            return@synchronized "The stale document-index record could not be removed for ${canonical.name}."
        }
        null
    }

    private fun cleanupFiles(
        root: File,
        document: File,
        indexed: IndexedDocument?,
        deleteDocument: Boolean = true,
    ): String? {
        if (indexed == null) return cleanupUnindexedFiles(root, document, deleteDocument)
        val indexedSidecar = sidecarFile(root, indexed)
            ?: return "The UUID sidecar association is invalid for ${document.name}."

        if (!deleteIfPresent(indexedSidecar)) {
            return "The extracted text could not be deleted for ${document.name}."
        }
        val indexedPartial = File(indexedSidecar.parentFile, "${indexed.documentId}.txt.partial")
        if (!deleteIfPresent(indexedPartial)) {
            return "The partial extracted text could not be deleted for ${document.name}."
        }
        val legacy = extractedSidecar(root, document)
        if (legacyMayBelongToDocument(root, document, legacy) && !deleteIfPresent(legacy)) {
            return "The legacy extracted text could not be deleted for ${document.name}."
        }
        val copyPartial = File(document.parentFile, "${document.name}.partial")
        if (!deleteIfPresent(copyPartial)) {
            return "The partial document could not be deleted for ${document.name}."
        }
        if (deleteDocument && !deleteIfPresent(document)) {
            return "The file could not be deleted."
        }
        return null
    }

    private fun cleanupUnindexedFiles(root: File, document: File, deleteDocument: Boolean): String? {
        val legacy = extractedSidecar(root, document)
        if (legacyMayBelongToDocument(root, document, legacy) && !deleteIfPresent(legacy)) {
            return "The legacy extracted text could not be deleted for ${document.name}."
        }
        val copyPartial = File(document.parentFile, "${document.name}.partial")
        if (!deleteIfPresent(copyPartial)) {
            return "The partial document could not be deleted for ${document.name}."
        }
        if (deleteDocument && !deleteIfPresent(document)) {
            return "The file could not be deleted."
        }
        return null
    }

    private fun sidecarFile(root: File, indexed: IndexedDocument): File? {
        val id = indexed.documentId
        val uuid = runCatching { UUID.fromString(id).toString() }.getOrNull() ?: return null
        if (!uuid.equals(id, ignoreCase = true) || indexed.sidecarName != "$id.txt") return null
        val directory = File(root, "documents/extracted/by-id").canonicalFile
        val sidecar = File(directory, indexed.sidecarName).canonicalFile
        if (sidecar.parentFile != directory || !LibraryPaths.isInside(root, sidecar)) return null
        return sidecar
    }

    private fun legacyMayBelongToDocument(root: File, document: File, legacy: File): Boolean {
        if (!legacy.isFile || !LibraryPaths.isInside(root, legacy)) return true
        return root.walkTopDown().none { candidate ->
            candidate.isFile &&
                runCatching { candidate.canonicalFile }.getOrNull() !=
                    runCatching { document.canonicalFile }.getOrNull() &&
                runCatching { candidate.canonicalFile }.getOrNull() !=
                    runCatching { legacy.canonicalFile }.getOrNull() &&
                !candidate.name.endsWith(".partial") &&
                !candidate.name.endsWith(".extracted.txt") &&
                candidate.nameWithoutExtension == document.nameWithoutExtension
        }
    }

    private fun deleteIfPresent(file: File): Boolean {
        if (!file.exists()) return true
        if (!file.isFile) return false
        return file.delete() || !file.exists()
    }

    private fun isProtected(name: String): Boolean {
        return name == "library_catalog.json" ||
            name.endsWith(".json.tmp") ||
            name.endsWith(".partial") ||
            name.endsWith(".extracted.txt")
    }
}
