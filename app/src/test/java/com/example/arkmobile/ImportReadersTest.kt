package com.example.arkmobile

import com.example.arkmobile.document.DocumentSection
import com.example.arkmobile.document.extractors.DocxDocumentParser
import com.example.arkmobile.document.extractors.PdfStreamExtractor
import com.example.arkmobile.document.extractors.TextSectionExtractor
import com.example.arkmobile.importing.FileStreams
import com.example.arkmobile.importing.ImportDisposition
import com.example.arkmobile.importing.ImportSniffer
import com.example.arkmobile.map.MbTilesCatalog
import com.example.arkmobile.map.VectorOverlayParser
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ImportReadersTest {

    @Test
    fun textReaderKeepsFormFeedPages() {
        val sections = readText("Alpha camp\n\u000C\nBravo ridge\n", markdown = false)
        assertEquals(2, sections.size)
        assertEquals(1, sections[0].pageNumber)
        assertEquals(2, sections[1].pageNumber)
        assertTrue(sections[0].content.contains("Alpha camp"))
        assertTrue(sections[1].content.contains("Bravo ridge"))
    }

    @Test
    fun markdownReaderKeepsHeadings() {
        val sections = readText("# Water\nFill the bottles.\n\n# Route\nFollow the ridge.\n", markdown = true)
        assertEquals(2, sections.size)
        assertEquals("Water", sections[0].heading)
        assertEquals("Route", sections[1].heading)
        assertTrue(sections[0].content.contains("Fill the bottles."))
        assertNull(sections[0].pageNumber)
    }

    @Test
    fun docxReaderKeepsHeadingAndBody() {
        val xml = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
              <w:body>
                <w:p>
                  <w:pPr><w:pStyle w:val="Heading1"/></w:pPr>
                  <w:r><w:t>Chapter One</w:t></w:r>
                </w:p>
                <w:p><w:r><w:t>Body text lives here.</w:t></w:r></w:p>
              </w:body>
            </w:document>
        """.trimIndent()
        val sections = mutableListOf<DocumentSection>()
        val parsed = DocxDocumentParser.parse(docx(xml)) { sections += it }
        assertTrue(parsed.isSuccess)
        assertEquals(1, parsed.getOrThrow())
        assertEquals("Chapter One", sections.single().heading)
        assertTrue(sections.single().content.contains("Body text lives here."))
        assertNull(sections.single().pageNumber)
    }

    @Test
    fun corruptDocxFailsClearly() {
        val parsed = DocxDocumentParser.parse(ByteArrayInputStream("not a word package".toByteArray())) { }
        assertTrue(parsed.isFailure)
        val message = parsed.exceptionOrNull()?.message.orEmpty()
        assertTrue(message, message.contains("DOCX") || message.contains("corrupted"))
    }

    @Test
    fun pdfReaderKeepsPageNumbersForUncompressedAndFlatePages() {
        val file = File.createTempFile("ark-pdf", ".pdf")
        try {
            file.writeBytes(
                pdf(
                    pageStreams = listOf(
                        "(Page one) Tj".toByteArray(StandardCharsets.ISO_8859_1) to false,
                        deflate("(Flate page) Tj".toByteArray(StandardCharsets.ISO_8859_1)) to true,
                    ),
                ),
            )
            val pages = mutableListOf<String>()
            val result = runBlocking { PdfStreamExtractor.read(file) { _, text -> pages += text } }
            assertTrue(result.exceptionOrNull()?.message ?: "pdf read failed", result.isSuccess)
            assertEquals(2, result.getOrThrow().pageCount)
            assertEquals(listOf("Page one", "Flate page"), pages)
        } finally {
            file.delete()
        }
    }

    @Test(timeout = 5_000)
    fun pdfContentParserRejectsUnexpectedDelimitersWithoutStalling() {
        val file = File.createTempFile("ark-delimiter", ".pdf")
        try {
            val pages = listOf(")", "{", "}").map { delimiter ->
                delimiter.toByteArray(StandardCharsets.ISO_8859_1) to false
            }
            file.writeBytes(pdf(pages))

            val extractedPages = mutableListOf<String>()
            val result = runBlocking {
                PdfStreamExtractor.read(file) { _, text -> extractedPages += text }
            }

            assertTrue(result.exceptionOrNull()?.message ?: "PDF parsing failed", result.isSuccess)
            assertEquals(3, result.getOrThrow().pageCount)
            assertEquals(3, extractedPages.size)
            assertTrue(extractedPages.all { it.contains("Unexpected PDF content delimiter") })
        } finally {
            file.delete()
        }
    }

    @Test
    fun pdfReaderReportsEncryptedAndTruncatedFiles() {
        val encrypted = File.createTempFile("ark-enc", ".pdf")
        val truncated = File.createTempFile("ark-bad", ".pdf")
        try {
            encrypted.writeBytes(pdf(listOf("(Secret) Tj".toByteArray() to false), encrypt = true))
            truncated.writeBytes("%PDF-1.4\nnot a complete file".toByteArray())
            val encryptedResult = runBlocking { PdfStreamExtractor.read(encrypted) { _, _ -> } }
            val truncatedResult = runBlocking { PdfStreamExtractor.read(truncated) { _, _ -> } }
            assertTrue(encryptedResult.exceptionOrNull()?.message.orEmpty().contains("encrypted"))
            assertTrue(truncatedResult.exceptionOrNull()?.message.orEmpty().contains("startxref"))
        } finally {
            encrypted.delete()
            truncated.delete()
        }
    }

    @Test(timeout = 5_000)
    fun pdfReaderDoesNotLoadAnUnreferencedHugeStream() {
        val file = File.createTempFile("ark-huge", ".pdf")
        try {
            file.writeBytes(
                pdf(
                    pageStreams = listOf("(Kept page) Tj".toByteArray(StandardCharsets.ISO_8859_1) to false),
                    unreferencedHugeLength = true,
                ),
            )
            val pages = mutableListOf<String>()
            val result = runBlocking { PdfStreamExtractor.read(file) { _, text -> pages += text } }
            assertTrue(result.exceptionOrNull()?.message ?: "pdf read failed", result.isSuccess)
            assertEquals(listOf("Kept page"), pages)
        } finally {
            file.delete()
        }
    }

    @Test
    fun emptyPdfPageStillCounts() {
        val file = File.createTempFile("ark-blank", ".pdf")
        try {
            file.writeBytes(pdf(listOf("BT ET".toByteArray() to false)))
            val pages = mutableListOf<String>()
            val result = runBlocking { PdfStreamExtractor.read(file) { _, text -> pages += text } }
            assertTrue(result.isSuccess)
            assertEquals(1, result.getOrThrow().pageCount)
            assertEquals("", pages.single())
        } finally {
            file.delete()
        }
    }

    @Test
    fun gpxAndKmlReadersKeepNamesAndCoordinates() {
        val gpx = """
            <?xml version="1.0" encoding="UTF-8"?>
            <gpx version="1.1">
              <wpt lat="37.8" lon="-122.4"><name>Camp</name><desc>Night</desc></wpt>
              <trk><name>Ridge</name><trkseg>
                <trkpt lat="37.70" lon="-122.50"/>
                <trkpt lat="37.71" lon="-122.49"/>
              </trkseg></trk>
            </gpx>
        """.trimIndent()
        val kml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <kml xmlns="http://www.opengis.net/kml/2.2">
              <Document>
                <Placemark><name>Camp</name><Point><coordinates>-122.4,37.8,12</coordinates></Point></Placemark>
                <Placemark><name>Ridge</name><LineString>
                  <coordinates>-122.5,37.7,0 -122.49,37.71,0</coordinates>
                </LineString></Placemark>
              </Document>
            </kml>
        """.trimIndent()
        val gpxData = VectorOverlayParser.parseGpx(ByteArrayInputStream(gpx.toByteArray())).getOrThrow()
        val kmlData = VectorOverlayParser.parseKml(ByteArrayInputStream(kml.toByteArray())).getOrThrow()
        assertEquals("Camp", gpxData.waypoints.single().name)
        assertEquals(37.8, gpxData.waypoints.single().position.latitude, 0.0001)
        assertEquals(-122.4, gpxData.waypoints.single().position.longitude, 0.0001)
        assertEquals("Ridge", gpxData.tracks.single().name)
        assertEquals(2, gpxData.tracks.single().points.size)
        assertEquals("Camp", kmlData.waypoints.single().name)
        assertEquals(12.0, kmlData.waypoints.single().position.altitudeMeters)
        assertEquals("Ridge", kmlData.tracks.single().name)
        assertFalse(gpxData.truncated)
    }

    @Test
    fun emptyOverlaySucceedsAndBrokenXmlFails() {
        val empty = VectorOverlayParser.parseGpx(ByteArrayInputStream("<gpx version=\"1.1\"></gpx>".toByteArray()))
        val broken = VectorOverlayParser.parseKml(ByteArrayInputStream("<kml><Placemark>".toByteArray()))
        assertTrue(empty.isSuccess)
        assertTrue(empty.getOrThrow().waypoints.isEmpty())
        assertTrue(broken.isFailure)
        assertTrue(broken.exceptionOrNull()?.message.orEmpty().isNotBlank())
    }

    @Test
    fun snifferAcceptsTestedFormatsAndRejectsTheRest() {
        assertEquals(ImportDisposition.DOCUMENT, ImportSniffer.classify("notes.txt", "hello".toByteArray()).disposition)
        assertEquals(ImportDisposition.DOCUMENT, ImportSniffer.classify("notes.md", "# A".toByteArray()).disposition)
        assertEquals(ImportDisposition.DOCUMENT, ImportSniffer.classify("book.pdf", "%PDF-1.4".toByteArray()).disposition)
        assertEquals(ImportDisposition.DOCUMENT, ImportSniffer.classify("page.docx", byteArrayOf(0x50, 0x4B, 0x03, 0x04)).disposition)
        assertEquals(
            ImportDisposition.MAP,
            ImportSniffer.classify("tiles.mbtiles", "SQLite format 3".toByteArray()).disposition,
        )
        assertEquals(ImportDisposition.MAP, ImportSniffer.classify("track.gpx", "<gpx>".toByteArray()).disposition)
        assertEquals(ImportDisposition.MAP, ImportSniffer.classify("place.kml", "<kml>".toByteArray()).disposition)
        val extensionless = ImportSniffer.classify("noext", "%PDF-1.4".toByteArray())
        assertEquals(ImportDisposition.DOCUMENT, extensionless.disposition)
        assertEquals("PDF", extensionless.fileType?.name)
        assertEquals(ImportDisposition.CORRUPT, ImportSniffer.classify("bad.pdf", "hello".toByteArray()).disposition)
        assertEquals(ImportDisposition.CORRUPT, ImportSniffer.classify("bad.txt", byteArrayOf(0)).disposition)
        assertEquals(ImportDisposition.UNSUPPORTED, ImportSniffer.classify("data.geojson", "{}".toByteArray()).disposition)
        assertEquals(ImportDisposition.UNSUPPORTED, ImportSniffer.classify("old.doc", "hello".toByteArray()).disposition)
        assertEquals(
            ImportDisposition.UNSUPPORTED,
            ImportSniffer.classify("archive.zip", byteArrayOf(0x50, 0x4B, 0x03, 0x04)).disposition,
        )
        val zim = ImportSniffer.classify("notes.zim", byteArrayOf(0x5A, 0x49, 0x4D, 0x04))
        assertEquals(ImportDisposition.ARCHIVE, zim.disposition)
        assertEquals("zim", zim.extension)
        assertEquals(ImportDisposition.CORRUPT, ImportSniffer.classify("notes.zim", "hello".toByteArray()).disposition)
    }

    @Test
    fun copyNeverRequestsMoreThanTheEightKilobyteBuffer() {
        var requested = 0
        val input = object : InputStream() {
            private var remaining = 20_000
            override fun read(): Int {
                if (remaining <= 0) return -1
                remaining -= 1
                return 'a'.code
            }

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (remaining <= 0) return -1
                requested = maxOf(requested, len)
                val count = minOf(len, remaining)
                remaining -= count
                return count
            }
        }
        val output = ByteArrayOutputStream()
        val copied = FileStreams.copy(input, output)
        assertEquals(20_000L, copied)
        assertTrue((requested in (1..FileStreams.DEFAULT_BUFFER)))
        assertEquals("notes.txt", FileStreams.sanitizeFileName("../../secret/notes.txt"))
    }

    @Test
    fun mbtilesCatalogValidatesMetadataAndTileMath() {
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        val info = MbTilesCatalog.inspect(
            tableNames = setOf("metadata", "tiles"),
            metadata = mapOf(
                "name" to "Ridge",
                "format" to "png",
                "bounds" to "-122.5,37.7,-122.4,37.8",
                "center" to "-122.45,37.75,12",
                "minzoom" to "10",
                "maxzoom" to "14",
            ),
            tileCount = 3,
            sampleHeader = png,
        ).getOrThrow()
        assertEquals("Ridge", info.name)
        assertEquals("png", info.format)
        assertTrue(info.raster)
        assertEquals(10, info.minZoom)
        assertEquals(14, info.maxZoom)
        assertEquals(37.7, info.bounds!!.minLatitude, 0.0001)
        assertEquals(-122.5, info.bounds.minLongitude, 0.0001)
        assertEquals(12, info.centerZoom)
        assertEquals(3, MbTilesCatalog.xyzRowToTms(0, 2))
        val (tileX, tileY) = MbTilesCatalog.tileXY(0.0, 0.0, 0)
        assertEquals(0, tileX)
        assertEquals(0, tileY)

        val vector = MbTilesCatalog.inspect(
            setOf("metadata", "tiles"),
            mapOf("format" to "pbf"),
            tileCount = 1,
            sampleHeader = null,
        ).getOrThrow()
        assertFalse(vector.raster)
        assertTrue(vector.vector)

        val legacy = MbTilesCatalog.inspect(
            setOf("metadata", "map", "images"),
            emptyMap(),
            tileCount = 1,
            sampleHeader = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte()),
        ).getOrThrow()
        assertTrue(legacy.legacySchema)
        assertEquals("jpg", legacy.format)

        val missing = MbTilesCatalog.inspect(setOf("tiles"), emptyMap(), 1, png)
        val empty = MbTilesCatalog.inspect(setOf("metadata", "tiles"), mapOf("format" to "png"), 0, png)
        assertTrue(missing.exceptionOrNull()?.message.orEmpty().contains("metadata"))
        assertTrue(empty.exceptionOrNull()?.message.orEmpty().contains("no tiles"))
    }

    private fun readText(source: String, markdown: Boolean): List<DocumentSection> {
        val sections = mutableListOf<DocumentSection>()
        BufferedReader(source.reader()).use { reader ->
            TextSectionExtractor.extract(reader, markdown) { sections += it }
        }
        return sections
    }

    private fun docx(documentXml: String): InputStream {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            zip.putNextEntry(ZipEntry("word/document.xml"))
            zip.write(documentXml.toByteArray(StandardCharsets.UTF_8))
            zip.closeEntry()
        }
        return ByteArrayInputStream(bytes.toByteArray())
    }

    private fun deflate(raw: ByteArray): ByteArray {
        val deflater = Deflater()
        deflater.setInput(raw)
        deflater.finish()
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(128)
        while (!deflater.finished()) {
            val count = deflater.deflate(buffer)
            if (count > 0) output.write(buffer, 0, count)
        }
        deflater.end()
        return output.toByteArray()
    }

    private fun pdf(
        pageStreams: List<Pair<ByteArray, Boolean>>,
        encrypt: Boolean = false,
        unreferencedHugeLength: Boolean = false,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        val count = pageStreams.size
        val pagesId = count * 2 + 1
        val catalogId = pagesId + 1
        val offsets = IntArray(catalogId + 1)
        fun write(text: String) = out.write(text.toByteArray(StandardCharsets.ISO_8859_1))
        fun begin(id: Int) {
            offsets[id] = out.size()
            write("$id 0 obj\n")
        }

        write("%PDF-1.4\n")
        pageStreams.forEachIndexed { index, (data, flate) ->
            begin(index + 1)
            val filter = if (flate) "/Filter /FlateDecode " else ""
            write("<< $filter/Length ${data.size} >>\nstream\n")
            out.write(data)
            write("\nendstream\nendobj\n")
        }
        val kids = (1..count).joinToString(" ") { "${count + it} 0 R" }
        for (index in 0 until count) {
            begin(count + index + 1)
            write(
                "<< /Type /Page /Parent $pagesId 0 R /Contents ${index + 1} 0 R >>\nendobj\n",
            )
        }
        begin(pagesId)
        write("<< /Type /Pages /Count $count /Kids [$kids] >>\nendobj\n")
        begin(catalogId)
        write("<< /Type /Catalog /Pages $pagesId 0 R >>\nendobj\n")
        if (unreferencedHugeLength) {
            write("99 0 obj\n<< /Length 999999999 >>\nstream\n")
        }
        val xrefAt = out.size()
        val xref = StringBuilder()
        xref.append("xref\n0 ${catalogId + 1}\n")
        xref.append("0000000000 65535 f \n")
        for (id in 1..catalogId) {
            xref.append("%010d 00000 n \n".format(offsets[id]))
        }
        val encryptEntry = if (encrypt) "/Encrypt 99 0 R " else ""
        xref.append("trailer\n<< /Size ${catalogId + 1} /Root $catalogId 0 R $encryptEntry>>\n")
        xref.append("startxref\n$xrefAt\n%%EOF\n")
        out.write(xref.toString().toByteArray(StandardCharsets.ISO_8859_1))
        return out.toByteArray()
    }
}
