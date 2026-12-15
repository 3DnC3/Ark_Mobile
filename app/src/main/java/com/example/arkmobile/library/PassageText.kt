package com.example.arkmobile.library

/**
 * Splits extracted document text into passages that keep the file name,
 * page, and section. ZIM archives are not a passage source: those stay on
 * libzim's own search.
 */
internal object PassageText {

    const val WINDOW_CHARS = 1800
    const val WINDOW_OVERLAP = 200
    const val MAX_PASSAGES = 2000
    const val MAX_READ_CHARS = 3_000_000

    private val passageExtensions = setOf(
        "pdf", "txt", "md", "markdown", "mdown", "docx", "epub",
        "html", "htm", "csv", "json", "xml", "yaml", "yml",
    )

    private val labelLine = Regex("""^\[([^\]\r\n]{1,160})]$""")
    private val pageSuffix = Regex("""^(.*) - Page (\d+)$""")
    private val pageOnly = Regex("""^Page (\d+)$""")
    private val inflections = setOf("s", "es", "ed", "ing", "er", "ers")

    data class Draft(
        val fileName: String,
        val pageNumber: Int?,
        val sectionTitle: String?,
        val text: String,
        val ordinal: Int,
    )

    /** Documents with extracted text. ZIM, maps, and other packs are excluded. */
    fun isPassageSource(extension: String): Boolean {
        val normalized = extension.lowercase().trimStart('.')
        return normalized != "zim" && normalized in passageExtensions
    }

    /**
     * Reads sidecar text written by [com.example.arkmobile.document.SectionSink].
     * A label line such as `[Roasting - Page 4]` starts a passage. A long
     * section is windowed, and every window keeps that page and section.
     */
    fun split(fileName: String, extracted: String): List<Draft> {
        val displayName = fileName.substringAfterLast('/').substringAfterLast('\\').ifBlank { fileName }
        val lines = extracted.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        val blocks = mutableListOf<Block>()
        var title: String? = null
        val body = StringBuilder()
        fun push() {
            val text = body.toString().trim()
            body.setLength(0)
            if (text.isNotEmpty()) blocks += Block(title, text)
        }
        for (line in lines) {
            val label = labelLine.matchEntire(line.trim())?.groupValues?.get(1)
            if (label != null) {
                push()
                title = label
            } else {
                if (body.isNotEmpty()) body.append('\n')
                body.append(line)
            }
        }
        push()

        val drafts = mutableListOf<Draft>()
        for (block in blocks) {
            if (drafts.size >= MAX_PASSAGES) break
            val (section, page) = locate(block.title)
            for (window in windows(block.text)) {
                if (drafts.size >= MAX_PASSAGES) break
                drafts += Draft(displayName, page, section, window, drafts.size)
            }
        }
        return drafts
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
        return text.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).any { token ->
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

    private fun windows(text: String): List<String> {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return emptyList()
        if (trimmed.length <= WINDOW_CHARS) return listOf(trimmed)
        val result = mutableListOf<String>()
        var start = 0
        while (start < trimmed.length && result.size < MAX_PASSAGES) {
            val end = minOf(trimmed.length, start + WINDOW_CHARS)
            val window = trimmed.substring(start, end).trim()
            if (window.isNotEmpty()) result += window
            if (end == trimmed.length) break
            start += WINDOW_CHARS - WINDOW_OVERLAP
        }
        return result
    }

    private data class Block(val title: String?, val text: String)
}
