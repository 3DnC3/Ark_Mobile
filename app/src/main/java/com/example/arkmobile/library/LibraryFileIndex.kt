package com.example.arkmobile.library

import java.io.File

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

    fun delete(libraryDir: File, files: List<File>): String? = synchronized(LibraryCatalog.lock) {
        if (files.isEmpty()) return@synchronized null
        val root = libraryDir.canonicalFile
        val catalog = catalogFile(root)
        val targets = ArrayList<File>(files.size)
        val keys = HashSet<String>(files.size)
        for (file in files) {
            if (file.isDirectory) return@synchronized "Folders stay in the library."
            val canonical = try {
                file.canonicalFile
            } catch (e: Exception) {
                return@synchronized "That file could not be removed."
            }
            if (!LibraryPaths.isInside(root, canonical) || isProtected(canonical.name)) {
                return@synchronized "That file is outside the library."
            }
            val key = try {
                LibraryCatalog.pathKey(canonical.relativeTo(root).path)
            } catch (e: Exception) {
                return@synchronized "That file is outside the library."
            }
            if (key.isEmpty() || key == "04_CATALOG/library_catalog.json") {
                return@synchronized "That file is outside the library."
            }
            targets += canonical
            keys += key
        }
        val catalogError = LibraryCatalog.remove(catalog, keys)
        if (catalogError != null) return@synchronized catalogError
        for (file in targets) {
            val sidecar = extractedSidecar(root, file)
            if (sidecar.isFile && LibraryPaths.isInside(root, sidecar)) sidecar.delete()
            val partial = File(file.parentFile, "${file.name}.partial")
            if (partial.isFile && LibraryPaths.isInside(root, partial)) partial.delete()
            if (file.exists() && !file.delete()) {
                return@synchronized "The file could not be deleted."
            }
        }
        return@synchronized null
    }

    private fun isProtected(name: String): Boolean {
        return name == "library_catalog.json" ||
            name.endsWith(".json.tmp") ||
            name.endsWith(".partial") ||
            name.endsWith(".extracted.txt")
    }
}
