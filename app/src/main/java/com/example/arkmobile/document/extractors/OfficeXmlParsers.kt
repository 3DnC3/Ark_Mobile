package com.example.arkmobile.document.extractors

import com.example.arkmobile.document.ExtractionException
import com.example.arkmobile.document.FileType
import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler
import java.io.File
import java.io.InputStream
import java.util.zip.ZipFile

internal object OdtTextParser {
    fun parse(file: File, writer: SectionWriter) {
        ZipFile(file).use { zip ->
            val entry = zip.getEntry("content.xml")
                ?: throw ExtractionException(
                    "This ODT file has no content.xml. The original file was kept.",
                    FileType.ODT,
                )
            val title = zip.getEntry("meta.xml")?.let { meta ->
                zip.getInputStream(meta).use { DublinCoreTitle.read(it) }
            }
            val handler = OdtHandler(writer, title)
            zip.getInputStream(entry).use { input ->
                XmlSafety.parse(
                    BoundedInputStream(input, ExtractBudgets.MAX_XML_PART_BYTES, FileType.ODT, "This ODT document"),
                    handler,
                )
            }
            handler.finish()
        }
    }

    private class OdtHandler(
        private val writer: SectionWriter,
        private val documentTitle: String?,
    ) : DefaultHandler() {
        private val paragraph = StringBuilder()
        private val body = StringBuilder()
        private val row = ArrayList<String>()
        private var heading = documentTitle
        private var inText = false
        private var inCell = false
        private var outline: Int? = null
        private val stack = ArrayList<String>()

        override fun startElement(uri: String, localName: String, qName: String, attributes: Attributes) {
            val name = xmlName(localName, qName)
            stack += name
            when (name) {
                "h" -> {
                    outline = attr(attributes, "outline-level")?.toIntOrNull()
                    paragraph.setLength(0)
                    inText = true
                }
                "p" -> {
                    paragraph.setLength(0)
                    inText = true
                }
                "tab", "line-break" -> if (inText) paragraph.append(if (name == "tab") '\t' else '\n')
                "s" -> if (inText) paragraph.append(' ')
            }
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            if (inText) paragraph.append(ch, start, length)
        }

        override fun endElement(uri: String, localName: String, qName: String) {
            val name = if (stack.isEmpty()) xmlName(localName, qName) else stack.removeAt(stack.lastIndex)
            when (name) {
                "h" -> {
                    val text = paragraph.toString().trim()
                    paragraph.setLength(0)
                    inText = false
                    if (text.isNotEmpty()) {
                        flushBody()
                        heading = text
                    }
                    outline = null
                }
                "p" -> {
                    val text = paragraph.toString().trim()
                    paragraph.setLength(0)
                    inText = false
                    if (text.isEmpty()) return
                    if (stack.contains("table-cell")) {
                        row += text
                    } else {
                        if (body.isNotEmpty()) body.append('\n')
                        body.append(text)
                    }
                }
                "table-row" -> {
                    if (row.isNotEmpty()) {
                        if (body.isNotEmpty()) body.append('\n')
                        body.append(row.joinToString(" | "))
                        row.clear()
                    }
                }
                "table" -> flushBody()
            }
            if (name == "table-cell") inCell = false
        }

        fun finish() {
            flushBody()
        }

        private fun flushBody() {
            val text = body.toString().trim()
            body.setLength(0)
            if (text.isNotEmpty()) writer.emit(heading, text)
        }
    }
}

internal object OdsTextParser {
    fun parse(file: File, writer: SectionWriter) {
        ZipFile(file).use { zip ->
            val entry = zip.getEntry("content.xml")
                ?: throw ExtractionException(
                    "This ODS file has no content.xml. The original file was kept.",
                    FileType.ODS,
                )
            val handler = OdsHandler(writer)
            zip.getInputStream(entry).use { input ->
                XmlSafety.parse(
                    BoundedInputStream(input, ExtractBudgets.MAX_XML_PART_BYTES, FileType.ODS, "This spreadsheet"),
                    handler,
                )
            }
            handler.finish()
        }
    }

