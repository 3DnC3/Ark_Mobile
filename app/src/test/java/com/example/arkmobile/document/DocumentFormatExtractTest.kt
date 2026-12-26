package com.example.arkmobile.document

import com.example.arkmobile.document.extractors.CsvTextParser
import com.example.arkmobile.document.extractors.DocxDocumentParser
import com.example.arkmobile.document.extractors.EpubBookParser
import com.example.arkmobile.document.extractors.ExcelBinaryParser
import com.example.arkmobile.document.extractors.HtmlStructureParser
import com.example.arkmobile.document.extractors.JsonTextParser
import com.example.arkmobile.document.extractors.MobiTextParser
import com.example.arkmobile.document.extractors.OdsTextParser
import com.example.arkmobile.document.extractors.OdtTextParser
import com.example.arkmobile.document.extractors.PowerPointBinaryParser
import com.example.arkmobile.document.extractors.PptxTextParser
import com.example.arkmobile.document.extractors.RtfTextParser
import com.example.arkmobile.document.extractors.SectionWriter
import com.example.arkmobile.document.extractors.TextSectionExtractor
import com.example.arkmobile.document.extractors.WordBinaryParser
import com.example.arkmobile.document.extractors.XlsxTextParser
import com.example.arkmobile.document.extractors.XmlTextParser
import com.example.arkmobile.importing.ImportDisposition
import com.example.arkmobile.importing.ImportSniffer
import com.example.arkmobile.importing.ZipArchiveImport
import com.example.arkmobile.library.DocumentIndexer
import com.example.arkmobile.library.LibraryFileVisibility
import com.example.arkmobile.library.LibraryPaths
import com.example.arkmobile.library.PassageText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Builds a real sample of every supported extension and reads it with the offline parser.
 */
class DocumentFormatExtractTest {

    @Test
    fun everyListedExtensionIsRecognizedAndPlaced() {
        val documents = listOf(
            "pdf", "docx", "doc", "txt", "rtf", "epub", "html", "htm", "md", "odt", "mobi",
            "xml", "json", "csv", "xlsx", "xls", "ods", "pptx", "ppt",
        )
        documents.forEach { extension ->
            assertTrue(DocumentFormats.isIndexed(extension))
            assertTrue(DocumentFormats.isLibraryVisible("guide.$extension"))
            assertEquals("02_DOCUMENTS", LibraryPaths.topFolder(extension))
            assertTrue(PassageText.isPassageSource(extension))
        }
        assertTrue(DocumentFormats.isLibraryVisible("wikipedia.zim"))
        assertFalse(DocumentFormats.isIndexed("zim"))
        assertFalse(PassageText.isPassageSource("zim"))
        assertEquals("03_ZIM_ARCHIVES", LibraryPaths.topFolder("zim"))
        assertFalse(DocumentFormats.isLibraryVisible("packet.zip"))
        assertFalse(DocumentFormats.isIndexed("zip"))
        assertNull(LibraryPaths.topFolder("zip"))
        assertTrue(DocumentFormats.isIndexed("yaml"))
        assertFalse(DocumentFormats.isLibraryVisible("notes.yaml"))
        listOf("pmtiles", "hgt", "gguf", "litertlm", "onnx", "mbtiles", "gpx", "kml", "db", "sqlite").forEach {
            assertFalse(DocumentFormats.isLibraryVisible("hidden.$it"))
        }
        assertEquals("04_MAPS", LibraryPaths.topFolder("mbtiles"))
        assertEquals("04_MAPS", LibraryPaths.topFolder("gpx"))
        assertEquals("04_MAPS", LibraryPaths.topFolder("kml"))
    }

