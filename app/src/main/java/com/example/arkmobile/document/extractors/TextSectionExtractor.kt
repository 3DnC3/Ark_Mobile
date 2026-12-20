package com.example.arkmobile.document.extractors

import com.example.arkmobile.document.DocumentSection
import java.io.BufferedReader

/**
 * Streams plain text or Markdown into sections.
 * Form-feed characters become page breaks. Markdown ATX headings become section headings.
 * Sections break on a heading, a page break, a blank line once the section is large enough,
 * or a line boundary near the word cap. A list or table line is not cut in half.
 */
object TextSectionExtractor {

    private const val MIN_WORDS = 300
    private const val TARGET_WORDS = 450
    private const val MAX_WORDS = 600

    private val listLine = Regex("""^(\d{1,4}[.)]|[-*+]|\u2022)\s+\S.*""")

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
        var tail = Tail.PROSE

        fun emit(nextPage: Int?) {
            val body = chunk.toString().trim()
            chunk.setLength(0)
            tail = Tail.PROSE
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
                } else if (trimmed.isEmpty()) {
                    if (countWords(chunk.toString()) >= TARGET_WORDS) {
                        emit(null)
                    } else if (chunk.isNotEmpty() && !chunk.endsWith("\n\n")) {
                        chunk.append('\n')
                    }
                    tail = Tail.PROSE
                } else if (part.isNotEmpty() || parts.size == 1) {
                    val kind = kindOf(trimmed)
                    val chunkWords = countWords(chunk.toString())
                    val lineWords = countWords(trimmed)
                    val continuing = (kind == Tail.LIST && tail == Tail.LIST) ||
                        (kind == Tail.TABLE && tail == Tail.TABLE) ||
                        (tail == Tail.LIST && (part.startsWith(" ") || part.startsWith("\t")))
                    val overMax = chunkWords >= MIN_WORDS && chunkWords + lineWords > MAX_WORDS
                    val breakList = continuing && chunkWords >= MAX_WORDS
                    if (chunkWords > 0 && ((overMax && !continuing) || breakList)) {
                        emit(null)
                    }
                    chunk.append(part.trimEnd()).append('\n')
                    tail = kind
                }
            }
            line = reader.readLine()
        }
        emit(null)
        return Summary(sectionCount, wordCount)
    }

    private fun kindOf(trimmed: String): Tail {
        if (trimmed.count { it == '|' } >= 2 || trimmed.contains('\t')) return Tail.TABLE
        if (listLine.matches(trimmed)) return Tail.LIST
        return Tail.PROSE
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

    private enum class Tail {
        PROSE,
        LIST,
        TABLE,
    }
}