    private class OdsHandler(private val writer: SectionWriter) : DefaultHandler() {
        private var sheet = "Sheet"
        private val rows = ArrayList<List<String>>()
        private val row = ArrayList<String>()
        private val cell = StringBuilder()
        private var inCell = false
        private var officeValue: String? = null
        private var colRepeat = 1
        private var rowRepeat = 1
        private var rowsWritten = 0

        override fun startElement(uri: String, localName: String, qName: String, attributes: Attributes) {
            when (xmlName(localName, qName)) {
                "table" -> {
                    flushSheet()
                    sheet = attr(attributes, "name") ?: "Sheet"
                }
                "table-row" -> {
                    row.clear()
                    rowRepeat = attr(attributes, "number-rows-repeated")?.toIntOrNull()?.coerceAtLeast(1) ?: 1
                }
                "table-cell", "covered-table-cell" -> {
                    inCell = true
                    cell.setLength(0)
                    officeValue = attr(attributes, "value")
                    colRepeat = attr(attributes, "number-columns-repeated")?.toIntOrNull()?.coerceAtLeast(1) ?: 1
                }
            }
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            if (inCell) cell.append(ch, start, length)
        }

        override fun endElement(uri: String, localName: String, qName: String) {
            when (xmlName(localName, qName)) {
                "table-cell", "covered-table-cell" -> {
                    val text = cell.toString().trim().ifBlank { officeValue.orEmpty() }
                    val copies = if (text.isEmpty()) 1 else colRepeat.coerceAtMost(32)
                    if (text.isEmpty() && colRepeat > 1) {
                        // Empty trailing columns are padding, not data.
                    } else {
                        repeat(copies.coerceAtLeast(1)) { row += text }
                        if (colRepeat > copies && text.isNotEmpty()) row += "(repeated ${colRepeat} times)"
                    }
                    inCell = false
                    officeValue = null
                }
                "table-row" -> {
                    if (row.any { it.isNotBlank() }) {
                        val copies = rowRepeat.coerceAtMost(32)
                        repeat(copies) { rows += row.toList() }
                        if (rowRepeat > copies) rows += listOf("(row repeated $rowRepeat times)")
                    }
                    row.clear()
                }
                "table" -> flushSheet()
            }
        }

        fun finish() {
            flushSheet()
        }

        private fun flushSheet() {
            if (rows.isEmpty()) return
            val header = rows.first()
            writer.emit(sheet, "Columns: " + header.joinToString(" | "))
            for (index in 1 until rows.size) {
                if (writer.stoppedEarly || rowsWritten > ExtractBudgets.MAX_SPREADSHEET_ROWS) break
                rowsWritten++
                val line = buildString {
                    val values = rows[index]
                    for (column in values.indices) {
                        val name = header.getOrNull(column)?.ifBlank { null } ?: columnName(column)
                        if (isNotEmpty()) append('\n')
                        append(name)
                        append(": ")
                        append(values[column])
                    }
                }
                writer.emit("$sheet · Row ${index + 1}", line)
            }
            rows.clear()
        }
    }
}

internal object XlsxTextParser {
    fun parse(file: File, writer: SectionWriter) {
        ZipFile(file).use { zip ->
            val shared = readSharedStrings(zip)
            val sheets = sheetList(zip)
            if (sheets.isEmpty()) {
                throw ExtractionException(
                    "This XLSX file has no worksheets. The original file was kept.",
                    FileType.XLSX,
                )
            }
            var any = false
            for ((name, path) in sheets) {
                if (writer.stoppedEarly) break
                val entry = zip.getEntry(path) ?: continue
                val handler = SheetHandler(writer, name, shared)
                zip.getInputStream(entry).use { input ->
                    XmlSafety.parse(
                        BoundedInputStream(input, ExtractBudgets.MAX_XML_PART_BYTES, FileType.XLSX, "This worksheet"),
                        handler,
                    )
                }
                if (handler.finish()) any = true
            }
            if (!any && !writer.stoppedEarly) {
                throw ExtractionException(
                    "This XLSX file has no readable cells. The original file was kept.",
                    FileType.XLSX,
                )
            }
        }
    }

