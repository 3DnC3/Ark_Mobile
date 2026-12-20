package com.example.arkmobile.library

import java.io.File

/**
 * A Field Manual Vault publication is installed when this app has already
 * saved its EPUB. The list row can decide that from the catalog and the
 * library folder, without opening the publication dropdown.
 */
internal object VaultInstalled {
    fun isInstalled(
        publicationId: String,
        slug: String,
        epubFileName: String = "",
        catalogIds: Set<String>,
        fileNames: Set<String>,
    ): Boolean {
        if (slug.isNotBlank() && slug in catalogIds) return true
        if (publicationId.isNotBlank() && publicationId in catalogIds) return true
        val wanted = buildSet {
            if (epubFileName.isNotBlank()) add(epubFileName.lowercase())
            if (publicationId.isNotBlank()) add("$publicationId.epub".lowercase())
        }
        if (wanted.isEmpty()) return false
        return fileNames.any { it.lowercase() in wanted }
    }

    /** EPUB file names under the documents branch. Partials and extracted sidecars are not included. */
    fun libraryFileNames(libraryDir: File): Set<String> {
        val documents = File(libraryDir, "02_DOCUMENTS")
        if (!documents.isDirectory) return emptySet()
        return documents.walkTopDown()
            .onEnter { directory -> directory.name != "extracted" }
            .filter { file -> file.isFile && file.extension.equals("epub", ignoreCase = true) }
            .map { it.name }
            .toSet()
    }
}
