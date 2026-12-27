package com.example.arkmobile.document.extractors

import com.example.arkmobile.document.ExtractionException
import com.example.arkmobile.document.FileType
import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler
import java.io.InputStream
import java.io.PushbackReader
import java.io.Reader
import java.nio.charset.Charset

internal object RtfTextParser {
    private val skipDestinations = setOf(
        "fonttbl", "colortbl", "stylesheet", "info", "pict", "object", "datastore",
        "themedata", "latentstyles", "listtext", "nonshppict", "shpinst", "xmlnstbl",
        "filetbl", "revtbl", "rsidtbl", "generator", "colorschememapping", "header",
        "footer", "headerl", "headerr", "footerl", "footerr", "footnote", "annotation",
        "listtable", "listoverridetable", "pgdsctbl", "wgrffmtfilter",
    )

    fun parse(input: InputStream, writer: SectionWriter) {
        val source = RtfSource(input)
        val paragraph = StringBuilder()
        val body = StringBuilder()
        var heading: String? = null
        var outline: Int? = null
        var depth = 0
        var atGroupStart = false
        var unicodeSkip = 1
        var page = 1

        fun flushBody() {
            if (body.isBlank()) {
                body.setLength(0)
                return
            }
            writer.emit(heading, body.toString(), page)
            body.setLength(0)
        }

        fun flushParagraph() {
            val text = paragraph.toString().trim()
            paragraph.setLength(0)
            val level = outline
            outline = null
            if (text.isEmpty()) return
            if (level != null) {
                flushBody()
                heading = text
                return
            }
            if (body.isNotEmpty()) body.append('\n')
            body.append(text)
            if (body.length > 4_000) flushBody()
        }

        fun skipGroup() {
            var nested = 1
            while (nested > 0) {
                val value = source.read()
                if (value < 0) return
                when (value) {
                    '{'.code -> nested++
                    '}'.code -> nested--
                    '\\'.code -> skipControl(source)
                }
            }
            depth--
            atGroupStart = false
        }

        while (true) {
            if (writer.stoppedEarly) break
            val value = source.read()
            if (value < 0) break
            when (value) {
                '{'.code -> {
                    depth++
                    atGroupStart = true
                }
                '}'.code -> {
                    if (depth > 0) depth--
                    atGroupStart = false
                }
                '\\'.code -> {
                    val word = readControl(source) ?: continue
                    if (atGroupStart && (word.name == "*" || word.name in skipDestinations)) {
                        skipGroup()
                        continue
                    }
                    atGroupStart = false
                    when (word.name) {
                        "par", "line" -> flushParagraph()
                        "tab" -> paragraph.append('\t')
                        "page" -> {
                            flushParagraph()
                            flushBody()
                            page++
                        }
                        "uc" -> unicodeSkip = (word.number ?: 1).coerceIn(0, 16)
                        "u" -> {
                            val code = word.number ?: 0
                            val point = if (code < 0) code + 65536 else code
                            if (point in 0..0x10FFFF) paragraph.append(Character.toChars(point))
                            repeat(unicodeSkip) { source.read() }
                        }
                        "'" -> word.hex?.let { paragraph.append(cp1252(it)) }
                        "\\", "{", "}" -> paragraph.append(word.name)
                        "outlinelevel" -> outline = word.number ?: 0
                        "pard", "plain" -> outline = null
                        "bin" -> repeat((word.number ?: 0).coerceAtLeast(0)) { source.read() }
                        "emdash" -> paragraph.append('\u2014')
                        "endash" -> paragraph.append('\u2013')
                        "bullet" -> paragraph.append('\u2022')
                        "lquote" -> paragraph.append('\u2018')
                        "rquote" -> paragraph.append('\u2019')
                        "ldblquote" -> paragraph.append('\u201C')
                        "rdblquote" -> paragraph.append('\u201D')
                        else -> Unit
                    }
                }
                '\r'.code, '\n'.code -> Unit
                ' '.code -> if (!atGroupStart) paragraph.append(' ')
                else -> {
                    atGroupStart = false
                    if (value >= 32) paragraph.append(value.toChar())
                }
            }
        }
        flushParagraph()
        flushBody()
    }

