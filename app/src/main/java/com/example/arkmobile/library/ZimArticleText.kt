package com.example.arkmobile.library

import java.nio.charset.Charset

/**
 * Turns one article into the labelled text [PassageText] already packs.
 * Headings, lists, tables, and ordinary links stay. Scripts, styles, and
 * Wikipedia chrome do not. This does not replace [ZimText], which still
 * flattens reader excerpts.
 */
internal object ZimArticleText {

    data class Rendered(
        val title: String?,
        val language: String?,
        val text: String,
    )

    fun render(mime: String, bytes: ByteArray, archiveLanguage: String? = null): Rendered {
        val language = cleanLanguage(archiveLanguage)
        if (bytes.isEmpty()) return Rendered(null, language, "")
        val raw = decode(mime, bytes)
        val kind = mime.lowercase()
        return when {
            "html" in kind || "xhtml" in kind -> renderHtml(raw, language)
            "markdown" in kind -> renderPlain(raw, language, markdown = true)
            else -> renderPlain(raw, language, markdown = false)
        }
    }

    fun cleanLanguage(value: String?): String? {
        val trimmed = value?.trim()?.trim('"', '\'')?.trim().orEmpty()
        if (trimmed.isEmpty() || trimmed.length > 32) return null
        if (trimmed.any { it == '\u0000' || it.isWhitespace() }) return null
        return trimmed
    }

    private fun renderPlain(raw: String, language: String?, markdown: Boolean): Rendered {
        if (!markdown) return Rendered(null, language, raw.replace("\r\n", "\n").trim())
        val lines = raw.replace("\r\n", "\n").lines().map { line ->
            val mark = Regex("^#{1,6}\\s+(.+)$").find(line.trim())
            if (mark != null) "[${mark.groupValues[1].trim().take(160)}]" else line
        }
        return Rendered(null, language, lines.joinToString("\n").trim())
    }

    private fun renderHtml(html: String, archiveLanguage: String?): Rendered {
        val lines = StringBuilder()
        val stack = ArrayDeque<Frame>()
        stack.add(Frame(Kind.ROOT, null))
        var language = archiveLanguage
        var title: String? = null
        var skipDepth = 0
        var skipName = ""
        var index = 0
        while (index < html.length) {
            if (html.startsWith("<!--", index)) {
                val end = html.indexOf("-->", index + 4)
                index = if (end < 0) html.length else end + 3
                continue
            }
            if (html[index] != '<') {
                val next = html.indexOf('<', index).let { if (it < 0) html.length else it }
                if (skipDepth == 0) appendText(stack.last().text, html.substring(index, next))
                index = next
                continue
            }
            val tag = readTag(html, index)
            if (tag == null) {
                if (skipDepth == 0) stack.last().text.append(html[index])
                index += 1
                continue
            }
            index = tag.end
            if (skipDepth > 0) {
                if (!tag.closing && tag.name == skipName && !tag.selfClosing) skipDepth += 1
                else if (tag.closing && tag.name == skipName) {
                    skipDepth -= 1
                    if (skipDepth == 0) skipName = ""
                }
                continue
            }
            if (tag.closing) {
                close(tag.name, stack, lines) { value -> if (title.isNullOrBlank()) title = value }
                continue
            }
            if (tag.name == "html") {
                language = cleanLanguage(attr(tag.attrs, "lang")) ?: language
            }
            if (isBlocked(tag.name) || isChrome(tag.attrs)) {
                if (!tag.selfClosing) {
                    skipDepth = 1
                    skipName = tag.name
                }
                continue
            }
            open(tag, stack, lines)
        }
        while (stack.size > 1) finish(stack.removeLast(), stack.last(), lines) { value ->
            if (title.isNullOrBlank()) title = value
        }
        finish(stack.last(), stack.last(), lines) { }
        return Rendered(title?.take(ZimArticlePlan.TITLE_LIMIT), language, lines.toString().trim())
    }

