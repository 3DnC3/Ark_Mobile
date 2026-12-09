package com.example.arkmobile.document.extractors

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.util.zip.Inflater
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.math.min

/**
 * Reads PDF text page by page from a [RandomAccessFile].
 * Object bodies are seeked from the xref table. The file is never copied into one byte array.
 *
 * Literal and hex strings in content streams are decoded. Encrypted files fail with a clear error.
 * Custom CID fonts without a ToUnicode map can yield empty page text; the page number is still kept.
 */
object PdfStreamExtractor {

    const val MAX_STREAM_BYTES = 4 * 1024 * 1024

    data class Summary(val pageCount: Int)

    suspend fun read(file: File, onPage: (pageNumber: Int, text: String) -> Unit): Result<Summary> =
        withContext(Dispatchers.IO) {
            val context = currentCoroutineContext()
            val checkCancellation = { context.ensureActive() }
            RandomAccessFile(file, "r").use { raf ->
                val source = FileSource(raf)
                try {
                checkCancellation()
                val session = PdfSession(source, checkCancellation)
                session.open()
                var count = 0
                session.forEachPage { text ->
                    checkCancellation()
                    count += 1
                    onPage(count, text)
                }
                    if (count == 0) {
                        Result.failure(IllegalStateException("PDF has no pages."))
                    } else {
                        Result.success(Summary(count))
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Result.failure(IllegalStateException(e.message ?: "Unreadable PDF", e))
                }
            }
        }
}

private interface SeekSource {
    fun size(): Long
    fun position(): Long
    fun seek(position: Long)
    fun read(): Int
    fun readFully(buffer: ByteArray, offset: Int, length: Int)
}

private class FileSource(private val raf: RandomAccessFile) : SeekSource {
    override fun size(): Long = raf.length()
    override fun position(): Long = raf.filePointer
    override fun seek(position: Long) = raf.seek(position)
    override fun read(): Int = raf.read()
    override fun readFully(buffer: ByteArray, offset: Int, length: Int) {
        var written = 0
        while (written < length) {
            val n = raf.read(buffer, offset + written, length - written)
            if (n < 0) throw IllegalStateException("PDF ended before a stream or object finished.")
            written += n
        }
    }
}

private class BytesSource(private val data: ByteArray) : SeekSource {
    private var index = 0
    override fun size(): Long = data.size.toLong()
    override fun position(): Long = index.toLong()
    override fun seek(position: Long) {
        index = position.toInt().coerceIn(0, data.size)
    }
    override fun read(): Int = if (index >= data.size) -1 else data[index++].toInt() and 0xFF
    override fun readFully(buffer: ByteArray, offset: Int, length: Int) {
        if ((index + length) > data.size) {
            throw IllegalStateException("PDF object stream ended early.")
        }
        data.copyInto(buffer, offset, index, index + length)
        index += length
    }
}

private sealed class PdfValue
private data class PdfDict(val entries: Map<String, PdfValue>) : PdfValue()
private data class PdfArray(val items: List<PdfValue>) : PdfValue()
private data class PdfName(val value: String) : PdfValue()
private data class PdfNum(val value: Double) : PdfValue()
private data class PdfRef(val id: Int, val generation: Int) : PdfValue()
private data class PdfStr(val value: String) : PdfValue()
private data class PdfStream(
    val dict: PdfDict,
    val bytes: ByteArray,
    val tooLarge: Boolean,
) : PdfValue() {
    override fun equals(other: Any?): Boolean =
        (other is PdfStream) && (dict == other.dict) && (bytes.contentEquals(other.bytes)) && (tooLarge == other.tooLarge)

    override fun hashCode(): Int {
        var result = dict.hashCode()
        result = 31 * result + bytes.contentHashCode()
        result = 31 * result + tooLarge.hashCode()
        return result
    }
}
private object PdfNull : PdfValue()
private object PdfBoolTrue : PdfValue()
private object PdfBoolFalse : PdfValue()

private data class XrefEntry(val type: Int, val field2: Long, val field3: Int)

private class PdfSession(
    private val source: SeekSource,
    private val checkCancellation: () -> Unit,
) {
    private val xref = HashMap<Int, XrefEntry>()
    private val cache = HashMap<Int, PdfValue>()
    private var trailer = PdfDict(emptyMap())
    private var cachedObjStmId = -1
    private var cachedObjStm: ObjStm? = null

    fun open() {
        if (!hasPdfHeader()) {
            throw IllegalStateException("Not a PDF file: missing %PDF header.")
        }
        val start = findStartXref()
        readXref(start, overrideExisting = true)
        if (trailer.entries.containsKey("Encrypt")) {
            throw IllegalStateException("This PDF is encrypted and cannot be read offline.")
        }
        if (trailer.entries["Root"] == null) {
            throw IllegalStateException("PDF trailer is missing /Root.")
        }
    }

    fun forEachPage(onText: (String) -> Unit) {
        val root = resolveDict(trailer.entries.getValue("Root"), "catalog")
        val pages = root.entries["Pages"] ?: throw IllegalStateException("PDF catalog is missing /Pages.")
        walkPages(resolveDict(pages, "page tree"), onText, depth = 0)
    }

    private fun walkPages(node: PdfDict, onText: (String) -> Unit, depth: Int) {
        if (depth > 40) throw IllegalStateException("PDF page tree is too deep.")
        val type = node.name("Type")
        val kids = node.entries["Kids"]
        checkCancellation()
        if (type == "Page" || (kids == null && node.entries.containsKey("Contents"))) {
            onText(pageText(node))
            return
        }
        if (kids == null) return
        val array = resolve(kids) as? PdfArray
            ?: throw IllegalStateException("PDF /Kids is not an array.")
        for (kid in array.items) {
            walkPages(resolveDict(kid, "page"), onText, depth + 1)
        }
    }

    private fun pageText(page: PdfDict): String {
        val contents = page.entries["Contents"] ?: return ""
        val pieces = ArrayList<String>(2)
        collectContent(contents, pieces)
        return pieces.joinToString("").trim()
    }

    private fun collectContent(value: PdfValue, into: MutableList<String>) {
        when (val resolved = resolve(value)) {
            is PdfArray -> resolved.items.forEach { collectContent(it, into) }
            is PdfStream -> into += decodeContent(resolved)
            else -> Unit
        }
    }

    private fun decodeContent(stream: PdfStream): String {
        if (stream.tooLarge) return "[content stream too large to extract safely] "
        return try {
            checkCancellation()
            extractShownText(decodeFilters(stream, checkCancellation), checkCancellation)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            "[could not decode this page: ${e.message}] "
        }
    }

    private fun readXref(offset: Long, overrideExisting: Boolean) {
        source.seek(offset)
        skipWs()
        if (peekKeyword("xref")) {
            expectKeyword("xref")
            while (true) {
                skipWs()
                if (peekKeyword("trailer")) break
                val start = readInt()
                val count = readInt()
                repeat(count) { index ->
                    val entryOffset = readLong()
                    val generation = readInt()
                    skipWs()
                    val flag = source.read()
                    if (flag < 0) throw IllegalStateException("PDF xref table ended early.")
                    val id = start + index
                    if (flag == 'n'.code && (overrideExisting || !xref.containsKey(id))) {
                        xref[id] = XrefEntry(1, entryOffset, generation)
                    }
                }
            }
            expectKeyword("trailer")
            val dict = parseDictionary()
            if (trailer.entries.isEmpty() || overrideExisting) {
                trailer = dict
            }
            val prev = dict.num("Prev")?.toLong()
            prev?.let { readXref(it, overrideExisting = false) }
        } else {
            val stream = parseIndirectObject() as? PdfStream
                ?: throw IllegalStateException("PDF cross-reference is not a table or a stream.")
            applyXrefStream(stream, overrideExisting)
            if (trailer.entries.isEmpty() || overrideExisting) trailer = stream.dict
            val prev = stream.dict.num("Prev")?.toLong()
            prev?.let { readXref(it, overrideExisting = false) }
        }
    }

    private fun applyXrefStream(stream: PdfStream, overrideExisting: Boolean) {
        val widths = (stream.dict.entries["W"] as? PdfArray)?.items?.map {
            (it as? PdfNum)?.value?.toInt() ?: 0
        } ?: throw IllegalStateException("PDF xref stream is missing /W.")
        if (widths.size < 3) throw IllegalStateException("PDF xref /W must have 3 widths.")
        val size = stream.dict.num("Size")?.toInt()
            ?: throw IllegalStateException("PDF xref stream is missing /Size.")
        val index = stream.dict.entries["Index"] as? PdfArray
        val subsections = if (index == null) {
            listOf(0 to size)
        } else {
            val nums = index.items.map { (it as PdfNum).value.toInt() }
            nums.asSequence().chunked(2).map { it[0] to it[1] }.toList()
        }
        val data = decodeFilters(stream, checkCancellation)
        var cursor = 0
        val width = widths[0] + widths[1] + widths[2]
        for ((start, count) in subsections) {
            for (i in 0 until count) {
                if (cursor + width > data.size) {
                    throw IllegalStateException("PDF xref stream is truncated.")
                }
                val type = if (widths[0] == 0) 1 else readBe(data, cursor, widths[0]).toInt()
                val field2 = readBe(data, cursor + widths[0], widths[1])
                val field3 = readBe(data, cursor + widths[0] + widths[1], widths[2]).toInt()
                cursor += width
                val id = start + i
                if (type != 0 && (overrideExisting || !xref.containsKey(id))) {
                    xref[id] = XrefEntry(type, field2, field3)
                }
            }
        }
    }

    private fun readObject(id: Int): PdfValue {
        cache[id]?.let { return it }
        val entry = xref[id] ?: throw IllegalStateException("PDF is missing object $id.")
        val value = when (entry.type) {
            1 -> {
                source.seek(entry.field2)
                skipWs()
                parseIndirectObject()
            }
            2 -> objectFromStream(entry.field2.toInt(), entry.field3)
            else -> throw IllegalStateException("PDF object $id is not in use.")
        }
        if (value !is PdfStream || value.bytes.size <= 256 * 1024) {
            cache[id] = value
        }
        return value
    }

    private fun objectFromStream(streamId: Int, index: Int): PdfValue {
        val objStm = loadObjStm(streamId)
        if (index !in objStm.offsets.indices) {
            throw IllegalStateException("PDF object stream index $index is out of range.")
        }
        val start = objStm.first + objStm.offsets[index]
        val slice = objStm.data.copyOfRange(start, objStm.data.size)
        return PdfCursor(BytesSource(slice)).parseValue()
    }

    private fun loadObjStm(id: Int): ObjStm {
        if (cachedObjStmId == id && cachedObjStm != null) return cachedObjStm!!
        val stream = readObject(id) as? PdfStream
            ?: throw IllegalStateException("PDF object stream $id is not a stream.")
        val count = stream.dict.num("N")?.toInt()
            ?: throw IllegalStateException("PDF object stream is missing /N.")
        val first = stream.dict.num("First")?.toInt()
            ?: throw IllegalStateException("PDF object stream is missing /First.")
        if (first < 0 || first > PdfStreamExtractor.MAX_STREAM_BYTES) {
            throw IllegalStateException("PDF object stream header is too large.")
        }
        val data = decodeFilters(stream, checkCancellation)
        if (first > data.size) throw IllegalStateException("PDF object stream header is outside the stream.")
        val header = String(data, 0, first, Charsets.ISO_8859_1).trim().split(Regex("\\s+"))
        if (header.size < count * 2) {
            throw IllegalStateException("PDF object stream index is truncated.")
        }
        val offsets = IntArray(count) { header[it * 2 + 1].toInt() }
        val objStm = ObjStm(first, offsets, data)
        cachedObjStmId = id
        cachedObjStm = objStm
        return objStm
    }

    private fun resolve(value: PdfValue): PdfValue {
        return if (value is PdfRef) readObject(value.id) else value
    }

    private fun resolveDict(value: PdfValue, label: String): PdfDict {
        return resolve(value) as? PdfDict
            ?: throw IllegalStateException("PDF $label is not a dictionary.")
    }

    private fun parseIndirectObject(): PdfValue {
        readInt()
        readInt()
        expectKeyword("obj")
        val value = parseValue()
        val resolved = if (value is PdfDict) {
            skipWs()
            if (peekKeyword("stream")) parseStream(value) else value
        } else {
            value
        }
        skipWs()
        if (peekKeyword("endobj")) expectKeyword("endobj")
        return resolved
    }

    private fun parseValue(): PdfValue = PdfCursor(source).parseValue()
    private fun parseDictionary(): PdfDict = PdfCursor(source).parseDictionary()

    private fun parseStream(dict: PdfDict): PdfStream {
        expectKeyword("stream")
        val marker = source.read()
        if (marker == '\r'.code) {
            if (source.read() != '\n'.code) {
                source.seek(source.position() - 1)
            }
        } else if (marker != '\n'.code && marker >= 0) {
            source.seek(source.position() - 1)
        }
        val dataStart = source.position()
        val length = streamLength(dict)
        if (length > PdfStreamExtractor.MAX_STREAM_BYTES) {
            val target = dataStart + length
            if (target <= source.size()) source.seek(target)
            skipWs()
            if (peekKeyword("endstream")) expectKeyword("endstream")
            return PdfStream(dict, ByteArray(0), tooLarge = true)
        }
        val bytes = ByteArray(length.toInt())
        if (length > 0) source.readFully(bytes, 0, bytes.size)
        skipWs()
        expectKeyword("endstream")
        return PdfStream(dict, bytes, tooLarge = false)
    }

    private fun streamLength(dict: PdfDict): Long {
        val saved = source.position()
        val raw = dict.entries["Length"] ?: throw IllegalStateException("PDF stream is missing /Length.")
        val resolved = resolve(raw)
        source.seek(saved)
        return (resolved as? PdfNum)?.value?.toLong()
            ?: throw IllegalStateException("PDF stream /Length is not a number.")
    }

    private fun hasPdfHeader(): Boolean {
        val window = min(source.size(), 1024L).toInt()
        if (window < 5) return false
        val bytes = ByteArray(window)
        source.seek(0)
        source.readFully(bytes, 0, window)
        return String(bytes, Charsets.ISO_8859_1).contains("%PDF")
    }

    private fun findStartXref(): Long {
        val tailLen = min(source.size(), 65_536L).toInt()
        val tail = ByteArray(tailLen)
        source.seek(source.size() - tailLen)
        source.readFully(tail, 0, tailLen)
        val text = String(tail, Charsets.ISO_8859_1)
        val at = text.lastIndexOf("startxref")
        if (at < 0) throw IllegalStateException("PDF is missing startxref. The file may be truncated.")
        val digits = text.substring(at + "startxref".length).trimStart().takeWhile { it.isDigit() }
        if (digits.isEmpty()) throw IllegalStateException("PDF startxref offset is missing.")
        return digits.toLong()
    }

    private fun skipWs() {
        while (true) {
            val b = source.read()
            if (b < 0) return
            if (b == '%'.code) {
                while (true) {
                    val n = source.read()
                    if (n < 0 || n == '\n'.code || n == '\r'.code) break
                }
                continue
            }
            if (b != ' '.code && b != '\n'.code && b != '\r'.code && b != '\t'.code && b != 0) {
                source.seek(source.position() - 1)
                return
            }
        }
    }

    private fun peekKeyword(word: String): Boolean {
        val saved = source.position()
        skipWs()
        val chars = ByteArray(word.length)
        var ok = true
        for (i in word.indices) {
            val b = source.read()
            if (b < 0 || b != word[i].code) {
                ok = false
                break
            }
            chars[i] = b.toByte()
        }
        source.seek(saved)
        return ok
    }

    private fun expectKeyword(word: String) {
        skipWs()
        for (ch in word) {
            val b = source.read()
            if (b != ch.code) {
                throw IllegalStateException("PDF expected '$word'.")
            }
        }
    }

    private fun readInt(): Int = readLong().toInt()

    private fun readLong(): Long {
        skipWs()
        val sb = StringBuilder()
        while (true) {
            val b = source.read()
            if (b < 0) break
            if (b < '0'.code || b > '9'.code) {
                source.seek(source.position() - 1)
                break
            }
            sb.append(b.toChar())
        }
        if (sb.isEmpty()) throw IllegalStateException("PDF expected a number.")
        return sb.toString().toLong()
    }
}

private class ObjStm(val first: Int, val offsets: IntArray, val data: ByteArray)

private class PdfCursor(private val source: SeekSource) {
    fun parseValue(): PdfValue {
        skipWs()
        val b = peek()
        return when {
            b < 0 -> PdfNull
            b == '<'.code -> {
                source.read()
                if (peek() == '<'.code) {
                    source.read()
                    parseDictionaryBody()
                } else {
                    PdfStr(readHexString())
                }
            }
            b == '['.code -> {
                source.read()
                parseArrayBody()
            }
            b == '('.code -> {
                source.read()
                PdfStr(readLiteralString())
            }
            b == '/'.code -> {
                source.read()
                PdfName(readName())
            }
            b == '+'.code || b == '-'.code || b == '.'.code || (b in '0'.code..'9'.code) -> parseNumberOrRef()
            else -> when (readKeyword()) {
                "true" -> PdfBoolTrue
                "false" -> PdfBoolFalse
                "null" -> PdfNull
                else -> PdfNull
            }
        }
    }

