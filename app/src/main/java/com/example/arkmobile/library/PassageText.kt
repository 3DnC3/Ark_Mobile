package com.example.arkmobile.library

import java.io.Reader

/**
 * Splits extracted document text into passages that keep the file name,
 * page, and section. ZIM archives are not a passage source: those stay on
 * libzim's own search.
 *
 * Passages follow paragraph, list, table, and numbered-step boundaries.
 * A new section does not inherit overlap from the previous one.
 */
internal object PassageText {

    const val WINDOW_CHARS = 1800
    const val WINDOW_OVERLAP = 200
    const val MAX_PASSAGES = 8_000
    const val MAX_READ_CHARS = 3_000_000
    const val MIN_WORDS = 300
    const val TARGET_WORDS = 450
    const val MAX_WORDS = 600
    const val OVERLAP_WORDS = 60
    const val INDEX_NOTE_LIMIT = 500
    const val PASSAGE_CAP_NOTE =
        "Indexing stopped at the passage limit before the end of the document."

    private val passageExtensions = setOf(
        "pdf", "txt", "md", "markdown", "mdown", "docx", "epub",
        "html", "htm", "csv", "json", "xml", "yaml", "yml",
    )

    private val labelLine = Regex("""^\[([^\]\r\n]{1,160})]$""")
    private val pageSuffix = Regex("""^(.*) - Page (\d+)$""")
    private val pageOnly = Regex("""^Page (\d+)$""")
    private val inflections = setOf("s", "es", "ed", "ing", "er", "ers")
    private val stepLine = Regex("""^\d{1,4}[.)]\s+\S.*""")
    private val bulletLine = Regex("""^([-*+]|\u2022)\s+\S.*""")
    private val sentenceBoundary = Regex("""(?<=[.!?])\s+""")

    data class Draft(
        val fileName: String,
        val pageNumber: Int?,
        val sectionTitle: String?,
        val text: String,
        val ordinal: Int,
    )

    data class SplitResult(
        val drafts: List<Draft>,
        val complete: Boolean,
        val note: String?,
    )

    /** Documents with extracted text. ZIM, maps, and other packs are excluded. */
    fun isPassageSource(extension: String): Boolean {
        val normalized = extension.lowercase().trimStart('.')
        return normalized != "zim" && normalized in passageExtensions
    }

    /**
     * Reads sidecar text written by [com.example.arkmobile.document.SectionSink].
     * A label line such as `[Roasting - Page 4]` starts a section. A long
     * section is packed by words, and every passage keeps that page and section.
     */
    fun split(fileName: String, extracted: String, maxPassages: Int = MAX_PASSAGES): List<Draft> =
        splitResult(fileName, extracted, maxPassages).drafts

    fun splitResult(fileName: String, extracted: String, maxPassages: Int = MAX_PASSAGES): SplitResult =
        extracted.reader().use { reader -> splitReader(fileName, reader, maxPassages) }

    /**
     * Packs [reader] without holding the whole sidecar in one string.
     * [SplitResult.complete] is false when [maxPassages] is hit before the reader ends.
     */
    fun splitReader(fileName: String, reader: Reader, maxPassages: Int = MAX_PASSAGES): SplitResult {
        val displayName = fileName.substringAfterLast('/').substringAfterLast('\\').ifBlank { fileName }
        val packer = PassagePacker(displayName, maxPassages.coerceAtLeast(1))
        val buffered = reader.buffered()
        val block = ArrayList<String>()
        var skippedBlank = false
        while (!packer.overflowReached) {
            val raw = buffered.readLine() ?: break
            val line = raw.trimEnd()
            val label = labelLine.matchEntire(line.trim())?.groupValues?.get(1)
            if (label != null) {
                if (block.isNotEmpty()) {
                    packer.addBlock(block.toList())
                    block.clear()
                }
                packer.startSection(label)
                skippedBlank = false
                continue
            }
            if (line.isBlank()) {
                if (!skippedBlank && block.isNotEmpty()) {
                    packer.addBlock(block.toList())
                    block.clear()
                }
                skippedBlank = true
                continue
            }
            skippedBlank = false
            block += line
        }
        if (block.isNotEmpty() && !packer.overflowReached) packer.addBlock(block)
        packer.finish()
        return SplitResult(packer.drafts.toList(), packer.complete, packer.note)
    }

    /** Note stored for an incomplete index. A complete index clears the note. */
    fun storedIndexNote(complete: Boolean, note: String?): String? {
        if (complete) return null
        val trimmed = note?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        return trimmed.take(INDEX_NOTE_LIMIT)
    }