    private fun open(tag: Tag, stack: ArrayDeque<Frame>, lines: StringBuilder) {
        val kind = kindOf(tag.name)
        if (kind == Kind.HEADING || kind == Kind.PARAGRAPH || kind == Kind.BLOCK || kind == Kind.ITEM) {
            if (stack.last().kind == Kind.PARAGRAPH) {
                close("p", stack, lines) { }
            }
        }
        when (kind) {
            Kind.HEADING, Kind.ITEM, Kind.ROW, Kind.CELL, Kind.ANCHOR, Kind.PARAGRAPH, Kind.BLOCK, Kind.TITLE ->
                stack.add(Frame(kind, if (kind == Kind.ANCHOR) attr(tag.attrs, "href") else null))
            Kind.BREAK -> stack.last().text.append('\n')
            else -> Unit
        }
    }

    private fun close(
        name: String,
        stack: ArrayDeque<Frame>,
        lines: StringBuilder,
        titleOut: (String) -> Unit,
    ) {
        val kind = kindOf(name)
        if (kind == null || kind == Kind.BREAK || kind == Kind.ROOT) return
        var found = -1
        for (cursor in stack.indices.reversed()) {
            if (stack[cursor].kind == kind) {
                found = cursor
                break
            }
            if (stack[cursor].kind == Kind.ROOT) break
        }
        if (found <= 0) return
        while (stack.lastIndex > found) {
            finish(stack.removeLast(), stack.last(), lines, titleOut)
        }
        finish(stack.removeLast(), stack.last(), lines, titleOut)
    }

    private fun finish(
        frame: Frame,
        parent: Frame,
        lines: StringBuilder,
        titleOut: (String) -> Unit,
    ) {
        val value = collapse(frame.text.toString())
        when (frame.kind) {
            Kind.TITLE -> if (value.isNotEmpty()) titleOut(value.take(ZimArticlePlan.TITLE_LIMIT))
            Kind.HEADING -> if (value.isNotEmpty()) lines.append('[').append(value.take(160)).append("]\n\n")
            Kind.ITEM -> if (value.isNotEmpty()) lines.append("- ").append(value).append('\n')
            Kind.CELL -> parent.cells += value
            Kind.ROW -> {
                val cells = frame.cells.filter { it.isNotBlank() }
                if (cells.isNotEmpty()) lines.append(tableLine(cells)).append('\n')
            }
            Kind.ANCHOR -> {
                val href = frame.href?.trim().orEmpty()
                val rendered = if (value.isEmpty()) {
                    ""
                } else if (keepHref(href)) {
                    "$value ($href)"
                } else {
                    value
                }
                if (rendered.isNotEmpty()) {
                    if (parent.text.isNotEmpty() && !parent.text.last().isWhitespace()) parent.text.append(' ')
                    parent.text.append(rendered)
                }
            }
            Kind.PARAGRAPH, Kind.BLOCK -> if (value.isNotEmpty()) lines.append(value).append("\n\n")
            Kind.ROOT -> if (value.isNotEmpty()) lines.append(value).append("\n\n")
            Kind.BREAK -> Unit
        }
    }

    private fun kindOf(name: String): Kind? = when (name) {
        "title" -> Kind.TITLE
        "h1", "h2", "h3", "h4", "h5", "h6" -> Kind.HEADING
        "li" -> Kind.ITEM
        "tr" -> Kind.ROW
        "td", "th" -> Kind.CELL
        "a" -> Kind.ANCHOR
        "p" -> Kind.PARAGRAPH
        "div", "section", "article", "ul", "ol", "table", "tbody", "thead", "tfoot",
        "blockquote", "header", "footer", "body", "main",
        -> Kind.BLOCK
        "br" -> Kind.BREAK
        else -> null
    }

    private fun isBlocked(name: String): Boolean = name in BLOCKED_TAGS

    private fun isChrome(attrs: String): Boolean {
        val tokens = (attr(attrs, "class").orEmpty() + " " + attr(attrs, "id").orEmpty())
            .lowercase()
            .split(Regex("\\s+"))
        return tokens.any { it in CHROME }
    }

    private fun keepHref(href: String): Boolean {
        if (href.isEmpty() || href.startsWith("#")) return false
        if (href.startsWith("javascript:", ignoreCase = true)) return false
        if (href.startsWith("data:", ignoreCase = true)) return false
        return true
    }

    private fun tableLine(cells: List<String>): String {
        var line = cells.joinToString(" | ")
        if (line.count { it == '|' } < 2) line += " |"
        return line
    }

