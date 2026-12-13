package com.example.arkmobile.document.extractors

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class EpubBookTest {

    private fun epubBytes(extraEntries: Map<String, String> = emptyMap()): ByteArray {
        val container = """<?xml version="1.0" encoding="UTF-8"?>
            <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
              <rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles>
            </container>"""
        val opf = """<?xml version="1.0" encoding="UTF-8"?>
            <package xmlns="http://www.idpf.org/2007/opf" version="3.0">
              <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                <dc:title>Map Reading and Land Navigation</dc:title>
              </metadata>
              <manifest>
                <item id="chap2" href="chap2.xhtml" media-type="application/xhtml+xml"/>
                <item id="chap1" href="chap1.xhtml" media-type="application/xhtml+xml"/>
                <item id="css" href="style.css" media-type="text/css"/>
              </manifest>
              <spine>
                <itemref idref="chap1"/>
                <itemref idref="chap2"/>
              </spine>
            </package>"""
        val chap1 = """<html xmlns="http://www.w3.org/1999/xhtml"><head><title>Terrain Features</title>
            <script>evil()</script></head><body><h1>Terrain Features</h1>
            <p>Ridges &amp; valleys &lt;shape&gt; the ground.</p></body></html>"""
        val chap2 = """<html xmlns="http://www.w3.org/1999/xhtml"><head></head><body>
            <h2>Using a Compass</h2><p>Hold the compass level.</p></body></html>"""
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
            add("OEBPS/chap1.xhtml", chap1)
            add("OEBPS/chap2.xhtml", chap2)
            add("OEBPS/style.css", "body { color: black; }")
            for ((name, content) in extraEntries) add(name, content)
        }
        return out.toByteArray()
    }

    @Test
    fun parsesTitleAndSpineOrder() {
        val parsed = EpubBookParser.parse(ByteArrayInputStream(epubBytes()))
        assertEquals("Map Reading and Land Navigation", parsed.book.title)
        assertEquals(listOf("OEBPS/chap1.xhtml", "OEBPS/chap2.xhtml"), parsed.book.chapters.map { it.href })
        assertEquals("Terrain Features", parsed.book.chapters[0].title)
        assertEquals("Using a Compass", parsed.book.chapters[1].title)
    }

    @Test
    fun chapterTextStripsScriptsAndDecodesEntities() {
        val parsed = EpubBookParser.parse(ByteArrayInputStream(epubBytes()))
        val text = EpubBookParser.chapterText(parsed.entries.getValue("OEBPS/chap1.xhtml"))
        assertTrue(text.contains("Terrain Features"))
        assertTrue(text.contains("Ridges & valleys <shape> the ground."))
        assertFalse(text.contains("evil()"))
    }

    @Test
    fun parseSkipsBinaryAssets() {
        val parsed = EpubBookParser.parse(
            ByteArrayInputStream(epubBytes(mapOf("OEBPS/cover.jpg" to "not-an-image"))),
        )
        assertFalse(parsed.entries.containsKey("OEBPS/cover.jpg"))
        assertTrue(parsed.entries.containsKey("OEBPS/chap1.xhtml"))
    }

    @Test
    fun extractionSkipsZipSlipEntries() {
        val root = File(System.getProperty("java.io.tmpdir"), "ark-epub-${System.nanoTime()}").apply { mkdirs() }
        val source = File(root, "book.epub")
        source.writeBytes(epubBytes(mapOf("../evil.txt" to "pwned", "OEBPS/extra.txt" to "hello")))
        val target = File(root, "out")
        val book = EpubBookParser.extractToDirectory(source, target)
        assertEquals(2, book.chapters.size)
        assertFalse(File(root, "evil.txt").exists())
        assertTrue(File(target, "OEBPS/chap1.xhtml").isFile)
        assertTrue(File(target, "OEBPS/extra.txt").isFile)
        source.delete()
        root.deleteRecursively()
    }
}