    fun parseDictionary(): PdfDict {
        skipWs()
        expect('<')
        expect('<')
        return parseDictionaryBody()
    }

    private fun parseDictionaryBody(): PdfDict {
        val map = LinkedHashMap<String, PdfValue>()
        while (true) {
            skipWs()
            val b = peek()
            if (b < 0 || b == '>'.code) {
                expect('>')
                expect('>')
                break
            }
            if (b != '/'.code) throw IllegalStateException("PDF dictionary key is not a name.")
            source.read()
            val key = readName()
            map[key] = parseValue()
        }
        return PdfDict(map)
    }

    private fun parseArrayBody(): PdfArray {
        val items = ArrayList<PdfValue>()
        while (true) {
            skipWs()
            if (peek() == ']'.code) {
                source.read()
                break
            }
            if (peek() < 0) throw IllegalStateException("PDF array ended early.")
            items += parseValue()
        }
        return PdfArray(items)
    }

    private fun parseNumberOrRef(): PdfValue {
        val first = readRawNumber()
        val saved = source.position()
        skipWs()
        val next = peek()
        if (next in '0'.code..'9'.code) {
            val second = readRawNumber()
            val after = source.position()
            skipWs()
            if (peek() == 'R'.code) {
                source.read()
                return PdfRef(first.toInt(), second.toInt())
            }
            source.seek(after)
            source.seek(saved)
            return PdfNum(first)
        }
        source.seek(saved)
        return PdfNum(first)
    }