    @Test
    fun snifferAcceptsARealHeaderForEachFormat() {
        val zip = byteArrayOf(0x50, 0x4B, 0x03, 0x04)
        val ole = ByteArray(8).also {
            it[0] = 0xD0.toByte()
            it[1] = 0xCF.toByte()
            it[2] = 0x11
            it[3] = 0xE0.toByte()
        }
        val mobi = ByteArray(68).also { "BOOKMOBI".toByteArray(Charsets.ISO_8859_1).copyInto(it, 60) }
        val accepted = listOf(
            "notes.pdf" to "%PDF-1.4".toByteArray(),
            "notes.docx" to zip,
            "notes.odt" to zip,
            "notes.epub" to zip,
            "sheet.xlsx" to zip,
            "sheet.ods" to zip,
            "deck.pptx" to zip,
            "letter.doc" to ole,
            "sheet.xls" to ole,
            "deck.ppt" to ole,
            "book.mobi" to mobi,
            "letter.rtf" to "{\\rtf1 hi}".toByteArray(),
            "notes.txt" to "Boil water".toByteArray(),
            "notes.md" to "# Water".toByteArray(),
            "page.html" to "<p>Boil</p>".toByteArray(),
            "page.htm" to "<p>Boil</p>".toByteArray(),
            "rows.csv" to "a,b\n".toByteArray(),
            "data.json" to "{\"a\":1}".toByteArray(),
            "note.xml" to "<note/>".toByteArray(),
        )
        accepted.forEach { (name, header) ->
            assertEquals(name, ImportDisposition.DOCUMENT, ImportSniffer.classify(name, header).disposition)
        }
        assertEquals(ImportDisposition.ARCHIVE, ImportSniffer.classify("pack.zip", zip).disposition)
        assertEquals(
            ImportDisposition.ARCHIVE,
            ImportSniffer.classify("wiki.zim", byteArrayOf(0x5A, 0x49, 0x4D, 0x04)).disposition,
        )
        assertEquals(ImportDisposition.UNSUPPORTED, ImportSniffer.classify("ridge.hgt", ByteArray(16)).disposition)
        assertEquals(ImportDisposition.UNSUPPORTED, ImportSniffer.classify("model.gguf", "GGUF".toByteArray()).disposition)
    }

    @Test
    fun plainTextMarkdownAndHtmlKeepStructureAndDropPageChrome() {
        val text = readSections { writer ->
            TextSectionExtractor.extract("Boil water\u000CCool it".reader().buffered(), markdown = false) { section ->
                writer.emit(section.heading, section.content, section.pageNumber)
            }
        }
        assertTrue(text.contains("[Page 1]"))
        assertTrue(text.contains("Boil water"))
        assertTrue(text.contains("[Page 2]"))
        assertTrue(text.contains("Cool it"))

        val markdown = readSections { writer ->
            TextSectionExtractor.extract("# Water\n\nBoil for one minute.\n".reader().buffered(), markdown = true) { section ->
                writer.emit(section.heading, section.content, section.pageNumber)
            }
        }
        assertTrue(markdown.contains("[Water]"))
        assertTrue(markdown.contains("Boil for one minute."))

        val html = """
            <html><head><title>Ignored</title><script>track()</script><style>body{}</style></head>
            <body><h1>Water</h1><p>Boil for one minute.</p>
            <iframe src="http://tracker.example/pixel"></iframe></body></html>
        """.trimIndent()
        val extracted = readSections { HtmlStructureParser.parse(html, "HTML", it) }
        assertTrue(extracted.contains("[Water]"))
        assertTrue(extracted.contains("Boil for one minute."))
        assertFalse(extracted.contains("track()"))
        assertFalse(extracted.contains("tracker.example"))
        assertFalse(extracted.contains("body{}"))
    }

    @Test
    fun rtfKeepsHeadingsPagesAndSkipsFontTables() {
        val rtf = """
            {\rtf1\ansi{\fonttbl{\f0 Arial;}}{\colortbl;\red0\green0\blue0;}
            \outlinelevel0 Water\par
            Boil for one minute.\page
            Cool the pot.\par
            }
        """.trimIndent()
        val file = sample("water.rtf", rtf.toByteArray())
        val text = readSections { RtfTextParser.parse(file.inputStream(), it) }
        assertTrue(text.contains("[Water - Page 1]"))
        assertTrue(text.contains("Boil for one minute."))
        assertTrue(text.contains("[Water - Page 2]"))
        assertTrue(text.contains("Cool the pot."))
        assertFalse(text.contains("Arial"))
        assertFalse(text.contains("fonttbl"))
        val passages = PassageText.split("guides/Water.rtf", text)
        assertEquals("Water.rtf", passages.first().fileName)
        assertEquals("Water", passages.first().sectionTitle)
        assertEquals(1, passages.first().pageNumber)
        assertTrue(passages.any { it.pageNumber == 2 && it.fileName == "Water.rtf" })
    }

    @Test
    fun csvJsonAndXmlKeepTheirStructure() {
        val csv = readSections {
            CsvTextParser.parse("Item,Count\n\"Boil, water\",2\n".byteInputStream(), it)
        }
        assertTrue(csv.contains("[Columns]"))
        assertTrue(csv.contains("Item | Count"))
        assertTrue(csv.contains("[Row 2]"))
        assertTrue(csv.contains("Item: Boil, water"))
        assertTrue(csv.contains("Count: 2"))

        val json = readSections {
            JsonTextParser.parse("{\"title\":\"Field Water\",\"steps\":[\"Boil\",\"Cool\"]}".byteInputStream(), it)
        }
        assertTrue(json.contains("[title]"))
        assertTrue(json.contains("Field Water"))
        assertTrue(json.contains("[steps]"))
        assertTrue(json.contains("Boil"))
        assertTrue(json.contains("Cool"))
        assertFalse(json.contains("{"))

        val xml = readSections {
            XmlTextParser.parse("<guide><step n=\"1\">Boil water</step></guide>".byteInputStream(), it)
        }
        assertTrue(xml.contains("[guide]"))
        assertTrue(xml.contains("step"))
        assertTrue(xml.contains("@n=\"1\""))
        assertTrue(xml.contains("Boil water"))
    }

