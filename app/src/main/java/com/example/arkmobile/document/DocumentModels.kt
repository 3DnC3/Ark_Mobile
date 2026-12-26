package com.example.arkmobile.document

import android.net.Uri

/**
 * Supported file types for offline document ingestion.
 */
enum class FileType(
    val extension: String,
    val mimeType: String,
    val displayName: String,
) {
    TXT("txt", "text/plain", "Text Document"),
    MARKDOWN("md", "text/markdown", "Markdown Document"),
    PDF("pdf", "application/pdf", "PDF Document"),
    DOCX("docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "Word Document (DOCX)"),
    DOC("doc", "application/msword", "Legacy Word Document (DOC)"),
    HTML("html", "text/html", "HTML Document"),
    EPUB("epub", "application/epub+zip", "EPUB eBook"),
    JSON("json", "application/json", "JSON Document"),
    YAML("yaml", "text/yaml", "YAML Document"),
    RTF("rtf", "application/rtf", "Rich Text Format"),
    CSV("csv", "text/csv", "Comma Separated Values"),
    XML("xml", "text/xml", "XML Document"),
    ODT("odt", "application/vnd.oasis.opendocument.text", "OpenDocument Text"),
    MOBI("mobi", "application/x-mobipocket-ebook", "MOBI eBook"),
    PPTX("pptx", "application/vnd.openxmlformats-officedocument.presentationml.presentation", "PowerPoint Presentation"),
    PPT("ppt", "application/vnd.ms-powerpoint", "PowerPoint Presentation (PPT)"),
    XLSX("xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "Excel Spreadsheet"),
    XLS("xls", "application/vnd.ms-excel", "Excel Spreadsheet (XLS)"),
    ODS("ods", "application/vnd.oasis.opendocument.spreadsheet", "OpenDocument Spreadsheet"),
    IMAGE("img", "image/*", "Image (OCR Required)"),
    ZIM("zim", "application/x-zim", "ZIM Offline Knowledge Archive"),
    UNKNOWN("", "application/octet-stream", "Unknown File Type");

    companion object {
        fun fromExtension(ext: String): FileType {
            val normalized = ext.lowercase().trimStart('.')
            return values().firstOrNull {
                it.extension.equals(normalized, ignoreCase = true) ||
                (it == MARKDOWN && (normalized == "markdown" || normalized == "mdown")) ||
                (it == YAML && normalized == "yml") ||
                (it == HTML && normalized == "htm")
            } ?: UNKNOWN
        }
    }
}

/**
 * Metadata associated with an ingested or queried document.
 */
data class DocumentMetadata(
    val title: String,
    val fileName: String,
    val fileType: FileType,
    val fileSizeBytes: Long,
    val uri: Uri,
    val lastModifiedMs: Long = System.currentTimeMillis(),
    val customAttributes: Map<String, String> = emptyMap(),
)

/**
 * A logical section or page within a document.
 */
data class DocumentSection(
    val sectionIndex: Int,
    val heading: String? = null,
    val pageNumber: Int? = null,
    val content: String,
)

/**
 * Extracted representation of a document.
 */
data class DocumentContent(
    val metadata: DocumentMetadata,
    val sections: List<DocumentSection>,
    val totalWordCount: Long = sections.sumOf { SectionSink.countWords(it.content) },
    val sectionCount: Int = sections.size,
    val sidecarPath: String? = null,
    val previewTruncated: Boolean = false,
) {
    val fullText: String
        get() = sections.joinToString("\n\n") { section ->
            val prefix = when {
                section.heading != null && section.pageNumber != null -> "[${section.heading} - Page ${section.pageNumber}]\n"
                section.heading != null -> "[${section.heading}]\n"
                section.pageNumber != null -> "[Page ${section.pageNumber}]\n"
                else -> ""
            }
            prefix + section.content
        }
}

/**
 * Custom exception for extraction errors.
 */
class ExtractionException(
    message: String,
    val fileType: FileType,
    cause: Throwable? = null,
) : Exception(message, cause)
