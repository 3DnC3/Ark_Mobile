package com.example.arkmobile.library

import java.io.File
import java.util.Locale

/**
 * One readable title in My Library. Files that share a name and directory
 * but differ by extension (`manual.pdf`, `manual.epub`, `manual.json`) or
 * describe one document (`AKpan_text.pdf` + `AKpan_text_pdfmeta.json`) are
 * shown together under a single title instead of as separate rows.
 */
data class LibraryFileGroup(
    /** Directory plus normalized name; unique per group. */
    val key: String,
    /** Readable title used for sorting and searching. */
    val title: String,
    /** Members of the group, with the best readable document first. */
    val files: List<File>,
    /** True when every member is a metadata sidecar (no document itself). */
    val metadataOnly: Boolean,
    val sizeBytes: Long,
    val newestModifiedMs: Long,
    val oldestModifiedMs: Long,
) {
    val primary: File get() = files.first()

    /** True when the title stands for more than one saved file. */
    val isBundle: Boolean get() = files.size > 1

    /** Distinct readable kind resources for the files under this title. */
    fun kindResources(): List<Int> = files.map { LibraryFileLabel.kindRes(it) }.distinct()

    companion object {

        /** Extensions ordered by what a reader most likely wants to open. */
        private val openPriority = mapOf(
            "pdf" to 0,
            "epub" to 1,
            "html" to 2,
            "htm" to 2,
            "docx" to 3,
            "doc" to 3,
            "zim" to 4,
            "mbtiles" to 5,
            "gpx" to 5,
            "kml" to 5,
            "csv" to 6,
            "md" to 7,
            "markdown" to 7,
            "mdown" to 7,
            "txt" to 8,
            "json" to 9,
            "xml" to 10,
            "yaml" to 11,
            "yml" to 11,
        )

        private const val METADATA_PRIORITY = 90
        private val separator = Regex("[_\\-\\s]+")

        /** Groups [files] by directory and shared base name, preserving first-seen order. */
        fun group(files: List<File>): List<LibraryFileGroup> {
            return files
                .groupBy { keyFor(it) }
                .map { (key, members) ->
                    val ordered = members.sortedWith(
                        compareBy<File> { openPriority(it) }.thenBy { it.name.lowercase(Locale.ROOT) },
                    )
                    val primary = ordered.first()
                    val metadataOnly = ordered.all { LibraryFileLabel.isMetadataSidecar(it) }
                    val title = if (metadataOnly) {
                        LibraryFileLabel.metadataSubject(primary)
                            ?: LibraryFileLabel.readableName(primary.nameWithoutExtension)
                    } else {
                        LibraryFileLabel.readableName(primary.nameWithoutExtension)
                            .ifBlank { primary.name }
                    }
                    LibraryFileGroup(
                        key = key,
                        title = title,
                        files = ordered,
                        metadataOnly = metadataOnly,
                        sizeBytes = ordered.sumOf { if (it.isFile) it.length() else 0L },
                        newestModifiedMs = ordered.maxOfOrNull { it.lastModified() } ?: 0L,
                        oldestModifiedMs = ordered.minOfOrNull { it.lastModified() } ?: 0L,
                    )
                }
        }

        /**
         * Directory + lowercase stem with separators folded to spaces, so
         * `AKpan_text.pdf`, `AKpan text.epub`, and `AKpan_text_pdfmeta.json`
         * all map to the same key.
         */
        fun keyFor(file: File): String {
            val directory = file.parentFile?.absolutePath.orEmpty().lowercase(Locale.ROOT)
            return "$directory\n${normalizedStem(file)}"
        }

        /** Best readable document first; metadata sidecars come last. */
        fun openPriority(file: File): Int {
            if (LibraryFileLabel.isMetadataSidecar(file)) return METADATA_PRIORITY
            return openPriority[file.extension.lowercase(Locale.ROOT)] ?: 12
        }

        private fun normalizedStem(file: File): String {
            val raw = if (LibraryFileLabel.isMetadataSidecar(file)) {
                LibraryFileLabel.metadataSubject(file) ?: file.nameWithoutExtension
            } else {
                file.nameWithoutExtension
            }
            return raw.split(separator)
                .filter { it.isNotBlank() }
                .joinToString(" ") { it.lowercase(Locale.ROOT) }
        }
    }
}
