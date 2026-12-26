package com.example.arkmobile.document.extractors

import com.example.arkmobile.document.ExtractionException
import com.example.arkmobile.document.FileType
import java.io.File

internal object WordBinaryParser {
    fun parse(file: File, writer: SectionWriter) {
        OleCompound.open(file).use { ole ->
            val word = ole.openStream("WordDocument")
                ?: throw ExtractionException(
                    "This file does not contain a Word document stream. The original file was kept.",
                    FileType.DOC,
                )
            val fibLength = minOf(word.size, 0x300L).toInt()
            val fib = word.readFully(0, fibLength)
            if (fib.size < 0x1AA || OleCompound.u16(fib, 0) != 0xA5EC) {
                throw ExtractionException(
                    "This file is not a Word 97 document. The original file was kept, and its text was not extracted.",
                    FileType.DOC,
                )
            }
            val flags = OleCompound.u16(fib, 0x0A)
            if (flags and 0x0100 != 0 || flags and 0x8000 != 0) {
                throw ExtractionException(
                    "This Word document is encrypted or obfuscated. The original file was kept, and its text was not extracted.",
                    FileType.DOC,
                )
            }
            val tableName = if (flags and 0x0200 != 0) "1Table" else "0Table"
            val table = ole.openStream(tableName)
                ?: throw ExtractionException(
                    "This Word document is missing its table stream. The original file was kept.",
                    FileType.DOC,
                )
            val fcClx = OleCompound.u32(fib, 0x01A2)
            val lcbClx = OleCompound.u32(fib, 0x01A6)
            if (lcbClx <= 0L || lcbClx > ExtractBudgets.MAX_OLE_RECORD_BYTES) {
                throw ExtractionException(
                    "This Word document has no readable text table. The original file was kept.",
                    FileType.DOC,
                )
            }
            val clx = table.readFully(fcClx, lcbClx.toInt())
            val pieces = pieces(clx)
                ?: throw ExtractionException(
                    "This Word document's text table could not be read. The original file was kept.",
                    FileType.DOC,
                )
            val paragraph = StringBuilder()
            var page = 1
            var field = 0
            for (piece in pieces) {
                if (writer.stoppedEarly) break
                val bytesNeeded = if (piece.ansi) piece.chars else piece.chars * 2
                if (bytesNeeded <= 0 || piece.fc < 0) continue
                val data = word.readFully(piece.fc, bytesNeeded)
                var offset = 0
                var count = 0
                while (count < piece.chars && offset < data.size) {
                    val value = if (piece.ansi) {
                        val byte = data[offset].toInt() and 0xFF
                        offset += 1
                        cp1252(byte).code
                    } else {
                        if (offset + 1 >= data.size) break
                        val code = OleCompound.u16(data, offset)
                        offset += 2
                        code
                    }
                    count++
                    when {
                        value == 0x13 -> field = 1
                        value == 0x14 -> field = 2
                        value == 0x15 -> field = 0
                        field == 1 -> Unit
                        value == 0x0D || value == 0x07 || value == 0x0B -> {
                            emitParagraph(writer, paragraph, page)
                        }
                        value == 0x0C -> {
                            emitParagraph(writer, paragraph, page)
                            page++
                        }
                        value == 0x09 -> paragraph.append('\t')
                        value < 32 -> Unit
                        else -> paragraph.append(value.toChar())
                    }
                }
            }
            emitParagraph(writer, paragraph, page)
        }
    }

    private fun emitParagraph(writer: SectionWriter, paragraph: StringBuilder, page: Int) {
        val text = paragraph.toString().trim()
        paragraph.setLength(0)
        if (text.isNotEmpty()) writer.emit(null, text, page)
    }

    private data class Piece(val fc: Long, val chars: Int, val ansi: Boolean)