    private data class Control(val name: String, val number: Int?, val hex: Int?)

    private fun readControl(source: RtfSource): Control? {
        val first = source.read()
        if (first < 0) return null
        if (first == '\\'.code || first == '{'.code || first == '}'.code) {
            return Control(first.toChar().toString(), null, null)
        }
        if (first == '\''.code) return Control("'", null, source.hexByte())
        if (first == '*'.code) return Control("*", null, null)
        if (!isLetter(first)) return Control("", null, null)
        val name = StringBuilder()
        name.append(first.toChar().lowercaseChar())
        while (true) {
            val next = source.read()
            if (next < 0) break
            if (isLetter(next)) {
                name.append(next.toChar().lowercaseChar())
            } else {
                source.unread(next)
                break
            }
        }
        var sign = 1
        val number = StringBuilder()
        val maybe = source.read()
        var digitStart = maybe
        if (maybe == '-'.code) {
            sign = -1
            digitStart = source.read()
        }
        if (digitStart >= 0 && digitStart.toChar().isDigit()) {
            number.append(digitStart.toChar())
            while (true) {
                val digit = source.read()
                if (digit < 0) break
                if (digit.toChar().isDigit()) number.append(digit.toChar()) else {
                    source.unread(digit)
                    break
                }
            }
        } else if (digitStart >= 0) {
            source.unread(digitStart)
        }
        val space = source.read()
        if (space >= 0 && space != ' '.code) source.unread(space)
        val parsed = number.toString().toIntOrNull()?.times(sign)
        return Control(name.toString(), parsed, null)
    }

    private fun skipControl(source: RtfSource) {
        val word = readControl(source) ?: return
        if (word.name == "bin") repeat((word.number ?: 0).coerceAtLeast(0)) { source.read() }
    }

    private fun isLetter(value: Int): Boolean = value.toChar().isLetter()

    private class RtfSource(input: InputStream) {
        private val source = input
        private var pushed = -1

        fun read(): Int {
            if (pushed >= 0) {
                val value = pushed
                pushed = -1
                return value
            }
            return source.read()
        }

        fun unread(value: Int) {
            pushed = value
        }

        fun hexByte(): Int? {
            val high = read()
            val low = read()
            if (high < 0 || low < 0) return null
            return "${high.toChar()}${low.toChar()}".toIntOrNull(16)
        }
    }
}

internal object CsvTextParser {
    fun parse(input: InputStream, writer: SectionWriter) {
        val reader = PushbackReader(input.bufferedReader(Charsets.UTF_8), 2)
        val header = readRecord(reader) ?: throw ExtractionException("CSV file is empty.", FileType.CSV)
        if (header.isEmpty() || header.all { it.isBlank() }) {
            throw ExtractionException("CSV file has no columns.", FileType.CSV)
        }
        writer.emit("Columns", header.joinToString(" | ") { it.trim() })
        var row = 1
        while (!writer.stoppedEarly) {
            val record = readRecord(reader) ?: break
            if (record.all { it.isBlank() }) continue
            row++
            val lines = buildString {
                for (index in record.indices) {
                    val name = header.getOrNull(index)?.trim().orEmpty().ifBlank { "Column ${index + 1}" }
                    if (isNotEmpty()) append('\n')
                    append(name)
                    append(": ")
                    append(record[index].trim())
                }
            }
            writer.emit("Row $row", lines)
            if (row > ExtractBudgets.MAX_SPREADSHEET_ROWS) {
                writer.emit(
                    "Extraction limit",
                    "Extraction stopped before the end of the file because it exceeded the offline row limit.",
                )
                break
            }
        }
    }