    /** Locator shown with a hit: section and page, without repeating the file name. */
    fun locator(sectionTitle: String?, pageNumber: Int?): String {
        val parts = buildList {
            if (!sectionTitle.isNullOrBlank()) add(sectionTitle)
            if (pageNumber != null) add("p. $pageNumber")
        }
        return parts.joinToString(" · ")
    }

    /**
     * FTS5 MATCH expression. A word shorter than 5 characters is quoted
     * exactly, plus its inflections, so "cook" does not match "cookies".
     * A longer word uses a 5-character prefix. Terms are OR-ed.
     * Returns null when there is nothing safe to search.
     */
    fun ftsMatch(terms: List<String>): String? {
        val clauses = terms.mapNotNull { clause(it) }
        if (clauses.isEmpty()) return null
        return clauses.joinToString(" OR ")
    }

    /** True when [term] occurs as its own word, inflection, or 5-character prefix. */
    fun accepts(text: String, term: String): Boolean {
        val clean = term.lowercase().filter { it.isLetterOrDigit() }
        if (clean.isEmpty()) return false
        val prefix = if (clean.length >= 5) clean.take(5) else clean
        return text.lowercase().split(Regex("[^\\p{L}\\p{N}]+")) .any { token ->
            if (token.isEmpty()) return@any false
            if (clean.length >= 5) {
                token.startsWith(prefix)
            } else {
                token == clean || isInflection(clean, token)
            }
        }
    }

    fun likeNeedle(term: String): String {
        val core = term.lowercase().filter { it.isLetterOrDigit() }.let { clean ->
            if (clean.length >= 5) clean.take(5) else clean
        }
        val escaped = core.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
        return "%$escaped%"
    }

    private fun clause(term: String): String? {
        val clean = term.lowercase().filter { it.isLetterOrDigit() }
        if (clean.length < 3) return null
        if (clean.length >= 5) return "\"${clean.take(5)}\"*"
        val forms = listOf(clean) + inflections.map { clean + it }
        return forms.joinToString(" OR ", prefix = "(", postfix = ")") { "\"$it\"" }
    }

    private fun isInflection(term: String, token: String): Boolean {
        if (!token.startsWith(term) || token.length == term.length) return false
        return token.substring(term.length) in inflections
    }

    private fun locate(label: String?): Pair<String?, Int?> {
        if (label.isNullOrBlank()) return null to null
        pageSuffix.matchEntire(label)?.let { match ->
            val title = match.groupValues[1].trim().ifBlank { null }
            return title to match.groupValues[2].toIntOrNull()
        }
        pageOnly.matchEntire(label)?.let { match ->
            return null to match.groupValues[1].toIntOrNull()
        }
        return label.trim() to null
    }

    private fun wordCount(text: String): Int {
        var count = 0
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

    private fun tailWords(text: String, count: Int): String {
        if (count <= 0) return ""
        val words = text.split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.size <= count) return words.joinToString(" ")
        return words.takeLast(count).joinToString(" ")
    }

    private fun isTableLine(line: String): Boolean {
        val trimmed = line.trim()
        return trimmed.count { it == '|' } >= 2 || trimmed.contains('\t')
    }

    private fun isSeparatorLine(line: String): Boolean {
        val core = line.trim().trim('|').trim()
        return core.isNotEmpty() && core.all { it == '-' || it == ':' || it == '|' || it == ' ' || it == '\t' }
    }

    private fun isStepLine(line: String): Boolean = stepLine.matches(line.trim())

    private fun isBulletLine(line: String): Boolean = bulletLine.matches(line.trim())

    private fun sentences(text: String): List<String> {
        val parts = text.split(sentenceBoundary).map { it.trim() }.filter { it.isNotEmpty() }
        return parts.ifEmpty { listOf(text.trim()).filter { it.isNotEmpty() } }
    }