    private fun readSharedStrings(zip: ZipFile): List<String> {
        val entry = zip.getEntry("xl/sharedStrings.xml") ?: return emptyList()
        val strings = ArrayList<String>()
        var chars = 0
        zip.getInputStream(entry).use { input ->
            XmlSafety.parse(
                BoundedInputStream(input, ExtractBudgets.MAX_XML_PART_BYTES, FileType.XLSX, "Shared strings"),
                object : DefaultHandler() {
                    private val text = StringBuilder()
                    private var keep = false
                    private var inString = false

                    override fun startElement(uri: String, localName: String, qName: String, attributes: Attributes) {
                        when (xmlName(localName, qName)) {
                            "si" -> {
                                inString = true
                                text.setLength(0)
                            }
                            "t" -> keep = true
                        }
                    }

                    override fun characters(ch: CharArray, start: Int, length: Int) {
                        if (keep) text.append(ch, start, length)
                    }

                    override fun endElement(uri: String, localName: String, qName: String) {
                        when (xmlName(localName, qName)) {
                            "t" -> keep = false
                            "si" -> {
                                if (chars <= ExtractBudgets.MAX_SHARED_STRING_CHARS) {
                                    strings += text.toString()
                                    chars += text.length
                                }
                                inString = false
                            }
                        }
                    }
                },
            )
        }
        if (chars > ExtractBudgets.MAX_SHARED_STRING_CHARS) {
            throw ExtractionException(
                "This spreadsheet's shared strings are too large to index. The original file was kept.",
                FileType.XLSX,
            )
        }
        return strings
    }

    private fun sheetList(zip: ZipFile): List<Pair<String, String>> {
        val names = ArrayList<Pair<String, String>>()
        val workbook = zip.getEntry("xl/workbook.xml") ?: return fallbackSheets(zip)
        zip.getInputStream(workbook).use { input ->
            XmlSafety.parse(input, object : DefaultHandler() {
                override fun startElement(uri: String, localName: String, qName: String, attributes: Attributes) {
                    if (xmlName(localName, qName) != "sheet") return
                    val name = attr(attributes, "name") ?: "Sheet ${names.size + 1}"
                    val id = attr(attributes, "id") ?: return
                    names += name to id
                }
            })
        }
        val rels = zip.getEntry("xl/_rels/workbook.xml.rels") ?: return fallbackSheets(zip)
        val targets = HashMap<String, String>()
        zip.getInputStream(rels).use { input ->
            XmlSafety.parse(input, object : DefaultHandler() {
                override fun startElement(uri: String, localName: String, qName: String, attributes: Attributes) {
                    if (xmlName(localName, qName) != "Relationship") return
                    val id = attr(attributes, "Id") ?: return
                    val target = attr(attributes, "Target") ?: return
                    targets[id] = if (target.startsWith("/")) target.removePrefix("/") else "xl/$target".replace("xl/xl/", "xl/")
                }
            })
        }
        val resolved = names.mapNotNull { (name, id) ->
            val target = targets[id] ?: return@mapNotNull null
            name to target.removePrefix("/")
        }
        return resolved.ifEmpty { fallbackSheets(zip) }
    }

    private fun fallbackSheets(zip: ZipFile): List<Pair<String, String>> {
        val found = ArrayList<Pair<String, String>>()
        val entries = zip.entries()
        while (entries.hasMoreElements()) {
            val name = entries.nextElement().name
            if (name.startsWith("xl/worksheets/sheet") && name.endsWith(".xml")) {
                found += "Sheet ${found.size + 1}" to name
            }
        }
        return found.sortedBy { it.second }
    }