    private fun readRecord(reader: PushbackReader): List<String>? {
        val row = ArrayList<String>()
        val cell = StringBuilder()
        var quoted = false
        var any = false
        while (true) {
            val value = reader.read()
            if (value < 0) {
                if (!any) return null
                row += cell.toString()
                return row
            }
            any = true
            val ch = value.toChar()
            if (quoted) {
                if (ch == '"') {
                    val next = reader.read()
                    if (next == '"'.code) {
                        cell.append('"')
                    } else {
                        quoted = false
                        if (next >= 0) reader.unread(next)
                    }
                } else {
                    cell.append(ch)
                }
            } else {
                when (ch) {
                    '"' -> if (cell.isEmpty()) quoted = true else cell.append(ch)
                    ',' -> {
                        row += cell.toString()
                        cell.setLength(0)
                    }
                    '\n' -> {
                        row += cell.toString()
                        return row
                    }
                    '\r' -> Unit
                    else -> cell.append(ch)
                }
            }
        }
    }
}

internal object JsonTextParser {
    fun parse(input: InputStream, writer: SectionWriter) {
        val source = JsonSource(PushbackReader(input.bufferedReader(Charsets.UTF_8), 2))
        source.skipSpace()
        when (source.peek()) {
            '{'.code -> {
                source.read()
                parseObject(source, writer, topLevel = true, indent = "")
            }
            '['.code -> writer.emit("JSON", prettyValue(source, ""))
            else -> throw ExtractionException(
                "This JSON file does not start with an object or an array. The original file was kept.",
                FileType.JSON,
            )
        }
    }

    private fun parseObject(source: JsonSource, writer: SectionWriter, topLevel: Boolean, indent: String) {
        source.skipSpace()
        if (source.peek() == '}'.code) {
            source.read()
            if (!topLevel) return
            writer.emit("JSON", "{}")
            return
        }
        while (!writer.stoppedEarly) {
            source.skipSpace()
            if (source.peek() != '"'.code) {
                throw ExtractionException("JSON object key is missing. The original file was kept.", FileType.JSON)
            }
            val key = readString(source)
            source.skipSpace()
            if (source.read() != ':'.code) {
                throw ExtractionException("JSON object is missing a colon. The original file was kept.", FileType.JSON)
            }
            val value = prettyValue(source, indent)
            if (topLevel) writer.emit(key, value) else Unit
            source.skipSpace()
            when (source.read()) {
                ','.code -> if (topLevel) continue else return
                '}'.code -> return
                else -> throw ExtractionException("JSON object is not closed. The original file was kept.", FileType.JSON)
            }
        }
    }

    private fun prettyValue(source: JsonSource, indent: String): String {
        source.skipSpace()
        return when (val next = source.peek()) {
            '"'.code -> readString(source)
            '{'.code -> {
                source.read()
                prettyObject(source, "$indent  ")
            }
            '['.code -> {
                source.read()
                prettyArray(source, "$indent  ")
            }
            else -> readLiteral(source).also {
                if (next < 0) {
                    throw ExtractionException("JSON value was cut off. The original file was kept.", FileType.JSON)
                }
            }
        }
    }

    private fun prettyObject(source: JsonSource, indent: String): String {
        source.skipSpace()
        if (source.peek() == '}'.code) {
            source.read()
            return "{}"
        }
        val lines = ArrayList<String>()
        while (true) {
            source.skipSpace()
            val key = readString(source)
            source.skipSpace()
            if (source.read() != ':'.code) {
                throw ExtractionException("JSON object is missing a colon. The original file was kept.", FileType.JSON)
            }
            val value = prettyValue(source, indent)
            val rendered = if (value.contains('\n')) "$indent$key:\n$value" else "$indent$key: $value"
            lines += rendered
            source.skipSpace()
            when (source.read()) {
                ','.code -> continue
                '}'.code -> return lines.joinToString("\n")
                else -> throw ExtractionException("JSON object is not closed. The original file was kept.", FileType.JSON)
            }
        }
    }

