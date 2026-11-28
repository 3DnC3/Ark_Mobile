package com.example.arkmobile.document

import java.io.BufferedWriter
import java.io.Closeable
import java.io.File

/**
 * Writes extracted sections to disk as they are produced and keeps only a short preview in memory.
 * A null [sidecar] keeps every section in memory for callers that already hold a small document.
 */
class SectionSink(
    private val sidecar: File?,
    private val previewLimit: Int = if (sidecar == null) Int.MAX_VALUE else PREVIEW_SECTIONS,
) : Closeable {

    private val preview = mutableListOf<DocumentSection>()
    private val writer: BufferedWriter? = sidecar?.bufferedWriter(Charsets.UTF_8)
    var sectionCount: Int = 0
        private set
    var wordCount: Long = 0
        private set
    var previewTruncated: Boolean = false
        private set

    fun emit(section: DocumentSection) {
        sectionCount += 1
        wordCount += countWords(section.content)
        writer?.apply {
            write(formatSection(section))
            write("\n\n")
        }
        if (preview.size < previewLimit) {
            val stored = if (section.content.length > PREVIEW_CHARS) {
                previewTruncated = true
                section.copy(content = section.content.take(PREVIEW_CHARS) + "\n[preview truncated]")
            } else {
                section
            }
            preview.add(stored)
        } else {
            previewTruncated = true
        }
    }

    fun build(metadata: DocumentMetadata): DocumentContent {
        writer?.flush()
        return DocumentContent(
            metadata = metadata,
            sections = preview.toList(),
            totalWordCount = wordCount,
            sectionCount = sectionCount,
            sidecarPath = sidecar?.absolutePath,
            previewTruncated = previewTruncated,
        )
    }

    override fun close() {
        writer?.close()
    }

    companion object {
        const val PREVIEW_SECTIONS = 6
        const val PREVIEW_CHARS = 4_000

        fun countWords(text: String): Long {
            var count = 0L
            var inWord = false
            for (ch in text) {
                if (ch.isWhitespace()) {
                    inWord = false
                } else if (!inWord) {
                    count += 1
                    inWord = true
                }
            }
            return count
        }

        fun formatSection(section: DocumentSection): String {
            val label = when {
                section.heading != null && section.pageNumber != null ->
                    "[${section.heading} - Page ${section.pageNumber}]"
                section.heading != null -> "[${section.heading}]"
                section.pageNumber != null -> "[Page ${section.pageNumber}]"
                else -> "[Section ${section.sectionIndex}]"
            }
            return label + "\n" + section.content
        }
    }
}