    private class SheetHandler(
        private val writer: SectionWriter,
        private val sheet: String,
        private val shared: List<String>,
    ) : DefaultHandler() {
        private val rows = ArrayList<Map<Int, String>>()
        private val cells = HashMap<Int, String>()
        private var column = 0
        private var type: String? = null
        private var inline = false
        private val value = StringBuilder()
        private var keep = false
        private var wrote = false

        override fun startElement(uri: String, localName: String, qName: String, attributes: Attributes) {
            when (xmlName(localName, qName)) {
                "c" -> {
                    column = columnIndex(attr(attributes, "r"))
                    type = attr(attributes, "t")
                    value.setLength(0)
                    inline = false
                }
                "is" -> inline = true
                "v", "t" -> keep = true
            }
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            if (keep) value.append(ch, start, length)
        }

        override fun endElement(uri: String, localName: String, qName: String) {
            when (xmlName(localName, qName)) {
                "v", "t" -> keep = false
                "c" -> {
                    val text = cellText()
                    if (text.isNotBlank()) cells[column] = text.trim()
                }
                "row" -> {
                    if (cells.isNotEmpty() && rows.size < ExtractBudgets.MAX_SPREADSHEET_ROWS) {
                        rows += cells.toMap()
                    }
                    cells.clear()
                }
            }
        }

        fun finish(): Boolean {
            if (rows.isEmpty()) return false
            val header = rows.first()
            writer.emit(sheet, "Columns: " + header.toSortedMap().values.joinToString(" | "))
            for (index in 1 until rows.size) {
                if (writer.stoppedEarly) break
                val line = buildString {
                    for ((column, text) in rows[index].toSortedMap()) {
                        val name = header[column]?.ifBlank { null } ?: columnName(column)
                        if (isNotEmpty()) append('\n')
                        append(name)
                        append(": ")
                        append(text)
                    }
                }
                writer.emit("$sheet · Row ${index + 1}", line)
            }
            wrote = true
            return wrote
        }

        private fun cellText(): String {
            val raw = value.toString()
            return when (type) {
                "s" -> shared.getOrNull(raw.toIntOrNull() ?: -1).orEmpty()
                "inlineStr", "str" -> raw
                "b" -> if (raw == "1") "true" else "false"
                else -> raw
            }
        }
    }
}

internal object PptxTextParser {
    fun parse(file: File, writer: SectionWriter) {
        ZipFile(file).use { zip ->
            val slides = slideOrder(zip)
            if (slides.isEmpty()) {
                throw ExtractionException(
                    "This PPTX file has no slides. The original file was kept.",
                    FileType.PPTX,
                )
            }
            var any = false
            slides.forEachIndexed { index, path ->
                if (writer.stoppedEarly) return@forEachIndexed
                val entry = zip.getEntry(path) ?: return@forEachIndexed
                val handler = SlideHandler()
                zip.getInputStream(entry).use { input ->
                    XmlSafety.parse(
                        BoundedInputStream(input, ExtractBudgets.MAX_XML_PART_BYTES, FileType.PPTX, "This slide"),
                        handler,
                    )
                }
                val title = handler.title.toString().trim().ifBlank { "Slide ${index + 1}" }
                val body = handler.body.toString().trim()
                if (body.isNotEmpty() || handler.title.isNotBlank()) {
                    writer.emit(title, body.ifBlank { title }, index + 1)
                    any = true
                }
            }
            if (!any && !writer.stoppedEarly) {
                throw ExtractionException(
                    "This PPTX file has no readable slide text. The original file was kept.",
                    FileType.PPTX,
                )
            }
        }
    }

