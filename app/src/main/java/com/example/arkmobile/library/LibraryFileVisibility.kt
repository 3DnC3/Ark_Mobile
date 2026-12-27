package com.example.arkmobile.library

import com.example.arkmobile.document.DocumentFormats
import java.io.File
import java.util.Locale

/**
 * Decides which files appear in My Library and the Settings library list.
 * Map downloads, elevation files, model loading, and database opens do not call this.
 * A hidden file stays where it is and remains readable by the code that owns it.
 */
object LibraryFileVisibility {
    private val internalRootDirectories = setOf(
        "databases",
        "cache",
        "caches",
        "index",
        "indexes",
    )

    fun isUserContent(libraryDir: File, file: File): Boolean {
        if (!file.isFile) return false
        if (file.name.endsWith(".partial", ignoreCase = true) ||
            file.name.endsWith(".json.tmp", ignoreCase = true)
        ) return false

        val root = runCatching { libraryDir.canonicalFile }.getOrNull() ?: return false
        val canonical = runCatching { file.canonicalFile }.getOrNull() ?: return false
        if (!isInside(root, canonical)) return false

        val relative = canonical.relativeTo(root).path
            .replace(File.separatorChar, '/')
            .split('/')
            .filter(String::isNotBlank)
            .map { it.lowercase(Locale.ROOT) }
        if (relative.isEmpty()) return false

        if (relative.first() in internalRootDirectories) return false
        if (relative.size >= 2 &&
            relative[0] == "documents" &&
            relative[1] == "extracted"
        ) return false
        if (relative.last() == "library_catalog.json") return false
        if (relative.last() == "wikipedia_downloads.json") return false
        val name = relative.last()
        if (name.startsWith("document_index.db") || name.startsWith("map_memory.db")) return false
        if (name.matches(Regex(".*\\.db-(journal|wal|shm)$"))) return false
        return DocumentFormats.isLibraryVisible(canonical.name)
    }

    private fun isInside(root: File, file: File): Boolean {
        return file.path.startsWith(root.path + File.separator) && file != root
    }
}
