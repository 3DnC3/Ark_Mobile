package com.example.arkmobile.pack

import com.example.arkmobile.document.extractors.PdfTextQualityValidator
import com.example.arkmobile.library.PassageText

/**
 * Decides whether extracted text can be stored as pack chunks.
 * A file name, a scanned page, or garbled text is not a successful index.
 * Tables stay one cell per chunk when the text still shows a grid.
 */
object PackIndexPlan {
    data class Chunk(
        val pageNumber: Int?,
        val sectionTitle: String,
        val body: String,
        val ordinal: Int,
        val kind: String,
    )

    data class Plan(
        val usable: Boolean,
        val score: Int,
        val message: String,
        val chunks: List<Chunk>,
    )

    fun plan(fileName: String, extracted: String): Plan {
        val assessment = PdfTextQualityValidator.assess(extracted)
        if (assessment.isUnreadable) {
            return Plan(false, 0, GARBLED, emptyList())
        }
        val bodyTokens = contentTokens(extracted)
        val nameTokens = PackQuery.tokens(fileName).toSet()
        if (bodyTokens.isEmpty() || bodyTokens.all { it in nameTokens }) {
            val message = if (extracted.contains(NO_TEXT)) SCANNED else FILENAME_ONLY
            return Plan(false, 0, message, emptyList())
        }

        val drafts = PassageText.split(fileName, extracted)
        val chunks = mutableListOf<Chunk>()
        for (draft in drafts) {
            val pieces = pieces(draft.text)
            for (piece in pieces) {
                if (chunks.size >= PassageText.MAX_PASSAGES) break
                val tokens = contentTokens(piece.body)
                if (tokens.isEmpty() || tokens.all { it in nameTokens }) continue
                val section = listOf(draft.sectionTitle, piece.column)
                    .filter { !it.isNullOrBlank() }
                    .joinToString(" / ")
                chunks += Chunk(
                    pageNumber = draft.pageNumber,
                    sectionTitle = section,
                    body = piece.body,
                    ordinal = chunks.size,
                    kind = piece.kind,
                )
            }
        }
        if (chunks.isEmpty()) {
            val message = if (extracted.contains(NO_TEXT)) SCANNED else FILENAME_ONLY
            return Plan(false, 0, message, emptyList())
        }

        val pageCount = drafts.map { it.pageNumber }.distinct().count { it != null }.coerceAtLeast(1)
        val sparsePages = drafts
            .groupBy { it.pageNumber }
            .count { (_, pageDrafts) -> contentTokens(pageDrafts.joinToString(" ") { it.text }).size < SPARSE_WORDS }
        var score = 100
        val warnings = mutableListOf<String>()
        if (sparsePages in 1 until pageCount) {
            score -= 30
            warnings += "$sparsePages page has very little extracted text.".let { text ->
                if (sparsePages == 1) text else text.replace("page has", "pages have")
            }
        }
        val lines = extracted.replace("\r\n", "\n").lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("[") }
            .toList()
        val average = if (lines.isEmpty()) 0.0 else lines.sumOf { it.length }.toDouble() / lines.size
        if (average > LONG_LINE) {
            score -= 25
            warnings += "The average line is unusually long."
        }
        if (lines.size >= 8 && average < SHORT_LINE) {
            score -= 25
            warnings += "The average line is unusually short."
        }
        val nonWhitespace = assessment.nonWhitespaceCharacterCount.coerceAtLeast(1L)
        val nonAscii = nonAsciiCount(extracted)
        if (nonAscii.toDouble() / nonWhitespace > NON_ASCII_WARN) {
            score -= 15
            warnings += "A large share of the characters are not ASCII."
        }
        if (sparsePages == pageCount && extracted.contains(NO_TEXT)) {
            return Plan(false, 0, SCANNED, emptyList())
        }
        return Plan(
            usable = true,
            score = score.coerceIn(0, 100),
            message = warnings.joinToString(" "),
            chunks = chunks,
        )
    }

    private data class Piece(val body: String, val column: String?, val kind: String)

    private fun pieces(text: String): List<Piece> {
        val lines = text.replace("\r\n", "\n").split('\n')
        val pieces = mutableListOf<Piece>()
        val prose = StringBuilder()
        fun flushProse() {
            val body = prose.toString().trim()
            prose.setLength(0)
            if (body.isNotEmpty()) pieces += Piece(body, null, "passage")
        }
        var index = 0
        while (index < lines.size) {
            if (isGridLine(lines[index]) && index + 1 < lines.size && isGridLine(lines[index + 1])) {
                flushProse()
                val grid = mutableListOf<String>()
                while (index < lines.size && (isGridLine(lines[index]) || lines[index].isBlank())) {
                    if (lines[index].isNotBlank()) grid += lines[index]
                    index += 1
                }
                pieces += tableCells(grid)
            } else {
                if (prose.isNotEmpty()) prose.append('\n')
                prose.append(lines[index])
                index += 1
            }
        }
        flushProse()
        return pieces
    }

    private fun isGridLine(line: String): Boolean {
        val trimmed = line.trim()
        return trimmed.count { it == '|' } >= 2 || trimmed.count { it == '\t' } >= 1
    }

    private fun tableCells(lines: List<String>): List<Piece> {
        fun cells(line: String): List<String> {
            val trimmed = line.trim()
            val raw = when {
                trimmed.contains('|') -> trimmed.trim('|').split('|')
                else -> trimmed.split('\t')
            }
            return raw.map { it.trim() }
        }
        val rows = lines.map { cells(it) }.filter { row ->
            row.isNotEmpty() && row.any { cell -> cell.any { it.isLetterOrDigit() } }
        }
        if (rows.size < 2) {
            return listOf(Piece(lines.joinToString("\n").trim(), null, "passage"))
        }
        val header = rows.first()
        val cells = mutableListOf<Piece>()
        for (row in rows.drop(1)) {
            for (column in row.indices) {
                val value = row[column]
                if (value.isBlank() || value.all { it == '-' || it == ':' || it.isWhitespace() }) continue
                val name = header.getOrElse(column) { "column ${column + 1}" }
                if (name.isBlank() || name.all { it == '-' || it == ':' || it.isWhitespace() }) continue
                cells += Piece(value, name, "table_cell")
            }
        }
        return cells.ifEmpty { listOf(Piece(lines.joinToString("\n").trim(), null, "passage")) }
    }

    private fun contentTokens(text: String): List<String> =
        PackQuery.tokens(text).filter { it !in MARKER_WORDS }

    private fun nonAsciiCount(text: String): Int {
        var count = 0
        var offset = 0
        while (offset < text.length) {
            val code = text.codePointAt(offset)
            offset += Character.charCount(code)
            if (!Character.isWhitespace(code) && code > 127) count += 1
        }
        return count
    }

    private const val NO_TEXT = "no extractable text"
    private const val SPARSE_WORDS = 5
    private const val LONG_LINE = 400.0
    private const val SHORT_LINE = 4.0
    private const val NON_ASCII_WARN = 0.35

    const val GARBLED = "Not added to manual search. The extracted text is garbled."
    const val SCANNED = "Not added to manual search. This file looks scanned or has no extractable text."
    const val FILENAME_ONLY = "Not added to manual search. Only the file name was available."

    private val MARKER_WORDS = setOf(
        "page", "no", "extractable", "text", "ocr", "may", "be", "required",
    )
}
