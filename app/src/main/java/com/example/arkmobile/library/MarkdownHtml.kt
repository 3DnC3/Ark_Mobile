package com.example.arkmobile.library

/**
 * Small Markdown-subset to HTML converter for the text reader: headings,
 * paragraphs, unordered/ordered lists, fenced code blocks, and inline
 * bold/italic/code/links. Input is always escaped first; links keep their
 * target only for http(s)/file URLs. Deliberately tiny — the reader is a
 * plain offline viewer, not a full CommonMark renderer.
 */
object MarkdownHtml {

    fun convert(markdown: String): String {
        val out = StringBuilder()
        val lines = markdown.lineSequence().toList()
        var index = 0
        var inList: String? = null // "ul" or "ol"
        fun closeList() {
            inList?.let { out.append("</").append(it).append('>') }
            inList = null
        }
        while (index < lines.size) {
            val raw = lines[index]
            val line = raw.trim()
            when {
                line.startsWith("```") -> {
                    closeList()
                    index += 1
                    val code = StringBuilder()
                    while (index < lines.size && !lines[index].trim().startsWith("```")) {
                        code.append(escape(lines[index])).append('\n')
                        index += 1
                    }
                    out.append("<pre>").append(code).append("</pre>")
                    index += 1 // closing fence (or EOF)
                }
                line.isEmpty() -> {
                    closeList()
                    index += 1
                }
                line.startsWith("#") -> {
                    closeList()
                    val level = line.takeWhile { it == '#' }.length.coerceIn(1, 6)
                    val content = line.drop(level).trim()
                    out.append("<h").append(level).append('>')
                        .append(inline(content))
                        .append("</h").append(level).append('>')
                    index += 1
                }
                isUnorderedItem(line) -> {
                    if (inList != "ul") {
                        closeList()
                        out.append("<ul>")
                        inList = "ul"
                    }
                    out.append("<li>").append(inline(itemText(line))).append("</li>")
                    index += 1
                }
                isOrderedItem(line) -> {
                    if (inList != "ol") {
                        closeList()
                        out.append("<ol>")
                        inList = "ol"
                    }
                    out.append("<li>").append(inline(orderedText(line))).append("</li>")
                    index += 1
                }
                line.startsWith(">") -> {
                    closeList()
                    val quote = mutableListOf<String>()
                    while (index < lines.size && lines[index].trim().startsWith(">")) {
                        quote += lines[index].trim().removePrefix(">").trim()
                        index += 1
                    }
                    out.append("<blockquote>").append(inline(quote.joinToString(" "))).append("</blockquote>")
                }
                else -> {
                    closeList()
                    val paragraph = mutableListOf<String>()
                    while (index < lines.size) {
                        val next = lines[index].trim()
                        if (next.isEmpty() || next.startsWith("#") || next.startsWith("```") ||
                            next.startsWith(">") || isUnorderedItem(next) || isOrderedItem(next)
                        ) {
                            break
                        }
                        paragraph += next
                        index += 1
                    }
                    out.append("<p>").append(inline(paragraph.joinToString(" "))).append("</p>")
                }
            }
        }
        closeList()
        return out.toString()
    }

    private fun isUnorderedItem(line: String): Boolean =
        line.startsWith("- ") || line.startsWith("* ") || line.startsWith("+ ")

    private fun itemText(line: String): String =
        line.drop(2).trim()

    private fun isOrderedItem(line: String): Boolean =
        Regex("""^\d+[.)]\s+""").containsMatchIn(line)

    private fun orderedText(line: String): String =
        line.replace(Regex("""^\d+[.)]\s+"""), "").trim()

    fun inline(text: String): String {
        var result = escape(text)
        // Inline code first so its content is not re-processed.
        val codeSnippets = mutableListOf<String>()
        result = Regex("""`([^`]+)`""").replace(result) { match ->
            codeSnippets += "<code>" + match.groupValues[1] + "</code>"
            "\u0000${codeSnippets.lastIndex}\u0000"
        }
        result = Regex("""\[([^\]]+)]\(([^)\s]+)\)""").replace(result) { match ->
            val label = match.groupValues[1]
            val url = match.groupValues[2]
            if (url.startsWith("http://") || url.startsWith("https://") || url.startsWith("file:")) {
                "<a href=\"${url.replace("\"", "%22")}\">$label</a>"
            } else {
                label
            }
        }
        result = Regex("""\*\*([^*]+)\*\*""").replace(result, "<strong>$1</strong>")
        result = Regex("""\*([^*]+)\*""").replace(result, "<em>$1</em>")
        result = Regex("""__([^_]+)__""").replace(result, "<strong>$1</strong>")
        for ((placeholderIndex, snippet) in codeSnippets.withIndex()) {
            result = result.replace("\u0000$placeholderIndex\u0000", snippet)
        }
        return result
    }

    fun escape(text: String): String = text
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
}