    private fun pieces(clx: ByteArray): List<Piece>? {
        var index = 0
        while (index < clx.size && clx[index] == 0x02.toByte()) {
            if (index + 3 > clx.size) return null
            val size = OleCompound.u16(clx, index + 1)
            index += 3 + size
        }
        if (index >= clx.size || clx[index] != 0x01.toByte()) return null
        index += 1
        if (index + 4 > clx.size) return null
        val length = OleCompound.u32(clx, index).toInt()
        index += 4
        if (length < 16 || index + length > clx.size) return null
        if ((length - 4) % 12 != 0) return null
        val count = (length - 4) / 12
        val pcd = index + (count + 1) * 4
        val found = ArrayList<Piece>(count)
        for (piece in 0 until count) {
            val start = OleCompound.u32(clx, index + piece * 4)
            val end = OleCompound.u32(clx, index + (piece + 1) * 4)
            val chars = (end - start).toInt()
            if (chars < 0 || chars > 5_000_000) return null
            val raw = OleCompound.u32(clx, pcd + piece * 8 + 2)
            val ansi = raw and 0x40000000L != 0L
            val fc = if (ansi) (raw and 0x3FFFFFFFL) / 2 else raw and 0x3FFFFFFFL
            found += Piece(fc, chars, ansi)
        }
        return found
    }
}

internal object ExcelBinaryParser {
    fun parse(file: File, writer: SectionWriter) {
        OleCompound.open(file).use { ole ->
            val book = ole.openStream("Workbook") ?: ole.openStream("Book")
                ?: throw ExtractionException(
                    "This file does not contain an Excel workbook stream. The original file was kept.",
                    FileType.XLS,
                )
            if (book.size > 32L * 1024 * 1024) {
                throw ExtractionException(
                    "This spreadsheet is larger than the offline reader can process. The original file was kept.",
                    FileType.XLS,
                )
            }
            val bytes = book.readFully(0, book.size.toInt())
            readWorkbook(bytes, writer)
        }
    }

    private fun readWorkbook(bytes: ByteArray, writer: SectionWriter) {
        val names = ArrayList<String>()
        val shared = ArrayList<String>()
        var offset = 0
        var sheet = "Sheet"
        var sheetIndex = -1
        val header = HashMap<Int, String>()
        val row = HashMap<Int, String>()
        var currentRow = -1
        var rows = 0
        var any = false
        var sawBiff8 = false

        fun flushRow() {
            if (row.isEmpty()) return
            if (header.isEmpty()) {
                header.putAll(row)
                writer.emit(sheet, "Columns: " + header.toSortedMap().values.joinToString(" | "))
            } else {
                val line = buildString {
                    for ((column, value) in row.toSortedMap()) {
                        val name = header[column]?.ifBlank { null } ?: columnName(column)
                        if (isNotEmpty()) append('\n')
                        append(name)
                        append(": ")
                        append(value)
                    }
                }
                writer.emit("$sheet · Row ${currentRow + 1}", line)
            }
            any = true
            row.clear()
        }

        while (offset + 4 <= bytes.size && !writer.stoppedEarly && rows < ExtractBudgets.MAX_SPREADSHEET_ROWS) {
            val type = OleCompound.u16(bytes, offset)
            val length = OleCompound.u16(bytes, offset + 2)
            val start = offset + 4
            if (start + length > bytes.size) break
            when (type) {
                0x002F -> throw ExtractionException(
                    "This spreadsheet is encrypted. The original file was kept, and its cells were not extracted.",
                    FileType.XLS,
                )
                0x0809 -> {
                    val version = OleCompound.u16(bytes, start)
                    val kind = if (length >= 4) OleCompound.u16(bytes, start + 2) else 0
                    if (version == 0x0600) sawBiff8 = true
                    if (kind == 0x0010) {
                        flushRow()
                        header.clear()
                        sheetIndex++
                        sheet = names.getOrNull(sheetIndex) ?: "Sheet ${sheetIndex + 1}"
                        currentRow = -1
                    }
                }
                0x0085 -> names += sheetName(bytes, start, length)
                0x00FC -> readSharedStrings(bytes, start, length, shared)
                0x00FD -> {
                    val cellRow = OleCompound.u16(bytes, start)
                    if (cellRow != currentRow) {
                        flushRow()
                        currentRow = cellRow
                        rows++
                    }
                    val column = OleCompound.u16(bytes, start + 2)
                    val index = OleCompound.u32(bytes, start + 6).toInt()
                    shared.getOrNull(index)?.let { row[column] = it }
                }
                0x0203 -> {
                    val cellRow = OleCompound.u16(bytes, start)
                    if (cellRow != currentRow) {
                        flushRow()
                        currentRow = cellRow
                        rows++
                    }
                    val column = OleCompound.u16(bytes, start + 2)
                    if (start + 14 <= bytes.size) row[column] = formatNumber(java.lang.Double.longBitsToDouble(readLong(bytes, start + 6)))
                }
                0x027E, 0x00BD -> readRk(bytes, start, length, type, row) { cellRow ->
                    if (cellRow != currentRow) {
                        flushRow()
                        currentRow = cellRow
                        rows++
                    }
                }
            }
            offset = start + length
        }
        flushRow()
        if (!sawBiff8) {
            throw ExtractionException(
                "This spreadsheet is older than Excel 97. The original file was kept, and its cells were not extracted.",
                FileType.XLS,
            )
        }
        if (!any) {
            throw ExtractionException(
                "This spreadsheet has no readable cells. The original file was kept.",
                FileType.XLS,
            )
        }
    }