    @Test
    fun aLargeCsvIsReadInChunksAndKeepsTheLastRow() {
        val rows = 20_000
        val line = "Canteen," + "2".repeat(70) + "\n"
        val payload = buildString {
            append("Item,Count\n")
            repeat(rows - 1) { append(line) }
            append("LASTROW,99\n")
        }.toByteArray()
        assertTrue(payload.size > 1_000_000)
        val counting = CountingStream(ByteArrayInputStream(payload))
        val sinkFile = File.createTempFile("ark-csv", ".txt")
        val sink = SectionSink(sinkFile)
        try {
            CsvTextParser.parse(counting, SectionWriter(sink))
            assertTrue(sink.sectionCount > SectionSink.PREVIEW_SECTIONS)
            assertTrue(sink.previewTruncated)
            sink.close()
            val text = sinkFile.readText()
            assertTrue(text.contains("[Row ${rows + 1}]"))
            assertTrue(text.contains("Item: LASTROW"))
            assertTrue(text.contains("Count: 99"))
            assertTrue(counting.maxRead in 1..65_536)
            assertEquals(payload.size.toLong(), counting.total)
        } finally {
            sink.close()
            sinkFile.delete()
        }
    }

    @Test
    fun docxEpubAndPdfSamplesExposeTheirText() {
        val docx = zipBytes(
            "word/document.xml" to """
                <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
                  <w:body>
                    <w:p><w:pPr><w:pStyle w:val="Heading1"/></w:pPr><w:r><w:t>Water</w:t></w:r></w:p>
                    <w:p><w:r><w:t>Boil for one minute.</w:t></w:r></w:p>
                  </w:body>
                </w:document>
            """.trimIndent(),
        )
        val docxText = StringBuilder()
        val parsed = DocxDocumentParser.parse(ByteArrayInputStream(docx)) { section ->
            docxText.append(SectionSink.formatSection(section)).append("\n\n")
        }
        assertTrue(parsed.isSuccess)
        assertTrue(docxText.toString().contains("[Water]"))
        assertTrue(docxText.toString().contains("Boil for one minute."))

        val epub = epubBytes()
        val book = EpubBookParser.parse(ByteArrayInputStream(epub))
        val chapter = EpubBookParser.chapterText(book.entries.getValue("OEBPS/chap1.xhtml"))
        assertEquals("Field Water", book.book.title)
        assertTrue(chapter.contains("Boil for one minute."))
        assertFalse(chapter.contains("track()"))
    }

    @Test
    fun generatedPdfIsRecognized() {
        val pdf = sample("water.pdf", pdfBytes("Boil water"))
        val sniffed = ImportSniffer.classify(pdf.name, pdf.readBytes().copyOf(16))
        assertEquals(ImportDisposition.DOCUMENT, sniffed.disposition)
        assertEquals(FileType.PDF, sniffed.fileType)
        assertTrue(String(pdf.readBytes(), Charsets.ISO_8859_1).contains("(Boil water) Tj"))
    }

    @Test
    fun officePackagesExtractSheetsSlidesAndHeadings() {
        val xlsx = readSections { XlsxTextParser.parse(sample("sheet.xlsx", workbookXlsx()), it) }
        assertTrue(xlsx.contains("[Supplies]"))
        assertTrue(xlsx.contains("Columns: Item | Count"))
        assertTrue(xlsx.contains("[Supplies · Row 2]"))
        assertTrue(xlsx.contains("Item: Canteen"))
        assertTrue(xlsx.contains("Count: 2"))

        val ods = readSections { OdsTextParser.parse(sample("sheet.ods", odsBytes()), it) }
        assertTrue(ods.contains("[Supplies]"))
        assertTrue(ods.contains("Item: Canteen"))
        assertTrue(ods.contains("Count: 2"))

        val odt = readSections { OdtTextParser.parse(sample("letter.odt", odtBytes()), it) }
        assertTrue(odt.contains("[Water]"))
        assertTrue(odt.contains("Boil for one minute."))
        assertTrue(odt.contains("Item | Canteen"))

        val pptx = readSections { PptxTextParser.parse(sample("deck.pptx", pptxBytes()), it) }
        assertTrue(pptx.contains("[Water - Page 1]"))
        assertTrue(pptx.contains("Boil it"))
    }

