package com.example.arkmobile.pack

import com.example.arkmobile.document.extractors.EpubBookParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class PackImportPlanTest {

    @Test
    fun cleanTextKeepsThePageAndSplitsTableCells() {
        val plan = PackIndexPlan.plan("sample-valve.txt", CLEAN)
        println("clean usable=${plan.usable} score=${plan.score} message=${plan.message.ifBlank { "(none)" }}")
        println("clean chunks=${plan.chunks.joinToString { "${it.kind}:${it.sectionTitle}:${it.body}:p${it.pageNumber}" }}")
        assertTrue(plan.usable)
        assertEquals(100, plan.score)
        assertEquals("", plan.message)
        val passage = plan.chunks.single { it.kind == "passage" }
        assertEquals(1, passage.pageNumber)
        assertTrue(passage.body.contains("sample valve note"))
        val cells = plan.chunks.filter { it.kind == "table_cell" }
        assertEquals(listOf("column one", "column two"), cells.map { it.sectionTitle })
        assertEquals(listOf("alpha cell", "bravo cell"), cells.map { it.body })
        assertTrue(cells.all { it.pageNumber == 1 })
    }

    @Test
    fun scannedMarkerIsNotIndexed() {
        val extracted = "[Page 1]\n[Page 1: no extractable text. OCR may be required.]"
        val plan = PackIndexPlan.plan("scanned.pdf", extracted)
        println("scanned usable=${plan.usable} score=${plan.score} message=${plan.message}")
        assertFalse(plan.usable)
        assertEquals(0, plan.score)
        assertEquals(PackIndexPlan.SCANNED, plan.message)
        assertTrue(plan.chunks.isEmpty())
    }

    @Test
    fun garbledTextIsNotIndexed() {
        val plan = PackIndexPlan.plan("garbled.pdf", "A".repeat(10) + "\u0001".repeat(100))
        println("garbled usable=${plan.usable} score=${plan.score} message=${plan.message}")
        assertFalse(plan.usable)
        assertEquals(PackIndexPlan.GARBLED, plan.message)
        assertTrue(plan.chunks.isEmpty())
    }

    @Test
    fun filenameAloneIsNotIndexed() {
        val plan = PackIndexPlan.plan("sample-valve.txt", "sample valve")
        println("filename usable=${plan.usable} score=${plan.score} message=${plan.message}")
        assertFalse(plan.usable)
        assertEquals(PackIndexPlan.FILENAME_ONLY, plan.message)
        assertTrue(plan.chunks.isEmpty())
    }

    @Test
    fun epubTableBecomesItsOwnChunk() {
        val parsed = EpubBookParser.parse(ByteArrayInputStream(epubBytes()))
        val html = String(parsed.entries.getValue("OEBPS/chap1.xhtml"), Charsets.UTF_8)
        val cells = HtmlTables.cells(html)
        assertEquals(listOf("alpha cell", "bravo cell"), cells.map { it.text })
        val extracted = buildString {
            val prose = EpubBookParser.chapterText(HtmlTables.withoutTables(html).toByteArray())
            append("[Notes]\n").append(prose).append("\n\n")
            append("[Notes]\n| column one | column two |\n| alpha cell | bravo cell |\n")
        }
        val plan = PackIndexPlan.plan("sample-valve.epub", extracted)
        println("epub usable=${plan.usable} score=${plan.score} cells=${plan.chunks.filter { it.kind == "table_cell" }.map { it.body }}")
        assertTrue(plan.usable)
        assertEquals(listOf("alpha cell", "bravo cell"), plan.chunks.filter { it.kind == "table_cell" }.map { it.body })
        assertTrue(plan.chunks.any { it.kind == "passage" && it.body.contains("sample valve note") })
        val oneCell = "[Notes]\n| column one |\n| alpha cell |"
        val one = PackIndexPlan.plan("sample-valve.epub", oneCell)
        println("epub one-cell kind=${one.chunks.singleOrNull()?.kind} title=${one.chunks.singleOrNull()?.sectionTitle} body=${one.chunks.singleOrNull()?.body}")
        assertEquals("table_cell", one.chunks.single().kind)
        assertEquals("Notes / column one", one.chunks.single().sectionTitle)
        assertEquals("alpha cell", one.chunks.single().body)
    }

    private fun epubBytes(): ByteArray {
        val container = """<?xml version="1.0"?>
            <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
              <rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles>
            </container>"""
        val opf = """<?xml version="1.0"?>
            <package xmlns="http://www.idpf.org/2007/opf" version="3.0">
              <metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>Sample</dc:title></metadata>
              <manifest><item id="c" href="chap1.xhtml" media-type="application/xhtml+xml"/></manifest>
              <spine><itemref idref="c"/></spine>
            </package>"""
        val chapter = """<html xmlns="http://www.w3.org/1999/xhtml"><body>
            <h1>Notes</h1>
            <p>The sample valve note is a placeholder drill.</p>
            <table><tr><th>column one</th><th>column two</th></tr>
            <tr><td>alpha cell</td><td>bravo cell</td></tr></table>
            </body></html>"""
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            fun add(name: String, content: String) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            add("mimetype", "application/epub+zip")
            add("META-INF/container.xml", container)
            add("OEBPS/content.opf", opf)
            add("OEBPS/chap1.xhtml", chapter)
        }
        return out.toByteArray()
    }

    private companion object {
        val CLEAN = """
            [Page 1]
            The sample valve note is a placeholder drill. This is not a real procedure.

            | column one | column two |
            | --- | --- |
            | alpha cell | bravo cell |
        """.trimIndent()
    }
}
