package com.example.arkmobile.storage

import com.example.arkmobile.library.LibraryCatalog
import com.example.arkmobile.library.DocumentIndexRules
import com.example.arkmobile.library.LibraryDocumentIndex
import com.example.arkmobile.library.LibraryFileIndex
import com.example.arkmobile.library.LibraryPaths
import java.io.File

/**
 * Delete, move, and rename keep the library catalog in step when the item
 * lives in the app library. The catalog file itself stays put.
 */
object StorageMaintenance {

    const val KEPT_CATALOG = "kept-catalog"

    fun isCatalogFile(libraryDir: File, file: File): Boolean {
        val root = canonical(libraryDir) ?: return false
        val target = canonical(file) ?: return false
        if (target != root && !LibraryPaths.isInside(root, target)) return false
        return target.name == "library_catalog.json" || target.name.endsWith(".json.tmp")
    }

    fun catalogBlocks(libraryDir: File, files: List<File>): String? {
        val root = canonical(libraryDir) ?: return null
        val touches = files.any { file ->
            val target = canonical(file) ?: return@any false
            target == root || LibraryPaths.isInside(root, target)
        }
        if (!touches) return null
        val catalog = LibraryFileIndex.catalogFile(root)
        if (!catalog.isFile) return null
        return try {
            LibraryCatalog.read(catalog)
            null
        } catch (e: Exception) {
            "The library catalog could not be read. Nothing was changed."
        }
    }

    fun deleteEntry(
        libraryDir: File,
        file: File,
        roots: List<File>,
        documentIndex: LibraryDocumentIndex,
    ): String? {
        if (isCatalogFile(libraryDir, file)) return KEPT_CATALOG
        if (file.isDirectory) {
            val children = file.listFiles() ?: return "Could not open ${file.name}."
            var kept = false
            for (child in children) {
                when (val error = deleteEntry(libraryDir, child, roots, documentIndex)) {
                    null -> Unit
                    KEPT_CATALOG -> kept = true
                    else -> return error
                }
            }
            if (kept) return KEPT_CATALOG
        } else if (indexedDocument(libraryDir, file, documentIndex)) {
            return LibraryFileIndex.delete(libraryDir, listOf(file), documentIndex)
        } else if (isManagedExtractionPath(libraryDir, file)) {
            return "Extracted-text sidecars are removed together with their document."
        } else if (indexedLibraryFile(libraryDir, file)) {
            return LibraryFileIndex.delete(libraryDir, listOf(file), documentIndex)
        }
        return StorageBrowser.deleteTree(file, roots)
    }

    fun noteMove(libraryDir: File, from: File, to: File): String? {
        val root = canonical(libraryDir) ?: return null
        val source = canonical(from) ?: return null
        if (source != root && !LibraryPaths.isInside(root, source)) return null
        return LibraryCatalog.rewriteMoved(LibraryFileIndex.catalogFile(root), root, source, to)
    }

    private fun indexedDocument(
        libraryDir: File,
        file: File,
        documentIndex: LibraryDocumentIndex,
    ): Boolean {
        val root = canonical(libraryDir) ?: return false
        val target = canonical(file) ?: return false
        if (!target.isFile || !LibraryPaths.isInside(root, target)) return false
        val relativePath = runCatching {
            DocumentIndexRules.normalizeRelativePath(target.relativeTo(root).path)
        }.getOrNull() ?: return false
        return documentIndex.findByPath(relativePath) != null
    }

    private fun isManagedExtractionPath(libraryDir: File, file: File): Boolean {
        val root = canonical(libraryDir) ?: return false
        val target = canonical(file) ?: return false
        if (!LibraryPaths.isInside(root, target)) return false
        val extractionRoot = canonical(File(root, "documents/extracted")) ?: return false
        return target == extractionRoot || LibraryPaths.isInside(extractionRoot, target)
    }

    private fun indexedLibraryFile(libraryDir: File, file: File): Boolean {
        val root = canonical(libraryDir) ?: return false
        val target = canonical(file) ?: return false
        if (!target.isFile || !LibraryPaths.isInside(root, target)) return false
        val name = target.name
        return name != "library_catalog.json" &&
            !name.endsWith(".json.tmp") &&
            !name.endsWith(".partial") &&
            !name.endsWith(".extracted.txt")
    }

    private fun canonical(file: File): File? = try {
        file.canonicalFile
    } catch (e: Exception) {
        null
    }
}