    @Test
    fun legacyOfficeAndMobiExtractTextAndRejectUnreadableVariants() {
        val doc = sample("letter.doc", wordOle("Hello"))
        val docText = readSections { WordBinaryParser.parse(doc, it) }
        assertTrue(docText.contains("Hello"))
        val docPassage = PassageText.split("letter.doc", docText).single()
        assertEquals("letter.doc", docPassage.fileName)
        assertTrue(docPassage.text.contains("Hello"))

        val xls = readSections { ExcelBinaryParser.parse(sample("sheet.xls", excelOle()), it) }
        assertTrue(xls.contains("[Supplies]"))
        assertTrue(xls.contains("Columns: Item | Count"))
        assertTrue(xls.contains("Item: Canteen"))
        assertTrue(xls.contains("Count: 2"))

        val ppt = readSections { PowerPointBinaryParser.parse(sample("deck.ppt", powerpointOle()), it) }
        assertTrue(ppt.contains("[Water - Page 1]"))
        assertTrue(ppt.contains("Boil it"))

        val mobi = readSections { MobiTextParser.parse(sample("book.mobi", mobiBytes(1, "Boil water".toByteArray())), it) }
        assertTrue(mobi.contains("[Field Water]"))
        assertTrue(mobi.contains("Boil water"))
        val compressed = readSections {
            MobiTextParser.parse(sample("packed.mobi", mobiBytes(2, byteArrayOf('a'.code.toByte(), 0x80.toByte(), 0x08), textLength = 4)), it)
        }
        assertTrue(compressed.contains("aaaa"))

        assertKeepsFile(sample("secret.mobi", mobiBytes(17480, "hidden".toByteArray()))) { MobiTextParser.parse(it, SectionWriter(SectionSink(null))) }
        assertKeepsFile(sample("locked.mobi", mobiBytes(1, "hidden".toByteArray(), encryption = 1))) {
            MobiTextParser.parse(it, SectionWriter(SectionSink(null)))
        }
        val encryptedWord = sample("secret.doc", wordOle("Hello", flags = 0x0100))
        assertKeepsFile(encryptedWord) { WordBinaryParser.parse(it, SectionWriter(SectionSink(null))) }
        assertKeepsFile(sample("old.xls", oleFile(listOf("Workbook" to byteArrayOf(0, 0, 0, 0, 0, 0, 0, 0))))) {
            ExcelBinaryParser.parse(it, SectionWriter(SectionSink(null)))
        }
    }

    @Test
    fun zipImportsSupportedMembersAndRejectsUnsafeEntries() {
        val bomb = ByteArray(1_000_001)
        val nested = zipBytes("inside.txt" to "nope")
        val archive = sample(
            "pack.zip",
            zipBytes(
                "guides/water/boil.txt" to "Boil water",
                "notes.txt" to "Canteen",
                "notes.yaml" to "title: soup\n",
                "refs/notes.zim" to "ZIM\u0004",
                "evil.exe" to "MZ",
                "../escape.txt" to "escaped",
                "guides/../../escape.txt" to "escaped",
                "C:/secret.txt" to "escaped",
                "nested/pack.zip" to nested.toString(Charsets.ISO_8859_1),
                "bomb.txt" to bomb.toString(Charsets.ISO_8859_1),
            ),
        )
        val inspection = ZipArchiveImport.inspect(archive)
        assertNull(inspection.archiveError)
        val imported = inspection.members.associateBy { it.entryName }
        assertEquals("guides/water", imported.getValue("guides/water/boil.txt").relativeFolder)
        assertEquals("boil.txt", imported.getValue("guides/water/boil.txt").fileName)
        assertEquals("txt", imported.getValue("guides/water/boil.txt").extension)
        assertEquals("", imported.getValue("notes.txt").relativeFolder)
        assertEquals("yaml", imported.getValue("notes.yaml").extension)
        assertEquals("zim", imported.getValue("refs/notes.zim").extension)
        assertFalse(imported.keys.any { it.contains("..") || it.endsWith(".exe") || it.endsWith(".zip") || it == "bomb.txt" })
        val reasons = inspection.ignored.associate { it.entryName to it.reason }
        assertTrue(reasons.getValue("evil.exe").contains("not a supported"))
        assertTrue(reasons.getValue("../escape.txt").contains("escapes"))
        assertTrue(reasons.getValue("guides/../../escape.txt").contains("escapes"))
        assertTrue(reasons.getValue("C:/secret.txt").contains("escapes"))
        assertTrue(reasons.getValue("nested/pack.zip").contains("nested"))
        assertTrue(reasons.getValue("bomb.txt").contains("expands too far"))
        ZipFile(archive).use { zip ->
            val out = ByteArrayOutputStream()
            val copied = ZipArchiveImport.copyMember(zip, "guides/water/boil.txt", out)
            assertEquals("Boil water", out.toString(Charsets.UTF_8))
            assertEquals("Boil water".length.toLong(), copied)
            try {
                ZipArchiveImport.copyMember(zip, "notes.txt", ByteArrayOutputStream(), maxBytes = 2)
                fail("A member past the caller cap should fail")
            } catch (e: IllegalStateException) {
                assertTrue(e.message.orEmpty().contains("limit"))
            }
        }
        val broken = sample("broken.zip", "not a zip".toByteArray())
        assertTrue(ZipArchiveImport.inspect(broken).archiveError.orEmpty().contains("could not be opened"))
        assertEquals("not a zip", broken.readText())

        val library = File.createTempFile("ark-lib", "").apply { delete(); mkdirs() }
        val visible = File(library, "02_DOCUMENTS/boil.txt").apply {
            parentFile?.mkdirs()
            writeText("Boil water")
        }
        val insideZip = File(library, "documents/packet.zip").apply {
            parentFile?.mkdirs()
            writeBytes(byteArrayOf(0x50, 0x4B, 0x03, 0x04))
        }
        assertTrue(LibraryFileVisibility.isUserContent(library, visible))
        assertFalse(LibraryFileVisibility.isUserContent(library, insideZip))
        assertTrue(insideZip.isFile)
        assertTrue(DocumentIndexer.isIndexable(visible))
        assertFalse(DocumentIndexer.isIndexable(File(library, "maps/ridge.hgt").apply {
            parentFile?.mkdirs()
            writeBytes(byteArrayOf(1, 2, 3))
        }))
        library.deleteRecursively()
    }

