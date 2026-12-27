package com.example.arkmobile.document

/**
 * Formats the offline readers can turn into text, and the smaller set shown
 * in My Library. Map, model, and database code does not consult this list.
 */
object DocumentFormats {

    /** Extracted into the document index. YAML stays here so older files still index. */
    val indexedExtensions: Set<String> = setOf(
        "pdf", "docx", "doc", "txt", "rtf", "epub", "html", "htm",
        "md", "markdown", "mdown", "odt", "mobi",
        "xml", "json", "csv", "yaml", "yml",
        "xlsx", "xls", "ods",
        "pptx", "ppt",
    )

    /**
     * Rows in My Library and the Settings library list.
     * ZIP is an import container, not a library row. YAML is still indexed
     * but is not one of the types the library shows.
     */
    val libraryExtensions: Set<String> = indexedExtensions - setOf("yaml", "yml") + "zim"

    fun extensionOf(fileName: String): String {
        val leaf = fileName.substringAfterLast('/').substringAfterLast('\\')
        val dot = leaf.lastIndexOf('.')
        if (dot <= 0 || dot == leaf.lastIndex) return ""
        return leaf.substring(dot + 1).lowercase()
    }

    fun isIndexed(extension: String): Boolean =
        extension.lowercase().trim().trimStart('.') in indexedExtensions

    fun isLibraryVisible(fileName: String): Boolean =
        extensionOf(fileName) in libraryExtensions
}
