package com.example.arkmobile.document.extractors

import com.example.arkmobile.document.DocumentSection
import com.example.arkmobile.document.ExtractionException
import com.example.arkmobile.document.FileType
import com.example.arkmobile.document.SectionSink
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.Charset
import javax.xml.XMLConstants
import javax.xml.parsers.SAXParserFactory

internal fun cp1252(byte: Int): Char = CP1252[byte and 0xFF]

private val CP1252: CharArray = Charset.forName("windows-1252")
    .decode(ByteBuffer.wrap(ByteArray(256) { it.toByte() }))
    .toString()
    .toCharArray()

internal object ExtractBudgets {
    const val MAX_TEXT_CHARS = 3_000_000
    const val MAX_XML_PART_BYTES = 32L * 1024 * 1024
    const val MAX_SHARED_STRING_CHARS = 4_000_000
    const val MAX_SPREADSHEET_ROWS = 100_000
    const val MAX_OLE_RECORD_BYTES = 8 * 1024 * 1024
}

/**
 * Writes sections until the offline text budget is spent, then records one limit note.
 */
internal class SectionWriter(private val sink: SectionSink) {
    private var index = 1
    private var chars = 0
    private var notedLimit = false
    var stoppedEarly: Boolean = false
        private set

    fun emit(heading: String?, content: String, page: Int? = null): Boolean {
        if (stoppedEarly) return false
        val text = content.trim()
        if (text.isEmpty()) return true
        val room = ExtractBudgets.MAX_TEXT_CHARS - chars
        if (room <= 0) {
            noteLimit()
            return false
        }
        val body = if (text.length > room) {
            stoppedEarly = true
            text.take(room)
        } else {
            text
        }
        chars += body.length
        sink.emit(
            DocumentSection(
                sectionIndex = index++,
                heading = heading?.take(160),
                pageNumber = page,
                content = body,
            ),
        )
        if (stoppedEarly) noteLimit()
        return !stoppedEarly
    }

    private fun noteLimit() {
        stoppedEarly = true
        if (notedLimit) return
        notedLimit = true
        sink.emit(
            DocumentSection(
                sectionIndex = index++,
                heading = "Extraction limit",
                content = "Extraction stopped before the end of the file because it exceeded the offline index limit.",
            ),
        )
    }
}

internal object XmlSafety {
    fun parse(input: InputStream, handler: DefaultHandler) {
        val factory = SAXParserFactory.newInstance()
        factory.isNamespaceAware = true
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
        factory.setFeature("http://xml.org/sax/features/external-general-entities", false)
        factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false)
        val reader = factory.newSAXParser().xmlReader
        reader.contentHandler = handler
        reader.parse(InputSource(input))
    }
}

internal class BoundedInputStream(
    private val source: InputStream,
    private val limit: Long,
    private val fileType: FileType,
    private val what: String,
) : InputStream() {
    private var readBytes = 0L

    override fun read(): Int {
        val value = source.read()
        if (value >= 0) count(1)
        return value
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val count = source.read(buffer, offset, length)
        if (count > 0) count(count.toLong())
        return count
    }

    private fun count(count: Long) {
        readBytes += count
        if (readBytes > limit) {
            throw ExtractionException(
                "$what is larger than the offline reader can process. The original file was kept.",
                fileType,
            )
        }
    }
}