    private fun readSections(block: (SectionWriter) -> Unit): String {
        val file = File.createTempFile("ark-section", ".txt")
        val sink = SectionSink(file)
        return try {
            block(SectionWriter(sink))
            sink.close()
            file.readText()
        } finally {
            sink.close()
            file.delete()
        }
    }

    private fun assertKeepsFile(file: File, block: (File) -> Unit) {
        val before = file.readBytes()
        try {
            block(file)
            fail("${file.name} should have failed")
        } catch (e: ExtractionException) {
            assertTrue(e.message.orEmpty().contains("original file was kept"))
        }
        assertTrue(file.readBytes().contentEquals(before))
    }

    private fun sample(name: String, bytes: ByteArray): File {
        val dir = File(System.getProperty("java.io.tmpdir"), "ark-format-${System.nanoTime()}")
        dir.mkdirs()
        return File(dir, name).apply { writeBytes(bytes) }
    }

    private fun zipBytes(vararg entries: Pair<String, String>): ByteArray = zipBytes(entries.toMap())

    private fun zipBytes(entries: Map<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            entries.forEach { (name, content) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun zipBytes(name: String, bytes: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry(name))
            zip.write(bytes)
            zip.closeEntry()
        }
        return out.toByteArray()
    }

    private fun workbookXlsx(): ByteArray = zipBytes(
        mapOf(
            "xl/workbook.xml" to """
                <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"
                          xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
                  <sheets><sheet name="Supplies" sheetId="1" r:id="rId1"/></sheets>
                </workbook>
            """.trimIndent(),
            "xl/_rels/workbook.xml.rels" to """
                <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                  <Relationship Id="rId1" Target="worksheets/sheet1.xml"
                    Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet"/>
                </Relationships>
            """.trimIndent(),
            "xl/sharedStrings.xml" to """
                <sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                  <si><t>Item</t></si><si><t>Canteen</t></si>
                </sst>
            """.trimIndent(),
            "xl/worksheets/sheet1.xml" to """
                <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                  <sheetData>
                    <row r="1">
                      <c r="A1" t="s"><v>0</v></c>
                      <c r="B1" t="inlineStr"><is><t>Count</t></is></c>
                    </row>
                    <row r="2">
                      <c r="A2" t="s"><v>1</v></c>
                      <c r="B2"><v>2</v></c>
                    </row>
                  </sheetData>
                </worksheet>
            """.trimIndent(),
        ),
    )