    private fun sheetName(bytes: ByteArray, start: Int, length: Int): String {
        if (length < 8) return "Sheet"
        val count = bytes[start + 6].toInt() and 0xFF
        val wide = bytes[start + 7].toInt() and 0x01 != 0
        return if (wide) {
            String(bytes, start + 8, (count * 2).coerceAtMost(length - 8), Charsets.UTF_16LE)
        } else {
            bytes.copyOfRange(start + 8, (start + 8 + count).coerceAtMost(start + length)).toString(Charsets.ISO_8859_1)
        }
    }

    private fun readSharedStrings(bytes: ByteArray, start: Int, length: Int, shared: MutableList<String>) {
        if (length < 8) return
        var offset = start + 8
        val end = start + length
        val unique = OleCompound.u32(bytes, start + 4).toInt()
        while (shared.size < unique && offset + 3 <= end) {
            val chars = OleCompound.u16(bytes, offset)
            val flags = bytes[offset + 2].toInt() and 0xFF
            offset += 3
            var extra = 0
            if (flags and 0x08 != 0 && offset + 2 <= end) {
                extra += OleCompound.u16(bytes, offset) * 4
                offset += 2
            }
            if (flags and 0x04 != 0 && offset + 4 <= end) {
                extra += OleCompound.u32(bytes, offset).toInt()
                offset += 4
            }
            val wide = flags and 0x01 != 0
            val byteCount = chars * if (wide) 2 else 1
            if (offset + byteCount > end) break
            val text = if (wide) {
                String(bytes, offset, byteCount, Charsets.UTF_16LE)
            } else {
                bytes.copyOfRange(offset, offset + byteCount).toString(Charsets.ISO_8859_1)
            }
            shared += text
            offset += byteCount + extra
        }
    }

    private fun readRk(
        bytes: ByteArray,
        start: Int,
        length: Int,
        type: Int,
        row: HashMap<Int, String>,
        onRow: (Int) -> Unit,
    ) {
        if (length < 10) return
        val cellRow = OleCompound.u16(bytes, start)
        onRow(cellRow)
        if (type == 0x027E) {
            val column = OleCompound.u16(bytes, start + 2)
            row[column] = formatNumber(decodeRk(OleCompound.u32(bytes, start + 6).toInt()))
        } else {
            var column = OleCompound.u16(bytes, start + 2)
            var offset = start + 4
            val last = OleCompound.u16(bytes, start + length - 2)
            while (column <= last && offset + 6 <= start + length - 2) {
                row[column] = formatNumber(decodeRk(OleCompound.u32(bytes, offset + 2).toInt()))
                column++
                offset += 6
            }
        }
    }

