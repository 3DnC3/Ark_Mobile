package com.example.arkmobile

import com.example.arkmobile.library.ArchiveFile
import com.example.arkmobile.library.ArchiveTransfer
import com.example.arkmobile.library.CatalogEntry
import com.example.arkmobile.library.InternetArchive
import com.example.arkmobile.library.LibraryCatalog
import com.example.arkmobile.library.LibraryPaths
import com.example.arkmobile.library.TransferResult
import java.net.URLDecoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.net.ServerSocket
import java.nio.charset.StandardCharsets
import kotlin.coroutines.cancellation.CancellationException

class ArchiveLibraryTest {

    @Test
    fun downloadCategoryLabelsMapToLibraryFolders() {
        val expected = listOf(
            "04_Engineering_Technology" to "Engineering & Technology",
            "03_Food_Cooking" to "Food & Cooking",
            "08_General_Reference" to "General Reference",
            "02_Medical_Health" to "Medical & Health",
            "06_Nature_Outdoor_Geography" to "Nature, Outdoor & Geography",
            "09_Other_Interests" to "Other Interests",
            "01_Preparedness_Survival" to "Preparedness & Survival",
            "05_Science_Education" to "Science & Education",
            "07_Security_Privacy" to "Security & Privacy",
        )
        assertEquals(expected, LibraryPaths.categoryLabels)
        assertTrue(LibraryPaths.categoryLabels.all { (id, _) -> id in LibraryPaths.categories })
        assertFalse(LibraryPaths.categoryLabels.any { it.first == "09_Review_Unclassified" })
        assertTrue("09_Review_Unclassified" in LibraryPaths.categories)
    }

    @Test
    fun directUrlUsesTheItemServerAndEncodesTheFileName() {
        val url = InternetArchive.directFileUrl(
            server = "ia800503.us.archive.org",
            dir = "/3/items/a-tour-of-the-world",
            name = "A TOUR OF THE WORLD.pdf",
        )
        assertEquals(
            "https://ia800503.us.archive.org/3/items/a-tour-of-the-world/A%20TOUR%20OF%20THE%20WORLD.pdf",
            url,
        )
        assertNull(InternetArchive.directFileUrl("ia800503.us.archive.org", "/3/items/../secret", "a.pdf"))
    }

    @Test
    fun metadataParserReadsFilesAndSearchHits() {
        val item = InternetArchive.parseMetadata(
            """
            {
              "server": "ia800503.us.archive.org",
              "dir": "/3/items/a-tour-of-the-world",
              "metadata": { "identifier": "a-tour-of-the-world", "title": ["A TOUR OF THE WORLD"] },
              "files": [
                { "name": "A TOUR OF THE WORLD.pdf", "size": "1806193", "format": "Text PDF", "source": "original" },
                { "name": "secret.pdf", "size": "4", "private": true }
              ]
            }
            """.trimIndent(),
        )
        assertEquals("a-tour-of-the-world", item.identifier)
        assertEquals("A TOUR OF THE WORLD", item.title)
        assertEquals(1, item.files.size)
        assertEquals(1_806_193L, item.files[0].sizeBytes)
        val hits = InternetArchive.parseSearch(
            """{"response":{"docs":[{"identifier":"a-tour-of-the-world","title":"A TOUR OF THE WORLD"}]}}""",
        )
        assertEquals("a-tour-of-the-world", hits.single().identifier)
    }