    private fun odtBytes(): ByteArray = zipBytes(
        "content.xml" to """
            <office:document-content xmlns:office="urn:oasis:names:tc:opendocument:xmlns:office:1.0"
              xmlns:text="urn:oasis:names:tc:opendocument:xmlns:text:1.0"
              xmlns:table="urn:oasis:names:tc:opendocument:xmlns:table:1.0">
              <office:body><office:text>
                <text:h text:outline-level="1">Water</text:h>
                <text:p>Boil for one minute.</text:p>
                <table:table><table:table-row>
                  <table:table-cell><text:p>Item</text:p></table:table-cell>
                  <table:table-cell><text:p>Canteen</text:p></table:table-cell>
                </table:table-row></table:table>
              </office:text></office:body>
            </office:document-content>
        """.trimIndent(),
    )

    private fun odsBytes(): ByteArray = zipBytes(
        "content.xml" to """
            <office:document-content xmlns:office="urn:oasis:names:tc:opendocument:xmlns:office:1.0"
              xmlns:text="urn:oasis:names:tc:opendocument:xmlns:text:1.0"
              xmlns:table="urn:oasis:names:tc:opendocument:xmlns:table:1.0">
              <office:body><office:spreadsheet>
                <table:table table:name="Supplies">
                  <table:table-row>
                    <table:table-cell office:value-type="string"><text:p>Item</text:p></table:table-cell>
                    <table:table-cell office:value-type="string"><text:p>Count</text:p></table:table-cell>
                  </table:table-row>
                  <table:table-row>
                    <table:table-cell office:value-type="string"><text:p>Canteen</text:p></table:table-cell>
                    <table:table-cell office:value-type="float" office:value="2"><text:p>2</text:p></table:table-cell>
                  </table:table-row>
                </table:table>
              </office:spreadsheet></office:body>
            </office:document-content>
        """.trimIndent(),
    )

    private fun pptxBytes(): ByteArray = zipBytes(
        "ppt/slides/slide1.xml" to """
            <p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"
                   xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
              <p:cSld><p:spTree>
                <p:sp>
                  <p:nvSpPr><p:nvPr><p:ph type="title"/></p:nvPr></p:nvSpPr>
                  <p:txBody><a:p><a:r><a:t>Water</a:t></a:r></a:p></p:txBody>
                </p:sp>
                <p:sp>
                  <p:txBody><a:p><a:r><a:t>Boil it</a:t></a:r></a:p></p:txBody>
                </p:sp>
              </p:spTree></p:cSld>
            </p:sld>
        """.trimIndent(),
    )

    private fun epubBytes(): ByteArray {
        val container = """
            <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
              <rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles>
            </container>
        """.trimIndent()
        val opf = """
            <package xmlns="http://www.idpf.org/2007/opf" version="3.0">
              <metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>Field Water</dc:title></metadata>
              <manifest><item id="c1" href="chap1.xhtml" media-type="application/xhtml+xml"/></manifest>
              <spine><itemref idref="c1"/></spine>
            </package>
        """.trimIndent()
        val chapter = """
            <html xmlns="http://www.w3.org/1999/xhtml"><head><script>track()</script></head>
            <body><h1>Water</h1><p>Boil for one minute.</p></body></html>
        """.trimIndent()
        return zipBytes(
            "mimetype" to "application/epub+zip",
            "META-INF/container.xml" to container,
            "OEBPS/content.opf" to opf,
            "OEBPS/chap1.xhtml" to chapter,
        )
    }

    private fun pdfBytes(text: String): ByteArray {
        val stream = "BT /F1 24 Tf 72 100 Td ($text) Tj ET"
        val objects = listOf(
            "<< /Type /Catalog /Pages 2 0 R >>",
            "<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
            "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 300 200] /Contents 4 0 R /Resources << /Font << /F1 5 0 R >> >> >>",
            "<< /Length ${stream.length} >>\nstream\n$stream\nendstream",
            "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>",
        )
        val body = StringBuilder("%PDF-1.4\n")
        val offsets = IntArray(objects.size)
        objects.forEachIndexed { index, payload ->
            offsets[index] = body.length
            body.append("${index + 1} 0 obj\n$payload\nendobj\n")
        }
        val xref = body.length
        body.append("xref\n0 ${objects.size + 1}\n")
        body.append("0000000000 65535 f \n")
        offsets.forEach { offset -> body.append("%010d 00000 n \n".format(offset)) }
        body.append("trailer\n<< /Size ${objects.size + 1} /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n")
        return body.toString().toByteArray(Charsets.ISO_8859_1)
    }

    private fun wordOle(text: String, flags: Int = 0x0200): ByteArray {
        val encoded = buildString { append(text); append('\r') }.toByteArray(Charsets.UTF_16LE)
        val word = ByteArray(0x200 + encoded.size)
        putU16(word, 0, 0xA5EC)
        putU16(word, 0x0A, flags)
        putU32(word, 0x01A2, 0)
        putU32(word, 0x01A6, 21)
        encoded.copyInto(word, 0x200)
        val clx = ByteArray(21)
        clx[0] = 1
        putU32(clx, 1, 16)
        putU32(clx, 5, 0)
        putU32(clx, 9, (text.length + 1).toLong())
        putU32(clx, 15, 0x200)
        return oleFile(listOf("WordDocument" to word, "1Table" to clx))
    }