    private fun decodeRk(rk: Int): Double {
        val number = if (rk and 0x2 != 0) {
            (rk shr 2).toDouble()
        } else {
            Double.fromBits((rk.toLong() and 0xFFFFFFFCL) shl 32)
        }
        return if (rk and 0x1 != 0) number / 100.0 else number
    }

    private fun formatNumber(value: Double): String {
        val rounded = kotlin.math.round(value)
        return if (kotlin.math.abs(value - rounded) < 0.0000001) rounded.toLong().toString() else value.toString()
    }

    private fun readLong(bytes: ByteArray, offset: Int): Long {
        var value = 0L
        for (index in 0 until 8) value = value or ((bytes[offset + index].toLong() and 0xFF) shl (8 * index))
        return value
    }
}

internal object PowerPointBinaryParser {
    private const val SLIDE = 0x03EE
    private const val TEXT_CHARS = 0x0FA0
    private const val TEXT_BYTES = 0x0FA8
    private const val TEXT_HEADER = 0x0F9F

    fun parse(file: File, writer: SectionWriter) {
        OleCompound.open(file).use { ole ->
            val document = ole.openStream("PowerPoint Document")
                ?: throw ExtractionException(
                    "This file does not contain a PowerPoint document stream. The original file was kept.",
                    FileType.PPT,
                )
            if (document.size > 64L * 1024 * 1024) {
                throw ExtractionException(
                    "This presentation is larger than the offline reader can process. The original file was kept.",
                    FileType.PPT,
                )
            }
            val bytes = document.readFully(0, document.size.toInt())
            val slides = ArrayList<Slide>()
            var current = Slide()
            walk(bytes, 0, bytes.size, 0, onSlide = {
                if (current.hasText()) slides += current
                current = Slide()
            }, onHeader = { current.kind = it }, onText = { text ->
                if (current.kind == 0 && current.title.isBlank()) current.title = text else current.body.appendLine(text)
            })
            if (current.hasText()) slides += current
            if (slides.isEmpty()) {
                throw ExtractionException(
                    "This presentation has no readable slide text. The original file was kept.",
                    FileType.PPT,
                )
            }
            slides.forEachIndexed { index, slide ->
                val title = slide.title.ifBlank { "Slide ${index + 1}" }
                writer.emit(title, slide.body.toString().trim().ifBlank { title }, index + 1)
            }
        }
    }

    private fun walk(
        bytes: ByteArray,
        start: Int,
        end: Int,
        depth: Int,
        onSlide: () -> Unit,
        onHeader: (Int) -> Unit,
        onText: (String) -> Unit,
    ) {
        if (depth > 32) return
        var offset = start
        while (offset + 8 <= end) {
            val version = OleCompound.u16(bytes, offset) and 0x0F
            val type = OleCompound.u16(bytes, offset + 2)
            val length = OleCompound.u32(bytes, offset + 4).toInt()
            val payload = offset + 8
            if (length < 0 || payload + length > end) return
            if (type == SLIDE) onSlide()
            if (version == 0x0F) {
                walk(bytes, payload, payload + length, depth + 1, onSlide, onHeader, onText)
            } else when (type) {
                TEXT_HEADER -> if (length >= 4) onHeader(OleCompound.u32(bytes, payload).toInt())
                TEXT_CHARS -> onText(String(bytes, payload, length, Charsets.UTF_16LE).trim())
                TEXT_BYTES -> onText(bytes.copyOfRange(payload, payload + length).toString(Charsets.ISO_8859_1).trim())
            }
            offset = payload + length
        }
    }

    private class Slide {
        var kind: Int = -1
        var title: String = ""
        val body: StringBuilder = StringBuilder()

        fun hasText(): Boolean = title.isNotBlank() || body.isNotBlank()
    }
}