    @Test
    fun searchQueryStaysOnTextDocuments() {
        val tiers = InternetArchive.searchTiers("  Where   There Is No Doctor ")
        assertTrue(tiers[0].startsWith("mediatype:texts AND"))
        assertTrue(tiers[0].contains("title:\"Where There Is No Doctor\""))
        assertFalse(tiers[0].contains("description:"))
        assertTrue(tiers[1].contains("title:(\"Where\" AND \"There\" AND \"Is\" AND \"No\" AND \"Doctor\")"))
        assertTrue(tiers[2].contains("description:\"Where There Is No Doctor\""))
        // Fallbacks for searches the precise tiers miss entirely: every
        // word in the description, every word anywhere, then progressively
        // shorter leading groups (5 terms -> 4, 3, 2).
        assertEquals(8, tiers.size)
        assertTrue(tiers[3].contains("description:(\"Where\" AND \"There\" AND \"Is\" AND \"No\" AND \"Doctor\")"))
        assertTrue(tiers[4].contains("AND (\"Where\" AND \"There\" AND \"Is\" AND \"No\" AND \"Doctor\")"))
        assertTrue(tiers[5].contains("AND (\"Where\" AND \"There\" AND \"Is\" AND \"No\")"))
        assertTrue(tiers[6].contains("AND (\"Where\" AND \"There\" AND \"Is\")"))
        assertTrue(tiers[7].contains("AND (\"Where\" AND \"There\")"))
        val single = InternetArchive.searchTiers("Foxfire")
        assertEquals(3, single.size)
        assertTrue(single[2].contains("AND \"Foxfire\""))
        assertTrue(tiers[0].contains("-mediatype:audio"))
        assertTrue(tiers[0].contains("-mediatype:movies"))
        assertTrue(tiers[0].contains("-mediatype:etree"))
        assertTrue(tiers[0].contains("-mediatype:software"))
        assertTrue(tiers[0].contains("-mediatype:collection"))
        val injected = InternetArchive.searchTiers("medical) OR mediatype:movies").first()
        assertTrue(injected.contains("title:\"medical) mediatype:movies\""))
        assertFalse(injected.contains(" OR mediatype:movies"))
        val url = InternetArchive.searchUrl("medical manual", 2)
        assertTrue(url.contains("page=2"))
        assertTrue(url.contains("rows=${InternetArchive.SEARCH_PAGE_SIZE}"))
        val decoded = URLDecoder.decode(url.substringAfter("q=").substringBefore("&"), "UTF-8")
        assertTrue(decoded.contains("title:\"medical manual\""))
        assertFalse(decoded.contains("description:"))
        assertTrue(decoded.contains("mediatype:texts"))
        val page = InternetArchive.parseSearchPage(
            """{"response":{"numFound":40,"docs":[{"identifier":"medical-manual","title":"Medical Manual"},{"identifier":"not valid","title":"Skip"}]}}""",
        )
        assertEquals(40, page.numFound)
        assertEquals(listOf("medical-manual"), page.hits.map { it.identifier })
        assertEquals("Medical Manual", page.hits.single().title)
    }

    @Test
    fun downloadableFilesKeepDocumentsAndSkipMetadata() {
        val files = listOf(
            ArchiveFile("manual.pdf", 10, "Text PDF"),
            ArchiveFile("manual_djvu.txt", 4, "DjVuTXT"),
            ArchiveFile("notes.doc", 8, "Microsoft Word"),
            ArchiveFile("manual_meta.xml", 2, "Metadata"),
            ArchiveFile("landing.html", 3, "HTML"),
            ArchiveFile("talk.mp3", 9, "VBR MP3"),
        )
        assertEquals(
            listOf("manual.pdf", "manual_djvu.txt", "notes.doc"),
            InternetArchive.downloadableFiles(files).map { it.name },
        )
        assertEquals("02_DOCUMENTS", LibraryPaths.topFolder("doc"))
    }

    @Test
    fun catalogRoundTripPreservesExistingEntries() {
        val original = listOf(
            CatalogEntry("Army Publications", "Army Publications.zim", "03_ZIM_ARCHIVES\\01_Preparedness_Survival\\Army Publications.zim", ".zim", 8232396997L, 7.667, "01_Preparedness_Survival", null),
            CatalogEntry("Ready.gov", "Ready.gov.zim", "03_ZIM_ARCHIVES\\01_Preparedness_Survival\\Ready.gov.zim", ".zim", 100L, 0.0, "01_Preparedness_Survival", null),
        )
        val parsed = LibraryCatalog.parse(LibraryCatalog.toJson(original))
        assertEquals(original.map { it.relativePath }, parsed.map { it.relativePath })
        assertEquals(original.map { it.sizeBytes }, parsed.map { it.sizeBytes })
        assertEquals(listOf(null, null), parsed.map { it.downloadUrl })
    }