    private fun excelOle(): ByteArray {
        val records = ByteArrayOutputStream()
        records.write(biff(0x0809, u16(0x0600) + u16(0x0005)))
        val name = "Supplies".toByteArray(Charsets.ISO_8859_1)
        val bounds = ByteArray(8 + name.size)
        bounds[6] = name.size.toByte()
        name.copyInto(bounds, 8)
        records.write(biff(0x0085, bounds))
        val strings = listOf("Item", "Count", "Canteen")
        val sst = ByteArrayOutputStream()
        sst.write(u32(strings.size.toLong()))
        sst.write(u32(strings.size.toLong()))
        strings.forEach { value ->
            val bytes = value.toByteArray(Charsets.ISO_8859_1)
            sst.write(u16(bytes.size))
            sst.write(0)
            sst.write(bytes)
        }
        records.write(biff(0x00FC, sst.toByteArray()))
        records.write(biff(0x0809, u16(0x0600) + u16(0x0010)))
        records.write(labelSst(0, 0, 0))
        records.write(labelSst(0, 1, 1))
        records.write(labelSst(1, 0, 2))
        records.write(number(1, 1, 2.0))
        return oleFile(listOf("Workbook" to records.toByteArray()))
    }

    private fun powerpointOle(): ByteArray {
        val title = "Water".toByteArray(Charsets.UTF_16LE)
        val body = "Boil it".toByteArray(Charsets.ISO_8859_1)
        val children = pptRecord(0, 0x0F9F, u32(0)) +
            pptRecord(0, 0x0FA0, title) +
            pptRecord(0, 0x0F9F, u32(1)) +
            pptRecord(0, 0x0FA8, body)
        return oleFile(listOf("PowerPoint Document" to pptRecord(0x0F, 0x03EE, children)))
    }

    private fun mobiBytes(compression: Int, text: ByteArray, encryption: Int = 0, textLength: Int = text.size): ByteArray {
        val title = "Field Water".toByteArray(Charsets.UTF_8)
        val record0 = ByteArray(108 + title.size)
        putU16be(record0, 0, compression)
        putU32be(record0, 4, textLength.toLong())
        putU16be(record0, 8, 1)
        putU16be(record0, 12, encryption)
        "MOBI".toByteArray(Charsets.ISO_8859_1).copyInto(record0, 16)
        putU32be(record0, 20, 0x5C)
        putU32be(record0, 28, 65001)
        putU32be(record0, 16 + 0x54, 108)
        putU32be(record0, 16 + 0x58, title.size.toLong())
        title.copyInto(record0, 108)
        val header = ByteArray(78)
        "Field Water".toByteArray(Charsets.ISO_8859_1).copyInto(header, 0)
        "BOOK".toByteArray(Charsets.ISO_8859_1).copyInto(header, 60)
        "MOBI".toByteArray(Charsets.ISO_8859_1).copyInto(header, 64)
        putU16be(header, 76, 2)
        val record0At = 78 + 16
        val textAt = record0At + record0.size
        val out = ByteArray(textAt + text.size)
        header.copyInto(out)
        putU32be(out, 78, record0At.toLong())
        putU32be(out, 86, textAt.toLong())
        record0.copyInto(out, record0At)
        text.copyInto(out, textAt)
        return out
    }

