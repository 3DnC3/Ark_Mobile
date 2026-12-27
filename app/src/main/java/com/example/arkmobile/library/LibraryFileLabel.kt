package com.example.arkmobile.library

import com.example.arkmobile.R
import java.io.File
import java.util.Locale

/**
 * Wording for a file row in My Library and the Settings library list.
 *
 * Files copied in from archives often keep machine names such as
 * `5 AKpan_text_pdfmeta.json`. A row shows a readable title and the kind of
 * file so the reader knows what it is without decoding the name.
 */
object LibraryFileLabel {

    data class Label(
        /** Readable title without the extension. */
        val title: String,
        /** The document a metadata sidecar describes, or null for a document. */
        val metadataSubject: String?,
        /** String resource for the plain-language kind, e.g. "PDF document". */
        val kindRes: Int,
    )

    /** Last-name tokens that mark a generated metadata file. */
    private val metadataTokens = setOf("meta", "metadata", "pdfmeta", "filemeta", "itemmeta")

    /** Extensions that can sit in front of a metadata extension: `book.pdf.json`. */
    private val documentExtensions = setOf(
        "pdf", "epub", "djvu", "txt", "md", "markdown", "doc", "docx",
        "html", "htm", "csv", "xml", "yaml", "yml", "zim", "mbtiles",
    )

    private val metadataExtensions = setOf("json", "xml", "yaml", "yml")

    fun of(file: File): Label {
        val metadata = isMetadataSidecar(file)
        return Label(
            title = readableName(file.nameWithoutExtension),
            metadataSubject = if (metadata) metadataSubject(file) else null,
            kindRes = kindRes(file),
        )
    }

    /**
     * A JSON/XML/YAML file that describes another file instead of carrying
     * content of its own: `meta.json`, `book.pdf.json`,
     * `5 AKpan_text_pdfmeta.json`.
     */
    fun isMetadataSidecar(file: File): Boolean {
        if (file.extension.lowercase(Locale.ROOT) !in metadataExtensions) return false
        val base = file.nameWithoutExtension
        if (base.lowercase(Locale.ROOT) in metadataTokens) return true
        val inner = base.substringAfterLast('.', "")
        if (inner.lowercase(Locale.ROOT) in documentExtensions) return true
        return lastToken(base)?.lowercase(Locale.ROOT) in metadataTokens
    }

    /**
     * The document a metadata sidecar describes, e.g. `5 AKpan text` for
     * `5 AKpan_text_pdfmeta.json`. Null when the name carries no subject.
     */
    fun metadataSubject(file: File): String? {
        var base = file.nameWithoutExtension
        val inner = base.substringAfterLast('.', "")
        if (inner.lowercase(Locale.ROOT) in documentExtensions) base = base.substringBeforeLast('.')
        val tokens = splitTokens(base).toMutableList()
        while (tokens.isNotEmpty() &&
            tokens.last().lowercase(Locale.ROOT) in metadataTokens
        ) {
            tokens.removeAt(tokens.lastIndex)
        }
        return tokens.joinToString(" ").ifBlank { null }
    }

    /** `Where_There_Is_No_Doctor` becomes `Where There Is No Doctor`. */
    fun readableName(raw: String): String =
        splitTokens(raw).joinToString(" ").ifBlank { raw.trim() }

    fun kindRes(file: File): Int {
        if (isMetadataSidecar(file)) return R.string.library_kind_metadata
        return when (file.extension.lowercase(Locale.ROOT)) {
            "pdf" -> R.string.library_kind_pdf
            "epub" -> R.string.library_kind_epub
            "zim" -> R.string.library_kind_zim
            "mbtiles" -> R.string.library_kind_offline_map
            "gpx", "kml" -> R.string.library_kind_gps_map
            "txt" -> R.string.library_kind_text
            "md", "markdown", "mdown" -> R.string.library_kind_markdown
            "csv" -> R.string.library_kind_csv
            "json" -> R.string.library_kind_json
            "xml" -> R.string.library_kind_xml
            "yaml", "yml" -> R.string.library_kind_yaml
            "html", "htm" -> R.string.library_kind_web_page
            "doc", "docx", "odt", "rtf" -> R.string.library_kind_word
            "mobi" -> R.string.library_kind_ebook
            "xls", "xlsx", "ods" -> R.string.library_kind_spreadsheet
            "ppt", "pptx" -> R.string.library_kind_presentation
            "jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif" -> R.string.library_kind_image
            "zip", "7z", "rar", "tar", "gz", "xz" -> R.string.library_kind_archive
            "mp3", "wav", "ogg", "flac", "m4a", "opus" -> R.string.library_kind_audio
            "mp4", "mkv", "webm", "avi", "mov" -> R.string.library_kind_video
            "apk" -> R.string.library_kind_android_package
            else -> R.string.library_kind_file
        }
    }

    private fun lastToken(raw: String): String? = splitTokens(raw).lastOrNull()

    private fun splitTokens(raw: String): List<String> =
        raw.split(Regex("[_\\-\\s]+")).filter { it.isNotBlank() }
}