    @Test
    fun installAppendsWithoutDroppingOrOverwriting() {
        val root = tempDir()
        val catalog = File(root, "library_catalog.json")
        val kept = CatalogEntry("kept", "kept.pdf", "02_DOCUMENTS\\08_General_Reference\\kept.pdf", ".pdf", 4L, 0.0, "08_General_Reference", null)
        LibraryCatalog.writeAtomically(catalog, listOf(kept))
        val destination = File(root, "new.pdf")
        val partial = File(root, "new.pdf.partial")
        partial.writeBytes("%PDF".toByteArray())
        val added = kept.copy(id = "added", filename = "new.pdf", relativePath = "02_DOCUMENTS\\08_General_Reference\\new.pdf", downloadUrl = "https://example.test/new.pdf")
        assertNull(LibraryCatalog.install(catalog, partial, destination, added))
        val entries = LibraryCatalog.read(catalog)
        assertEquals(listOf("kept", "added"), entries.map { it.id })
        assertEquals(4L, entries[1].sizeBytes)
        assertFalse(partial.exists())
        val again = File(root, "again.partial")
        again.writeBytes("%PDF-more".toByteArray())
        val duplicate = LibraryCatalog.install(catalog, again, destination, added)
        assertEquals("That file is already in the library.", duplicate)
        assertEquals(2, LibraryCatalog.read(catalog).size)
        assertEquals(4, destination.length().toInt())
    }

    @Test
    fun failedTransferDoesNotCreateTheFinalFile() {
        val root = tempDir()
        val partial = File(root, "page.pdf.partial")
        val body = "<!DOCTYPE html><html><body>not a file</body></html>".toByteArray()
        ScriptServer { htmlResponse(body) }.use { server ->
            val result = ArchiveTransfer.download(
                url = server.url,
                partial = partial,
                expectedBytes = body.size.toLong(),
                extension = "pdf",
                onProgress = { _, _ -> },
                cancelled = { false },
            )
            assertTrue(result is TransferResult.Failure)
            assertFalse(partial.exists())
            assertFalse(File(root, "page.pdf").exists())
        }
    }

    @Test
    fun streamsASmallPdfAndChecksItsSize() {
        val root = tempDir()
        val partial = File(root, "note.pdf.partial")
        val body = ByteArray(64 * 1024) { index -> if (index < 8) "%PDF-1.4"[index].code.toByte() else 'A'.code.toByte() }
        ScriptServer { fileResponse(body, "application/pdf") }.use { server ->
            var last = 0L
            val result = ArchiveTransfer.download(
                url = server.url,
                partial = partial,
                expectedBytes = body.size.toLong(),
                extension = "pdf",
                onProgress = { written, _ -> last = written },
                cancelled = { false },
            )
            assertTrue(result is TransferResult.Success)
            assertEquals(body.size.toLong(), (result as TransferResult.Success).bytes)
            assertEquals(body.size.toLong(), last)
            assertTrue(partial.readBytes().copyOf(5).decodeToString() == "%PDF-")
        }
    }

    @Test
    fun roundedLabelWithNoExactSizeTransfersUsingServerLength() {
        val root = tempDir()
        val partial = File(root, "infographic.pdf.partial")
        // The real Survival Codex "Eat Safe Food after a Power Outage" PDF.
        // Its page shows "1.6 MB", which is a rounded label, not an exact size.
        val body = ByteArray(1_675_372) { index ->
            if (index < 8) "%PDF-1.7"[index].code.toByte() else 'A'.code.toByte()
        }
        ScriptServer { fileResponse(body, "application/pdf") }.use { server ->
            var lastTotal = 0L
            val result = ArchiveTransfer.download(
                url = server.url,
                partial = partial,
                // Survival Codex only has a rounded display label; the service
                // passes 0/null so the server Content-Length is authoritative.
                expectedBytes = null,
                extension = "pdf",
                onProgress = { _, total -> lastTotal = total },
                cancelled = { false },
            )
            assertTrue(result.toString(), result is TransferResult.Success)
            assertEquals(1_675_372L, (result as TransferResult.Success).bytes)
            assertEquals(1_675_372L, lastTotal)
            assertEquals(1_675_372, partial.length().toInt())
        }
    }

    @Test
    fun exactMetadataMismatchIsStillRejected() {
        val root = tempDir()
        val partial = File(root, "pinned.pdf.partial")
        val body = ByteArray(32) { index ->
            if (index < 8) "%PDF-1.7"[index].code.toByte() else 'A'.code.toByte()
        }
        ScriptServer { fileResponse(body, "application/pdf") }.use { server ->
            val result = ArchiveTransfer.download(
                url = server.url,
                partial = partial,
                expectedBytes = 33L,
                extension = "pdf",
                onProgress = { _, _ -> },
                cancelled = { false },
            )
            assertTrue(result is TransferResult.Failure)
            assertTrue((result as TransferResult.Failure).message.contains("metadata says 33"))
            assertFalse(partial.exists())
        }
    }

