package com.example.arkmobile.importing

import com.example.arkmobile.library.LibraryPaths
import java.io.File

/**
 * Where the import button saves a file.
 * An empty category keeps documents in library/documents and maps in library/maps.
 * Automatic category stages in those folders, then the content analyzer files it.
 */
object ImportPlacement {

    fun directory(libraryDir: File, categoryId: String, extension: String): File? {
        val top = LibraryPaths.topFolder(extension) ?: return null
        if (categoryId.isEmpty() || categoryId == LibraryPaths.AUTO_CATEGORY) {
            return when (top) {
                "04_MAPS" -> File(libraryDir, "maps")
                "02_DOCUMENTS" -> File(libraryDir, "documents")
                else -> File(File(libraryDir, top), "09_Other_Interests")
            }
        }
        if (categoryId !in LibraryPaths.categories) return null
        return File(File(libraryDir, top), categoryId)
    }
}
