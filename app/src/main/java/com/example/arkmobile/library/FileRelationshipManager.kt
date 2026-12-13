package com.example.arkmobile.library

import java.io.File
import java.util.Locale

/** How a physical file relates to the library's user-facing documents. */
enum class FileRelationship {
    /** A standalone user document/archive/map shown in the File Library. */
    PRIMARY_DOCUMENT,

    /** Checksum/signature sidecar belonging to a primary file. */
    SUPPORTING_ATTACHMENT,

    /** Generated extracted text derived from a primary document. */
    GENERATED_DERIVATIVE,

    /** App-owned index/database file (never user content). */
    INTERNAL_INDEX,

    /** Partial/temporary download or extraction output. */
    TEMPORARY,

    /** Thumbnail/cache imagery. */
    THUMBNAIL,

    /** Application system file (catalogs, journals, manifests). */
    SYSTEM,
}

/**
 * Classifies files inside the library directory by relationship.
 * User visibility still comes from [LibraryFileVisibility] (the listing
 * filter); this adds the semantic role used by ingestion scans so
 * supporting/internal files are never treated as new user documents.
 * Classification never deletes anything — supporting files stay available
 * to the components that need them.
 */
object FileRelationshipManager {

    fun classify(libraryDir: File, file: File): FileRelationship {
        val name = file.name.lowercase(Locale.ROOT)
        if (name.endsWith(".partial") || name.endsWith(".tmp") ||
            name.endsWith(".download") || name.endsWith(".part")
        ) {
            return FileRelationship.TEMPORARY
        }
        val relative = relativeSegments(libraryDir, file)
        if (relative.firstOrNull() == "documents" && relative.getOrNull(1) == "extracted") {
            return FileRelationship.GENERATED_DERIVATIVE
        }
        if (relative.firstOrNull() in INTERNAL_ROOTS) return FileRelationship.INTERNAL_INDEX
        if (name == "library_catalog.json" || name == "wikipedia_downloads.json" ||
            name.startsWith("document_index") || name.startsWith("map_memory") ||
            name.endsWith(".db-journal") || name.endsWith(".db-wal") || name.endsWith(".db-shm")
        ) {
            return FileRelationship.SYSTEM
        }
        if (name.endsWith(".db") || name.endsWith(".sqlite")) {
            return FileRelationship.INTERNAL_INDEX
        }
        if (name.endsWith(".sha256") || name.endsWith(".md5") || name.endsWith(".sig") ||
            name.endsWith(".sfv")
        ) {
            return FileRelationship.SUPPORTING_ATTACHMENT
        }
        if ("thumb" in relative || "cache" in relative || "caches" in relative) {
            return FileRelationship.THUMBNAIL
        }
        return FileRelationship.PRIMARY_DOCUMENT
    }

    fun isPrimary(libraryDir: File, file: File): Boolean =
        classify(libraryDir, file) == FileRelationship.PRIMARY_DOCUMENT &&
            LibraryFileVisibility.isUserContent(libraryDir, file)

    private val INTERNAL_ROOTS = setOf("databases", "cache", "caches", "index", "indexes")

    private fun relativeSegments(libraryDir: File, file: File): List<String> {
        val root = runCatching { libraryDir.canonicalFile }.getOrNull() ?: return emptyList()
        val canonical = runCatching { file.canonicalFile }.getOrNull() ?: return emptyList()
        if (!canonical.path.startsWith(root.path + File.separator)) return emptyList()
        return canonical.relativeTo(root).path
            .replace(File.separatorChar, '/')
            .split('/')
            .filter { it.isNotBlank() }
            .map { it.lowercase(Locale.ROOT) }
    }
}