    @Test
    fun shortBodyForAHugeLengthStaysSmallAndResumable() {
        val root = tempDir()
        val partial = File(root, "huge.zim.partial")
        val head = byteArrayOf(0x5A, 0x49, 0x4D, 0x04) + ByteArray(96) { 0 }
        ScriptServer {
            val header = "HTTP/1.1 200 OK\r\nContent-Type: application/octet-stream\r\nContent-Length: 5000000000\r\nConnection: close\r\n\r\n"
            header.toByteArray(StandardCharsets.US_ASCII) + head
        }.use { server ->
            val result = ArchiveTransfer.download(
                url = server.url,
                partial = partial,
                expectedBytes = 5_000_000_000L,
                extension = "zim",
                onProgress = { _, _ -> },
                cancelled = { false },
            )
            assertTrue(result is TransferResult.Failure)
            assertTrue((result as TransferResult.Failure).resumable)
            assertTrue(partial.length() in 1..4096)
        }
    }

    @Test
    fun cancelDoesNotLeaveACatalogEntry() {
        val root = tempDir()
        val catalog = File(root, "library_catalog.json")
        LibraryCatalog.writeAtomically(
            catalog,
            listOf(CatalogEntry("kept", "kept.pdf", "kept.pdf", ".pdf", 1L, 0.0, "08_General_Reference", null)),
        )
        val partial = File(root, "cancel.pdf.partial")
        val body = ByteArray(200_000) { if (it < 5) "%PDF-"[it].code.toByte() else 'B'.code.toByte() }
        var reads = 0
        ScriptServer { fileResponse(body, "application/pdf") }.use { server ->
            try {
                ArchiveTransfer.download(
                    url = server.url,
                    partial = partial,
                    expectedBytes = body.size.toLong(),
                    extension = "pdf",
                    onProgress = { _, _ -> },
                    cancelled = { reads++ > 0 },
                )
                throw AssertionError("Cancel should stop the download")
            } catch (e: CancellationException) {
                assertTrue(e.message?.contains("cancelled") == true)
            }
        }
        assertEquals(listOf("kept"), LibraryCatalog.read(catalog).map { it.id })
        assertFalse(File(root, "cancel.pdf").exists())
    }

    @Test
    fun resumeAppendsTheRemainingBytes() {
        val root = tempDir()
        val partial = File(root, "note.pdf.partial")
        val full = ByteArray(32) { index -> if (index < 8) "%PDF-1.4"[index].code.toByte() else 'C'.code.toByte() }
        partial.writeBytes(full.copyOf(16))
        ScriptServer { headers ->
            val range = headers["range"]
            assertEquals("bytes=16-", range)
            val rest = full.copyOfRange(16, 32)
            val head = "HTTP/1.1 206 Partial Content\r\nContent-Type: application/pdf\r\n" +
                "Content-Range: bytes 16-31/32\r\nContent-Length: ${rest.size}\r\nConnection: close\r\n\r\n"
            head.toByteArray(StandardCharsets.US_ASCII) + rest
        }.use { server ->
            val result = ArchiveTransfer.download(
                url = server.url,
                partial = partial,
                expectedBytes = 32L,
                extension = "pdf",
                onProgress = { _, _ -> },
                cancelled = { false },
            )
            assertTrue(result.toString(), result is TransferResult.Success)
            assertEquals(32, partial.length().toInt())
        }
    }

    @Test
    fun resumeWhenPartialAlreadyCompleteSucceedsOn416() {
        val root = tempDir()
        val partial = File(root, "note.pdf.partial")
        val full = ByteArray(32) { index -> if (index < 8) "%PDF-1.4"[index].code.toByte() else 'C'.code.toByte() }
        partial.writeBytes(full)
        ScriptServer { headers ->
            assertEquals("bytes=32-", headers["range"])
            val head = "HTTP/1.1 416 Range Not Satisfiable\r\nContent-Range: bytes */32\r\nConnection: close\r\n\r\n"
            head.toByteArray(StandardCharsets.US_ASCII)
        }.use { server ->
            // No expected size from metadata: the 416 total alone proves completion.
            val result = ArchiveTransfer.download(
                url = server.url,
                partial = partial,
                expectedBytes = null,
                extension = "pdf",
                onProgress = { _, _ -> },
                cancelled = { false },
            )
            assertTrue(result.toString(), result is TransferResult.Success)
            assertEquals(32, partial.length().toInt())
        }
    }