    private fun prettyArray(source: JsonSource, indent: String): String {
        source.skipSpace()
        if (source.peek() == ']'.code) {
            source.read()
            return "[]"
        }
        val lines = ArrayList<String>()
        while (true) {
            val value = prettyValue(source, indent)
            lines += if (value.contains('\n')) "$indent- ${value.replace("\n", "\n$indent  ")}" else "$indent- $value"
            source.skipSpace()
            when (source.read()) {
                ','.code -> continue
                ']'.code -> return lines.joinToString("\n")
                else -> throw ExtractionException("JSON array is not closed. The original file was kept.", FileType.JSON)
            }
        }
    }

    private fun readString(source: JsonSource): String {
        if (source.read() != '"'.code) {
            throw ExtractionException("JSON string was expected. The original file was kept.", FileType.JSON)
        }
        val text = StringBuilder()
        while (true) {
            when (val value = source.read()) {
                -1 -> throw ExtractionException("JSON string was cut off. The original file was kept.", FileType.JSON)
                '"'.code -> return text.toString()
                '\\'.code -> text.append(escape(source))
                else -> text.append(value.toChar())
            }
        }
    }

    private fun escape(source: JsonSource): Char {
        return when (val value = source.read()) {
            '"'.code -> '"'
            '\\'.code -> '\\'
            '/'.code -> '/'
            'b'.code -> '\b'
            'f'.code -> '\u000C'
            'n'.code -> '\n'
            'r'.code -> '\r'
            't'.code -> '\t'
            'u'.code -> {
                val hex = buildString { repeat(4) { append(source.read().toChar()) } }
                hex.toIntOrNull(16)?.toChar()
                    ?: throw ExtractionException("JSON unicode escape is invalid. The original file was kept.", FileType.JSON)
            }
            else -> throw ExtractionException("JSON escape is invalid. The original file was kept.", FileType.JSON)
        }
    }

    private fun readLiteral(source: JsonSource): String {
        val text = StringBuilder()
        while (true) {
            val value = source.peek()
            if (value < 0 || value.toChar() in setOf(',', '}', ']', ' ', '\n', '\r', '\t')) break
            text.append(source.read().toChar())
        }
        val literal = text.toString()
        if (literal.isEmpty()) {
            throw ExtractionException("JSON value is missing. The original file was kept.", FileType.JSON)
        }
        return literal
    }

    private class JsonSource(private val reader: PushbackReader) {
        fun read(): Int = reader.read()

        fun peek(): Int {
            val value = reader.read()
            if (value >= 0) reader.unread(value)
            return value
        }

        fun skipSpace() {
            while (true) {
                val value = peek()
                if (value < 0 || !value.toChar().isWhitespace()) return
                read()
            }
        }
    }
}

internal object XmlTextParser {
    fun parse(input: InputStream, writer: SectionWriter) {
        val handler = XmlHandler(writer)
        try {
            XmlSafety.parse(BoundedInputStream(input, ExtractBudgets.MAX_XML_PART_BYTES, FileType.XML, "This XML document"), handler)
        } catch (e: ExtractionException) {
            throw e
        } catch (e: Exception) {
            throw ExtractionException(
                "This XML file could not be read: ${e.message ?: "it is not well-formed XML"}. The original file was kept.",
                FileType.XML,
                e,
            )
        }
        handler.finish()
    }

    private class XmlHandler(private val writer: SectionWriter) : DefaultHandler() {
        private val body = StringBuilder()
        private val stack = ArrayList<String>()
        private var heading: String? = null

        override fun startElement(uri: String, localName: String, qName: String, attributes: Attributes) {
            if (writer.stoppedEarly) return
            val name = localName.ifBlank { qName.substringAfter(':') }
            if (stack.isEmpty()) {
                flush()
                heading = name
            } else {
                if (body.isNotEmpty() && !body.endsWith("\n")) body.append('\n')
                appendIndent()
                body.append(name)
                for (index in 0 until attributes.length) {
                    val attr = attributes.getLocalName(index).ifBlank { attributes.getQName(index).substringAfter(':') }
                    body.append("\n")
                    appendIndent()
                    body.append("  @")
                    body.append(attr)
                    body.append("=\"")
                    body.append(attributes.getValue(index))
                    body.append('"')
                }
                body.append('\n')
            }
            stack += name
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            if (writer.stoppedEarly || stack.isEmpty()) return
            val text = String(ch, start, length).trim()
            if (text.isEmpty()) return
            if (body.isNotEmpty() && !body.endsWith("\n")) body.append('\n')
            appendIndent()
            body.append(text)
            body.append('\n')
        }