    private fun oleFile(streams: List<Pair<String, ByteArray>>): ByteArray {
        val sector = 512
        data class Alloc(val name: String, val bytes: ByteArray, val start: Int, val sectors: Int)
        var next = 2
        val allocs = streams.map { (name, bytes) ->
            val count = maxOf(1, (bytes.size + sector - 1) / sector)
            val alloc = Alloc(name, bytes, next, count)
            next += count
            alloc
        }
        val file = ByteArray(sector * (next + 1))
        byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte(), 0xA1.toByte(), 0xB1.toByte(), 0x1A, 0xE1.toByte())
            .copyInto(file)
        putU16(file, 0x1A, 3)
        putU16(file, 0x1C, 0xFFFE)
        putU16(file, 0x1E, 9)
        putU16(file, 0x20, 6)
        putU32(file, 0x2C, 1)
        putU32(file, 0x30, 1)
        putU32(file, 0x38, 4096)
        putU32(file, 0x3C, 0xFFFFFFFE)
        putU32(file, 0x44, 0xFFFFFFFE)
        putU32(file, 0x4C, 0)
        putU32(file, 0x50, 0xFFFFFFFF)
        for (index in 0 until 128) putU32(file, sector + index * 4, 0xFFFFFFFF)
        putU32(file, sector, 0xFFFFFFFD)
        putU32(file, sector + 4, 0xFFFFFFFE)
        allocs.forEach { alloc ->
            for (part in 0 until alloc.sectors) {
                val id = alloc.start + part
                val link = if (part == alloc.sectors - 1) 0xFFFFFFFEL else (id + 1).toLong()
                putU32(file, sector + id * 4, link)
            }
            alloc.bytes.copyInto(file, (alloc.start + 1) * sector)
        }
        writeOleEntry(file, sector * 2, "Root Entry", 5, 0xFFFFFFFE, 0)
        allocs.forEachIndexed { index, alloc ->
            writeOleEntry(file, sector * 2 + (index + 1) * 128, alloc.name, 2, alloc.start.toLong(), alloc.bytes.size)
        }
        return file
    }

    private fun writeOleEntry(file: ByteArray, offset: Int, name: String, type: Int, start: Long, size: Int) {
        name.toByteArray(Charsets.UTF_16LE).copyInto(file, offset)
        putU16(file, offset + 64, (name.length + 1) * 2)
        file[offset + 66] = type.toByte()
        putU32(file, offset + 116, start)
        putU32(file, offset + 120, size.toLong())
    }

    private fun biff(type: Int, payload: ByteArray): ByteArray {
        val out = ByteArray(4 + payload.size)
        putU16(out, 0, type)
        putU16(out, 2, payload.size)
        payload.copyInto(out, 4)
        return out
    }

    private fun labelSst(row: Int, column: Int, index: Int): ByteArray {
        val payload = ByteArray(10)
        putU16(payload, 0, row)
        putU16(payload, 2, column)
        putU32(payload, 6, index.toLong())
        return biff(0x00FD, payload)
    }

    private fun number(row: Int, column: Int, value: Double): ByteArray {
        val payload = ByteArray(14)
        putU16(payload, 0, row)
        putU16(payload, 2, column)
        var bits = java.lang.Double.doubleToRawLongBits(value)
        for (index in 0 until 8) {
            payload[6 + index] = (bits and 0xFF).toByte()
            bits = bits ushr 8
        }
        return biff(0x0203, payload)
    }

    private fun pptRecord(version: Int, type: Int, payload: ByteArray): ByteArray {
        val out = ByteArray(8 + payload.size)
        putU16(out, 0, version)
        putU16(out, 2, type)
        putU32(out, 4, payload.size.toLong())
        payload.copyInto(out, 8)
        return out
    }

    private fun u16(value: Int): ByteArray = ByteArray(2).also { putU16(it, 0, value) }

    private fun u32(value: Long): ByteArray = ByteArray(4).also { putU32(it, 0, value) }

    private fun putU16(bytes: ByteArray, offset: Int, value: Int) {
        bytes[offset] = (value and 0xFF).toByte()
        bytes[offset + 1] = ((value ushr 8) and 0xFF).toByte()
    }

    private fun putU32(bytes: ByteArray, offset: Int, value: Long) {
        var rest = value
        for (index in 0 until 4) {
            bytes[offset + index] = (rest and 0xFF).toByte()
            rest = rest ushr 8
        }
    }

    private fun putU16be(bytes: ByteArray, offset: Int, value: Int) {
        bytes[offset] = ((value ushr 8) and 0xFF).toByte()
        bytes[offset + 1] = (value and 0xFF).toByte()
    }

    private fun putU32be(bytes: ByteArray, offset: Int, value: Long) {
        bytes[offset] = ((value ushr 24) and 0xFF).toByte()
        bytes[offset + 1] = ((value ushr 16) and 0xFF).toByte()
        bytes[offset + 2] = ((value ushr 8) and 0xFF).toByte()
        bytes[offset + 3] = (value and 0xFF).toByte()
    }

    private operator fun ByteArray.plus(other: ByteArray): ByteArray {
        val out = ByteArray(size + other.size)
        copyInto(out)
        other.copyInto(out, size)
        return out
    }

    private class CountingStream(private val inner: InputStream) : InputStream() {
        var maxRead: Int = 0
        var total: Long = 0

        override fun read(): Int {
            val value = inner.read()
            if (value >= 0) {
                total += 1
                maxRead = maxOf(maxRead, 1)
            }
            return value
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val count = inner.read(b, off, len)
            if (count > 0) {
                total += count
                maxRead = maxOf(maxRead, count)
            }
            return count
        }
    }
}