    private class PassagePacker(
        private val fileName: String,
        private val maxPassages: Int,
    ) {
        val drafts = mutableListOf<Draft>()
        var note: String? = null
        private var overflow = false
        private var sectionTitle: String? = null
        private var pageNumber: Int? = null
        private val pending = StringBuilder()
        private var pendingWords = 0
        private var overlap = ""

        val complete: Boolean get() = !overflow
        val overflowReached: Boolean get() = overflow

        fun startSection(label: String?) {
            if (overflow) return
            flush(carryOverlap = false)
            val located = locate(label)
            sectionTitle = located.first
            pageNumber = located.second
            overlap = ""
        }

        fun addBlock(lines: List<String>) {
            if (overflow || lines.isEmpty()) return
            val cleaned = lines.map { it.trim() }.filter { it.isNotEmpty() }
            if (cleaned.isEmpty()) return
            if (cleaned.size >= 2 && cleaned.all { isTableLine(it) }) {
                addTable(cleaned)
                return
            }
            if (cleaned.any { isStepLine(it) }) {
                addSteps(cleaned)
                return
            }
            if (cleaned.all { isBulletLine(it) }) {
                addSequence(groupedItems(cleaned, ::isBulletLine))
                return
            }
            val text = cleaned.joinToString("\n")
            if (wordCount(text) <= MAX_WORDS) addPiece(text) else addSequence(sentences(text))
        }

        fun finish() {
            if (!overflow) flush(carryOverlap = false)
        }

        private fun addTable(lines: List<String>) {
            val whole = lines.joinToString("\n")
            if (wordCount(whole) <= MAX_WORDS) {
                addPiece(whole)
                return
            }
            val headerCount = if (lines.size >= 2 && isSeparatorLine(lines[1])) 2 else 1
            val header = lines.take(headerCount)
            val rows = lines.drop(headerCount)
            if (rows.isEmpty()) {
                addPiece(whole)
                return
            }
            val batch = mutableListOf<String>()
            fun emit() {
                if (batch.isEmpty()) return
                addPiece((header + batch).joinToString("\n"))
                batch.clear()
            }
            for (row in rows) {
                if (overflow) return
                val candidate = wordCount((header + batch + row).joinToString("\n"))
                if (batch.isNotEmpty() && candidate > MAX_WORDS) emit()
                batch += row
            }
            emit()
        }

        private fun addSteps(lines: List<String>) {
            val preface = mutableListOf<String>()
            val steps = mutableListOf<StringBuilder>()
            for (line in lines) {
                if (isStepLine(line)) {
                    steps += StringBuilder(line)
                } else if (steps.isEmpty()) {
                    preface += line
                } else {
                    steps.last().append('\n').append(line)
                }
            }
            if (preface.isNotEmpty()) {
                val text = preface.joinToString("\n")
                if (wordCount(text) <= MAX_WORDS) addPiece(text) else addSequence(sentences(text))
            }
            addSequence(steps.map { it.toString() })
        }

        private fun groupedItems(lines: List<String>, startsItem: (String) -> Boolean): List<String> {
            val items = mutableListOf<StringBuilder>()
            for (line in lines) {
                if (startsItem(line) || items.isEmpty()) {
                    items += StringBuilder(line)
                } else {
                    items.last().append('\n').append(line)
                }
            }
            return items.map { it.toString() }
        }

        private fun addSequence(parts: List<String>) {
            for (part in parts) {
                if (overflow) return
                addPiece(part)
            }
        }

        private fun addPiece(text: String) {
            if (overflow) return
            val clean = text.trim()
            if (clean.isEmpty()) return
            val words = wordCount(clean)
            if (pendingWords > 0 && (pendingWords >= TARGET_WORDS || pendingWords + words > MAX_WORDS)) {
                flush(carryOverlap = true)
            }
            if (overflow || drafts.size >= maxPassages) {
                overflow = true
                note = PASSAGE_CAP_NOTE
                return
            }
            if (pendingWords == 0 && overlap.isNotEmpty()) {
                val overlapWords = wordCount(overlap)
                if (words <= MAX_WORDS && overlapWords + words > MAX_WORDS) overlap = ""
                if (overlap.isNotEmpty()) {
                    pending.append(overlap)
                    pendingWords += wordCount(overlap)
                    overlap = ""
                }
            }
            if (pending.isNotEmpty()) pending.append('\n')
            pending.append(clean)
            pendingWords += words
        }

        private fun flush(carryOverlap: Boolean) {
            val text = pending.toString().trim()
            pending.setLength(0)
            pendingWords = 0
            if (text.isEmpty()) {
                if (!carryOverlap) overlap = ""
                return
            }
            if (drafts.size >= maxPassages) {
                overflow = true
                note = PASSAGE_CAP_NOTE
                return
            }
            drafts += Draft(
                fileName = fileName,
                pageNumber = pageNumber,
                sectionTitle = sectionTitle,
                text = text,
                ordinal = drafts.size,
            )
            overlap = if (carryOverlap) tailWords(text, OVERLAP_WORDS) else ""
        }
    }
}