    private fun readRawNumber(): Double {
        val sb = StringBuilder()
        while (true) {
            val b = peek()
            if (b < 0) break
            val ch = b.toChar()
            if (ch.isDigit() || ch == '+' || ch == '-' || ch == '.') {
                sb.append(ch)
                source.read()
            } else {
                break
            }
        }
        return sb.toString().toDouble()
    }

    private fun readName(): String {
        val sb = StringBuilder()
        while (true) {
            val b = peek()
            if (b < 0 || isDelimiter(b)) break
            source.read()
            if (b == '#'.code) {
                val hi = source.read()
                val lo = source.read()
                if (hi >= 0 && lo >= 0) {
                    val hex = "${hi.toChar()}${lo.toChar()}"
                    sb.append(hex.toInt(16).toChar())
                }
            } else {
                sb.append(b.toChar())
            }
        }
        return sb.toString()
    }

    private fun readLiteralString(): String {
        val out = ByteArrayOutputStream()
        var depth = 1
        while (depth > 0) {
            val b = source.read()
            if (b < 0) throw IllegalStateException("PDF string ended early.")
            if (b == '\\'.code) {
                when (val esc = source.read()) {
                    'n'.code -> out.write('\n'.code)
                    'r'.code -> out.write('\r'.code)
                    't'.code -> out.write('\t'.code)
                    'b'.code -> out.write('\b'.code)
                    'f'.code -> out.write('\u000C'.code)
                    '('.code -> out.write('('.code)
                    ')'.code -> out.write(')'.code)
                    '\\'.code -> out.write('\\'.code)
                    '\n'.code -> Unit
                    '\r'.code -> if (peek() == '\n'.code) source.read()
                    else -> {
                        if (esc in '0'.code..'7'.code) {
                            var value = esc - '0'.code
                            repeat(2) {
                                val digit = peek()
                                if (digit !in '0'.code..'7'.code) return@repeat
                                source.read()
                                value = value * 8 + (digit - '0'.code)
                            }
                            out.write(value)
                        } else if (esc >= 0) {
                            out.write(esc)
                        }
                    }
                }
            } else if (b == '('.code) {
                depth += 1
                out.write(b)
            } else if (b == ')'.code) {
                depth -= 1
                if (depth > 0) out.write(b)
            } else {
                out.write(b)
            }
        }
        return decodePdfString(out.toByteArray())
    }