        override fun endElement(uri: String, localName: String, qName: String) {
            if (stack.isNotEmpty()) stack.removeAt(stack.lastIndex)
        }

        fun finish() {
            flush()
        }

        private fun flush() {
            val text = body.toString().trim()
            body.setLength(0)
            if (text.isNotEmpty()) writer.emit(heading, text)
        }

        private fun appendIndent() {
            repeat((stack.size - 1).coerceAtLeast(0)) { body.append("  ") }
        }
    }
}

internal object HtmlStructureParser {
    private val skipBlocks = setOf("script", "style", "noscript", "svg", "iframe", "template", "canvas")

    fun parse(html: String, fallbackTitle: String, writer: SectionWriter) {
        val paragraph = StringBuilder()
        val body = StringBuilder()
        var heading = fallbackTitle.ifBlank { "HTML" }
        var index = 0
        var skip = 0

        fun flushBody() {
            val text = body.toString().trim()
            body.setLength(0)
            if (text.isNotEmpty()) writer.emit(heading, text)
        }

        fun flushParagraph() {
            val text = decode(paragraph.toString()).trim()
            paragraph.setLength(0)
            if (text.isEmpty()) return
            if (body.isNotEmpty()) body.append('\n')
            body.append(text)
        }

        while (index < html.length && !writer.stoppedEarly) {
            if (html.startsWith("<!--", index)) {
                val end = html.indexOf("-->", index + 4)
                index = if (end < 0) html.length else end + 3
                continue
            }
            if (html[index] == '<') {
                val end = html.indexOf('>', index + 1)
                if (end < 0) break
                val raw = html.substring(index + 1, end).trim()
                index = end + 1
                val closing = raw.startsWith("/")
                val name = raw.removePrefix("/").substringBefore(' ').substringBefore('\t').lowercase()
                if (name in skipBlocks) {
                    if (closing) skip = (skip - 1).coerceAtLeast(0) else if (!raw.endsWith("/")) skip++
                    continue
                }
                if (skip > 0) continue
                when {
                    closing && name.matches(Regex("h[1-6]")) -> {
                        val title = decode(paragraph.toString()).trim()
                        paragraph.setLength(0)
                        if (title.isNotEmpty()) {
                            flushBody()
                            heading = title
                        }
                    }
                    name in setOf("p", "div", "li", "tr", "br", "h1", "h2", "h3", "h4", "h5", "h6", "blockquote") ->
                        flushParagraph()
                    else -> Unit
                }
            } else {
                val next = html.indexOf('<', index).let { if (it < 0) html.length else it }
                if (skip == 0) paragraph.append(html, index, next)
                index = next
            }
        }
        flushParagraph()
        flushBody()
    }

    private fun decode(text: String): String {
        var result = text
            .replace("&nbsp;", " ")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&#39;", "'")
        result = Regex("""&#x([0-9a-fA-F]+);""").replace(result) { match ->
            match.groupValues[1].toIntOrNull(16)?.takeIf { it in 0..0x10FFFF }?.let { String(Character.toChars(it)) } ?: match.value
        }
        result = Regex("""&#(\d+);""").replace(result) { match ->
            match.groupValues[1].toIntOrNull()?.takeIf { it in 0..0x10FFFF }?.let { String(Character.toChars(it)) } ?: match.value
        }
        return result.replace("&amp;", "&").replace(Regex("[\\t\\x0B\\f\\r ]+"), " ").trim()
    }
}

