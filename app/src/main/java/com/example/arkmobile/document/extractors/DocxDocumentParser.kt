package com.example.arkmobile.document.extractors

import com.example.arkmobile.document.DocumentSection
import com.example.arkmobile.document.ExtractionException
import com.example.arkmobile.document.FileType
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler
import java.io.InputStream
import java.util.zip.ZipInputStream
import javax.xml.XMLConstants
import javax.xml.parsers.SAXParserFactory

/**
 * Streams word/document.xml out of a DOCX zip. Headings start a new section.
 * The zip entry is parsed with SAX, so the package is not loaded into one byte array.
 */
object DocxDocumentParser {

    private const val MIN_WORDS = 300
    private const val TARGET_WORDS = 450
    private const val MAX_WORDS = 600

    private fun wordCount(text: CharSequence): Int {
        var count = 0
        var inWord = false
        for (index in text.indices) {
            if (text[index].isWhitespace()) {
                inWord = false
            } else if (!inWord) {
                count += 1
                inWord = true
            }
        }
        return count
    }

    fun parse(input: InputStream, onSection: (DocumentSection) -> Unit): Result<Int> {
        return try {
            ZipInputStream(input).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    if (entry.name == "word/document.xml") {
                        val count = parseDocumentXml(zip, onSection)
                        return Result.success(count)
                    }
                    entry = zip.nextEntry
                }
            }
            Result.failure(
                ExtractionException(
                    "Invalid DOCX: word/document.xml was not found in the package.",
                    FileType.DOCX,
                ),
            )
        } catch (e: ExtractionException) {
            Result.failure(e)
        } catch (e: Exception) {
            Result.failure(
                ExtractionException(
                    "This DOCX file is corrupted or is not a Word package: ${e.message}",
                    FileType.DOCX,
                    e,
                ),
            )
        }
    }

    private fun parseDocumentXml(input: InputStream, onSection: (DocumentSection) -> Unit): Int {
        val handler = DocxHandler(onSection)
        val factory = SAXParserFactory.newInstance()
        factory.isNamespaceAware = true
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
        factory.setFeature("http://xml.org/sax/features/external-general-entities", false)
        factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false)
        val reader = factory.newSAXParser().xmlReader
        reader.contentHandler = handler
        reader.parse(InputSource(input))
        handler.finish()
        if (handler.sectionCount == 0) {
            throw ExtractionException("DOCX file contains no readable text.", FileType.DOCX)
        }
        return handler.sectionCount
    }

    private class DocxHandler(
        private val onSection: (DocumentSection) -> Unit,
    ) : DefaultHandler() {
        private val paragraph = StringBuilder()
        private val body = StringBuilder()
        private val characters = StringBuilder()
        private var inText = false
        private var headingStyle: String? = null
        private var currentHeading: String? = null
        private var sectionIndex = 1
        var sectionCount: Int = 0
            private set

        override fun startElement(
            uri: String,
            localName: String,
            qName: String,
            attributes: Attributes,
        ) {
            characters.setLength(0)
            when (xmlName(localName, qName)) {
                "p" -> {
                    headingStyle = null
                    paragraph.setLength(0)
                }
                "pStyle" -> {
                    val style = attributes.getValue("val") ?: attribute(attributes, "val")
                    if (style != null &&
                        (style.contains("Heading", ignoreCase = true) || style.equals("Title", ignoreCase = true))
                    ) {
                        headingStyle = style
                    }
                }
                "t" -> inText = true
            }
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            if (inText) {
                characters.append(ch, start, length)
            }
        }

        override fun endElement(uri: String, localName: String, qName: String) {
            when (xmlName(localName, qName)) {
                "t" -> {
                    paragraph.append(characters)
                    inText = false
                }
                "p" -> finishParagraph()
            }
        }

        fun finish() {
            flush(clearHeading = true)
        }

        private fun finishParagraph() {
            val text = paragraph.toString()
            if (headingStyle != null) {
                flush(clearHeading = false)
                currentHeading = text.trim().ifBlank { null }
            } else {
                val currentWords = wordCount(body)
                val additionWords = wordCount(text)
                if (body.isNotEmpty() &&
                    currentWords >= MIN_WORDS &&
                    currentWords + additionWords > MAX_WORDS
                ) {
                    flush(clearHeading = false)
                }
                body.append(text).append('\n')
                if (wordCount(body) >= TARGET_WORDS) {
                    flush(clearHeading = false)
                }
            }
        }

        private fun flush(clearHeading: Boolean) {
            val content = body.toString().trim()
            body.setLength(0)
            if (content.isEmpty() && currentHeading.isNullOrBlank()) {
                if (clearHeading) currentHeading = null
                return
            }
            val sectionContent = content.ifEmpty { currentHeading.orEmpty() }
            onSection(
                DocumentSection(
                    sectionIndex = sectionIndex,
                    heading = currentHeading,
                    pageNumber = null,
                    content = sectionContent,
                ),
            )
            sectionIndex += 1
            sectionCount += 1
            if (clearHeading) currentHeading = null
        }

        private fun xmlName(localName: String, qName: String): String {
            return localName.ifBlank { qName.substringAfter(':') }
        }

        private fun attribute(attributes: Attributes, local: String): String? {
            for (index in 0 until attributes.length) {
                val name = attributes.getLocalName(index).ifBlank {
                    attributes.getQName(index).substringAfter(':')
                }
                if (name == local) return attributes.getValue(index)
            }
            return null
        }
    }
}