    private fun readHexString(): String {
        val hex = StringBuilder()
        while (true) {
            val b = source.read()
            if (b < 0) throw IllegalStateException("PDF hex string ended early.")
            if (b == '>'.code) break
            if (!b.toChar().isWhitespace()) hex.append(b.toChar())
        }
        if (hex.length % 2 == 1) hex.append('0')
        val bytes = ByteArray(hex.length / 2)
        for (i in bytes.indices) {
            bytes[i] = hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
        return decodePdfString(bytes)
    }

    private fun readKeyword(): String {
        val sb = StringBuilder()
        while (true) {
            val b = peek()
            if (b < 0 || isDelimiter(b)) break
            sb.append(source.read().toChar())
        }
        return sb.toString()
    }

    private fun skipWs() {
        while (true) {
            val b = source.read()
            if (b < 0) return
            if (b == '%'.code) {
                while (true) {
                    val n = source.read()
                    if (n < 0 || n == '\n'.code || n == '\r'.code) break
                }
                continue
            }
            if (b != ' '.code && b != '\n'.code && b != '\r'.code && b != '\t'.code && b != 0) {
                source.seek(source.position() - 1)
                return
            }
        }
    }

    private fun peek(): Int {
        val b = source.read()
        if (b >= 0) source.seek(source.position() - 1)
        return b
    }

    private fun expect(ch: Char) {
        val b = source.read()
        if (b != ch.code) throw IllegalStateException("PDF expected '$ch'.")
    }

    private fun isDelimiter(b: Int): Boolean {
        return b <= 32 || b == '%'.code || b == '('.code || b == ')'.code ||
            b == '<'.code || b == '>'.code || b == '['.code || b == ']'.code ||
            b == '{'.code || b == '}'.code || b == '/'.code
    }
}

private fun PdfDict.name(key: String): String? = (entries[key] as? PdfName)?.value
private fun PdfDict.num(key: String): Double? = (entries[key] as? PdfNum)?.value

private fun decodeFilters(stream: PdfStream, checkCancellation: () -> Unit): ByteArray {
    val filter = stream.dict.entries["Filter"] ?: return stream.bytes
    val name = when (filter) {
        is PdfName -> filter.value
        is PdfArray -> (filter.items.singleOrNull() as? PdfName)?.value
        else -> null
    }
    return when (name) {
        null -> stream.bytes
        "FlateDecode" -> inflateCapped(stream.bytes, checkCancellation)
        else -> throw IllegalStateException("Unsupported PDF filter /$name.")
    }
}

private fun inflateCapped(input: ByteArray, checkCancellation: () -> Unit): ByteArray {
    val cap = PdfStreamExtractor.MAX_STREAM_BYTES
    val inflater = Inflater()
    inflater.setInput(input)
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    try {
        while (!inflater.finished()) {
            checkCancellation()
            val n = inflater.inflate(buffer)
            if (n == 0) {
                when {
                    inflater.finished() -> break
                    inflater.needsInput() || inflater.needsDictionary() -> break
                    else -> throw IllegalStateException("PDF deflate stream made no progress.")
                }
            } else {
                if (out.size() + n > cap) {
                    throw IllegalStateException("Decompressed PDF stream exceeds $cap bytes.")
                }
                out.write(buffer, 0, n)
            }
        }
    } finally {
        inflater.end()
    }
    return out.toByteArray()
}

private fun readBe(data: ByteArray, offset: Int, width: Int): Long {
    var value = 0L
    for (i in 0 until width) {
        value = (value shl 8) or (data[offset + i].toLong() and 0xFF)
    }
    return value
}

private fun decodePdfString(bytes: ByteArray): String {
    if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
        return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
    }
    return String(bytes, Charsets.ISO_8859_1)
}

private fun extractShownText(data: ByteArray, checkCancellation: () -> Unit): String {
    val text = StringBuilder()
    var i = 0
    var lastString: String? = null
    var lastArray: List<String>? = null

    fun appendShown(value: String) {
        if (value.isEmpty()) return
        if (text.isNotEmpty() && !text.last().isWhitespace() && !value.first().isWhitespace()) {
            text.append(' ')
        }
        text.append(value)
    }

    while (i < data.size) {
        if ((i and 0x3FFF) == 0) checkCancellation()
        val iterationStart = i
        val b = data[i].toInt() and 0xFF
        when {
            b == '%'.code -> {
                while (i < data.size && data[i] != '\n'.code.toByte() && data[i] != '\r'.code.toByte()) i++
            }
            b <= 32 -> i++
            b == '('.code -> {
                val parsed = readContentLiteral(data, i, checkCancellation)
                lastString = parsed.first
                lastArray = null
                i = parsed.second
            }
            b == '<'.code && (i + 1 >= data.size || data[i + 1] != '<'.code.toByte()) -> {
                val parsed = readContentHex(data, i + 1, checkCancellation)
                lastString = parsed.first
                lastArray = null
                i = parsed.second
            }
            b == '['.code -> {
                val parsed = readContentArray(data, i + 1, checkCancellation)
                lastArray = parsed.first
                lastString = null
                i = parsed.second
            }
            b == '/'.code -> {
                i++
                while (i < data.size && !isContentDelimiter(data[i].toInt() and 0xFF)) i++
            }
            b == ']'.code || b == '>'.code -> i++
            b == ')'.code || b == '{'.code || b == '}'.code ->
                throw IllegalStateException("Unexpected PDF content delimiter '${b.toChar()}' at byte $i.")
            else -> {
                val start = i
                if (isContentDelimiter(b)) {
                    throw IllegalStateException("Unexpected PDF content delimiter '${b.toChar()}' at byte $i.")
                }
                if (b == '+'.code || b == '-'.code || b == '.'.code || b in '0'.code..'9'.code) {
                    i++
                    while (i < data.size) {
                        val c = data[i].toInt() and 0xFF
                        if (c.isDigitCode() || c == '.'.code) i++ else break
                    }
                } else {
                    while (i < data.size && !isContentDelimiter(data[i].toInt() and 0xFF)) i++
                    when (String(data, start, i - start, Charsets.ISO_8859_1)) {
                        "Tj", "'", "\"" -> lastString?.let { appendShown(it) }
                        "TJ" -> lastArray?.forEach { appendShown(it) }
                    }
                }
            }
        }
        if (i <= iterationStart) {
            throw IllegalStateException("PDF content parser made no progress at byte $i.")
        }
    }
    return text.toString()
}

private fun readContentLiteral(
    data: ByteArray,
    start: Int,
    checkCancellation: () -> Unit,
): Pair<String, Int> {
    val out = ByteArrayOutputStream()
    var i = start + 1
    var depth = 1
    while (i < data.size && depth > 0) {
        if (((i - start) and 0x3FFF) == 0) checkCancellation()
        val b = data[i].toInt() and 0xFF
        if (b == '\\'.code && i + 1 < data.size) {
            val esc = data[i + 1].toInt() and 0xFF
            i += 2
            when (esc) {
                'n'.code -> out.write('\n'.code)
                'r'.code -> out.write('\r'.code)
                't'.code -> out.write('\t'.code)
                '('.code -> out.write('('.code)
                ')'.code -> out.write(')'.code)
                '\\'.code -> out.write('\\'.code)
                else -> {
                    if (esc in '0'.code..'7'.code) {
                        var value = esc - '0'.code
                        var digits = 1
                        while (digits < 3 && i < data.size) {
                            val digit = data[i].toInt() and 0xFF
                            if (digit !in '0'.code..'7'.code) break
                            value = value * 8 + (digit - '0'.code)
                            i++
                            digits++
                        }
                        out.write(value)
                    } else {
                        out.write(esc)
                    }
                }
            }
        } else if (b == '('.code) {
            depth += 1
            out.write(b)
            i++
        } else if (b == ')'.code) {
            depth -= 1
            if (depth > 0) out.write(b)
            i++
        } else {
            out.write(b)
            i++
        }
    }
    return decodePdfString(out.toByteArray()) to i
}

private fun readContentHex(data: ByteArray, start: Int, checkCancellation: () -> Unit): Pair<String, Int> {
    val hex = StringBuilder()
    var i = start
    while (i < data.size) {
        if (((i - start) and 0x3FFF) == 0) checkCancellation()
        val b = data[i].toInt() and 0xFF
        if (b == '>'.code) {
            i++
            break
        }
        if (b > 32) hex.append(b.toChar())
        i++
    }
    if (hex.length % 2 == 1) hex.append('0')
    val bytes = ByteArray(hex.length / 2) { index ->
        hex.substring(index * 2, index * 2 + 2).toInt(16).toByte()
    }
    return decodePdfString(bytes) to i
}

private fun readContentArray(data: ByteArray, start: Int, checkCancellation: () -> Unit): Pair<List<String>, Int> {
    val strings = ArrayList<String>()
    var i = start
    while (i < data.size) {
        checkCancellation()
        when (data[i].toInt() and 0xFF) {
            ']'.code -> return strings to (i + 1)
            '('.code -> {
                val parsed = readContentLiteral(data, i, checkCancellation)
                strings += parsed.first
                i = parsed.second
            }
            '<'.code -> {
                val parsed = readContentHex(data, i + 1, checkCancellation)
                strings += parsed.first
                i = parsed.second
            }
            else -> i++
        }
    }
    return strings to i
}

private fun isContentDelimiter(b: Int): Boolean {
    return b <= 32 || b == '%'.code || b == '('.code || b == ')'.code ||
        b == '<'.code || b == '>'.code || b == '['.code || b == ']'.code ||
        b == '{'.code || b == '}'.code || b == '/'.code
}

private fun Int.isDigitCode(): Boolean = this in '0'.code..'9'.code