    private fun slideOrder(zip: ZipFile): List<String> {
        val ids = ArrayList<String>()
        val presentation = zip.getEntry("ppt/presentation.xml")
        if (presentation != null) {
            zip.getInputStream(presentation).use { input ->
                XmlSafety.parse(input, object : DefaultHandler() {
                    override fun startElement(uri: String, localName: String, qName: String, attributes: Attributes) {
                        if (xmlName(localName, qName) == "sldId") {
                            attr(attributes, "id")?.let { ids += it }
                        }
                    }
                })
            }
        }
        val targets = HashMap<String, String>()
        val rels = zip.getEntry("ppt/_rels/presentation.xml.rels")
        if (rels != null) {
            zip.getInputStream(rels).use { input ->
                XmlSafety.parse(input, object : DefaultHandler() {
                    override fun startElement(uri: String, localName: String, qName: String, attributes: Attributes) {
                        if (xmlName(localName, qName) != "Relationship") return
                        val id = attr(attributes, "Id") ?: return
                        val target = attr(attributes, "Target") ?: return
                        targets[id] = if (target.startsWith("/")) {
                            target.removePrefix("/")
                        } else {
                            "ppt/${target.removePrefix("../")}"
                        }
                    }
                })
            }
        }
        val ordered = ids.mapNotNull { targets[it] }
        if (ordered.isNotEmpty()) return ordered
        val found = ArrayList<String>()
        val entries = zip.entries()
        while (entries.hasMoreElements()) {
            val name = entries.nextElement().name
            if (name.startsWith("ppt/slides/slide") && name.endsWith(".xml")) found += name
        }
        return found.sortedWith(compareBy { it.substringAfter("slide").substringBefore(".").toIntOrNull() ?: 0 })
    }

    private class SlideHandler : DefaultHandler() {
        val title = StringBuilder()
        val body = StringBuilder()
        private val text = StringBuilder()
        private var inText = false
        private var titleShape = false
        private var inShape = false

        override fun startElement(uri: String, localName: String, qName: String, attributes: Attributes) {
            when (xmlName(localName, qName)) {
                "sp" -> {
                    inShape = true
                    titleShape = false
                    text.setLength(0)
                }
                "ph" -> {
                    val type = attr(attributes, "type")
                    if (type == "title" || type == "ctrTitle") titleShape = true
                }
                "t" -> inText = true
            }
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            if (inText) text.append(ch, start, length)
        }

        override fun endElement(uri: String, localName: String, qName: String) {
            when (xmlName(localName, qName)) {
                "t" -> inText = false
                "sp" -> {
                    val value = text.toString().trim()
                    if (value.isNotEmpty()) {
                        val target = if (titleShape) title else body
                        if (target.isNotEmpty()) target.append('\n')
                        target.append(value)
                    }
                    inShape = false
                }
            }
        }
    }
}

internal object DublinCoreTitle {
    fun read(input: InputStream): String? {
        val title = StringBuilder()
        var keep = false
        XmlSafety.parse(input, object : DefaultHandler() {
            override fun startElement(uri: String, localName: String, qName: String, attributes: Attributes) {
                keep = xmlName(localName, qName) == "title"
            }

            override fun characters(ch: CharArray, start: Int, length: Int) {
                if (keep) title.append(ch, start, length)
            }

            override fun endElement(uri: String, localName: String, qName: String) {
                if (xmlName(localName, qName) == "title") keep = false
            }
        })
        return title.toString().trim().ifBlank { null }
    }
}

private fun xmlName(localName: String, qName: String): String =
    localName.ifBlank { qName.substringAfter(':') }

private fun attr(attributes: Attributes, local: String): String? {
    for (index in 0 until attributes.length) {
        val name = attributes.getLocalName(index).ifBlank { attributes.getQName(index).substringAfter(':') }
        if (name.equals(local, ignoreCase = true)) return attributes.getValue(index)
    }
    return null
}

internal fun columnName(index: Int): String {
    var value = index + 1
    val letters = StringBuilder()
    while (value > 0) {
        value--
        letters.append(('A'.code + (value % 26)).toChar())
        value /= 26
    }
    return letters.reverse().toString()
}

private fun columnIndex(reference: String?): Int {
    if (reference.isNullOrBlank()) return 0
    var index = 0
    for (ch in reference) {
        if (!ch.isLetter()) break
        index = index * 26 + (ch.uppercaseChar().code - 'A'.code + 1)
    }
    return (index - 1).coerceAtLeast(0)
}