    @Test
    fun liveArchivePdfDownloadsAndUpdatesACopyOfTheCatalog() {
        assumeTrue(System.getenv("ARK_LIVE_ARCHIVE") == "1")
        val item = InternetArchive.fetchItem("a-tour-of-the-world")
        val file = item.files.first { it.name.endsWith(".pdf", ignoreCase = true) }
        val url = InternetArchive.directFileUrl(item.server, item.dir, file.name)
        assertTrue(url!!.startsWith("https://"))
        val root = tempDir()
        val placed = LibraryPaths.place(root, "08_General_Reference", file.name, "pdf")!!
        val result = ArchiveTransfer.download(
            url = url,
            partial = placed.partial,
            expectedBytes = file.sizeBytes,
            extension = "pdf",
            onProgress = { _, _ -> },
            cancelled = { false },
        )
        assertTrue(result.toString(), result is TransferResult.Success)
        assertEquals(file.sizeBytes, placed.partial.length())
        val header = placed.partial.inputStream().use { input ->
            val buffer = ByteArray(5)
            val count = input.read(buffer)
            buffer.copyOf(count.coerceAtLeast(0))
        }
        assertEquals("%PDF-", header.toString(Charsets.US_ASCII))
        val catalog = File(root, "04_CATALOG/library_catalog.json")
        val existing = CatalogEntry("kept", "kept.zim", "03_ZIM_ARCHIVES\\08_General_Reference\\kept.zim", ".zim", 10L, 0.0, "08_General_Reference", null)
        LibraryCatalog.writeAtomically(catalog, listOf(existing))
        val error = LibraryCatalog.install(
            catalog,
            placed.partial,
            placed.destination,
            CatalogEntry(
                id = item.identifier,
                filename = placed.fileName,
                relativePath = placed.relativePath,
                extension = placed.extension,
                sizeBytes = file.sizeBytes,
                sizeGB = LibraryCatalog.sizeGb(file.sizeBytes),
                category = "08_General_Reference",
                downloadUrl = url,
            ),
        )
        assertNull(error)
        val entries = LibraryCatalog.read(catalog)
        assertEquals(listOf("kept", item.identifier), entries.map { it.id })
        assertEquals(file.sizeBytes, entries[1].sizeBytes)
        assertTrue(placed.destination.isFile)
        val duplicate = LibraryCatalog.install(
            catalog,
            File(root, "unused.partial").also { it.writeBytes(byteArrayOf(1)) },
            placed.destination,
            entries[1],
        )
        assertEquals("That file is already in the library.", duplicate)
        assertEquals(2, LibraryCatalog.read(catalog).size)
        placed.destination.delete()
    }

    private fun tempDir(): File = File(System.getProperty("java.io.tmpdir"), "ark-archive-${System.nanoTime()}").apply { mkdirs() }

    private fun fileResponse(body: ByteArray, type: String): ByteArray {
        val head = "HTTP/1.1 200 OK\r\nContent-Type: $type\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
        return head.toByteArray(StandardCharsets.US_ASCII) + body
    }

    private fun htmlResponse(body: ByteArray): ByteArray = fileResponse(body, "text/html")

    private class ScriptServer(
        private val handler: (Map<String, String>) -> ByteArray,
    ) : AutoCloseable {
        private val socket = ServerSocket(0)
        val url = "http://127.0.0.1:${socket.localPort}/file"
        private val thread = Thread {
            try {
                while (!socket.isClosed) {
                    val client = socket.accept()
                    client.soTimeout = 5_000
                    client.use { connection ->
                        val reader = connection.getInputStream().bufferedReader(StandardCharsets.US_ASCII)
                        reader.readLine()
                        val headers = linkedMapOf<String, String>()
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                            val parts = line.split(":", limit = 2)
                            if (parts.size == 2) headers[parts[0].lowercase()] = parts[1].trim()
                        }
                        val output = connection.getOutputStream()
                        output.write(handler(headers))
                        output.flush()
                    }
                }
            } catch (_: Exception) {
            }
        }.apply { isDaemon = true; start() }

        override fun close() {
            socket.close()
        }
    }
}
