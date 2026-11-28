package com.example.arkmobile.document.extractors

import com.example.arkmobile.document.DocumentSection
import java.io.BufferedReader

/**
 * Streams plain text or Markdown into bounded sections.
 * Form-feed characters become page breaks. Markdown ATX headings become section headings.
 */
object TextSectionExtractor {

    const val CHUNK_CHARS = 1_500

    data class Summary(val sectionCount: Int, val wordCount: Long)

    fun extract(
        reader: BufferedReader,
        markdown: Boolean,
        onSection: (DocumentSection) -> Unit,
    ): Summary {
        val chunk = StringBuilder()
        var heading: String? = null
        var pageNumber = 1
        var sawFormFeed = false
        var sectionIndex = 1
        var sectionCount = 0
        var wordCount = 0L

        fun emit(nextPage: Int?) {
            val body = chunk.toString().trim()
            chunk.setLength(0)
            if (body.isEmpty() && heading.isNullOrBlank()) {
                if (nextPage != null) pageNumber = nextPage
                return
            }
            val section = DocumentSection(
                sectionIndex = sectionIndex,
                heading = heading,
                pageNumber = if (sawFormFeed || pageNumber > 1 || nextPage != null) pageNumber else null,
                content = body.ifEmpty { heading.orEmpty() },
            )
            onSection(section)
            sectionIndex += 1
            sectionCount += 1
            wordCount += countWords(section.content)
            if (nextPage != null) pageNumber = nextPage
        }

        var line = reader.readLine()
        while (line != null) {
            val parts = line.split('\u000C')
            for (partIndex in parts.indices) {
                if (partIndex > 0) {
                    sawFormFeed = true
                    emit(pageNumber + 1)
                }
                val part = parts[partIndex]
                val trimmed = part.trim()
                if (markdown && trimmed.startsWith("#")) {
                    emit(null)
                    heading = trimmed.trimStart('#').trim()
                } else if (part.isNotEmpty() || parts.size == 1) {
                    chunk.append(part).append('\n')
                    if (chunk.length >= CHUNK_CHARS) {
                        emit(null)
                    }
                }
            }
            line = reader.readLine()
        }
        emit(null)
        return Summary(sectionCount, wordCount)
    }

    private fun countWords(text: String): Long {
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
}