    private fun appendText(into: StringBuilder, raw: String) {
        if (raw.isEmpty()) return
        into.append(decodeEntities(raw))
    }

    private fun collapse(value: String): String = value.replace(Regex("\\s+"), " ").trim()

    private fun attr(attrs: String, key: String): String? {
        val pattern = "(?i)\\b" + Regex.escape(key) +
            "\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s\"'>]+))"
        val match = Regex(pattern).find(attrs) ?: return null
        val raw = match.groupValues.drop(1).firstOrNull { it.isNotEmpty() } ?: return null
        return decodeEntities(raw)
    }

    private fun readTag(html: String, start: Int): Tag? {
        if (html.getOrNull(start) != '<') return null
        var cursor = start + 1
        if (html.startsWith("!--", cursor) || html.startsWith("!", cursor)) return null
        var closing = false
        if (html.getOrNull(cursor) == '/') {
            closing = true
            cursor += 1
        }
        val nameStart = cursor
        while (cursor < html.length && (html[cursor].isLetterOrDigit() || html[cursor] == '-')) cursor += 1
        if (cursor == nameStart) return null
        val name = html.substring(nameStart, cursor).lowercase()
        val attrStart = cursor
        var quote = '\u0000'
        while (cursor < html.length) {
            val ch = html[cursor]
            if (quote != '\u0000') {
                if (ch == quote) quote = '\u0000'
                cursor += 1
                continue
            }
            if (ch == '"' || ch == '\'') {
                quote = ch
                cursor += 1
                continue
            }
            if (ch == '>') break
            cursor += 1
        }
        if (cursor >= html.length) return null
        val attrs = html.substring(attrStart, cursor).trim().removeSuffix("/").trim()
        return Tag(name, attrs, cursor + 1, closing, !closing && html.substring(attrStart, cursor).trimEnd().endsWith("/"))
    }

    private fun decode(mime: String, bytes: ByteArray): String {
        val mark = "charset="
        val index = mime.indexOf(mark, ignoreCase = true)
        val charset = if (index < 0) {
            Charsets.UTF_8
        } else {
            val name = mime.substring(index + mark.length).substringBefore(';').trim().trim('"', '\'')
            runCatching { Charset.forName(name) }.getOrDefault(Charsets.UTF_8)
        }
        return String(bytes, charset).replace("\u0000", "")
    }

    private fun decodeEntities(text: String): String {
        return ENTITY.replace(text) { match ->
            val decimal = match.groupValues[1]
            val hex = match.groupValues[2]
            val named = match.groupValues[3]
            val code = when {
                decimal.isNotEmpty() -> decimal.toIntOrNull()
                hex.isNotEmpty() -> hex.toIntOrNull(16)
                else -> NAMED[named.lowercase()]
            }
            if (code == null || code == 0 || code > 0x10FFFF) match.value else String(Character.toChars(code))
        }
    }

    private enum class Kind {
        ROOT, TITLE, HEADING, ITEM, ROW, CELL, ANCHOR, PARAGRAPH, BLOCK, BREAK,
    }

    private class Frame(
        val kind: Kind,
        val href: String?,
        val text: StringBuilder = StringBuilder(),
        val cells: MutableList<String> = mutableListOf(),
    )

    private data class Tag(
        val name: String,
        val attrs: String,
        val end: Int,
        val closing: Boolean,
        val selfClosing: Boolean,
    )

    private val BLOCKED_TAGS = setOf(
        "script", "style", "nav", "noscript", "svg", "iframe", "form", "button",
    )
    private val CHROME = setOf(
        "mw-editsection", "toc", "navbox", "sistersite", "sitesub", "jump-to-nav",
    )
    private val NAMED = mapOf(
        "amp" to 38,
        "lt" to 60,
        "gt" to 62,
        "quot" to 34,
        "apos" to 39,
        "nbsp" to 160,
        "mdash" to 8212,
        "ndash" to 8211,
        "hellip" to 8230,
        "rsquo" to 8217,
        "lsquo" to 8216,
        "ldquo" to 8220,
        "rdquo" to 8221,
    )
    private val ENTITY = Regex("&#(\\d+);|&#x([0-9A-Fa-f]+);|&([A-Za-z]+);")
}
