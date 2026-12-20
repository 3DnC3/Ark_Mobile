package com.example.arkmobile.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InternetArchiveResolveTest {

    private val item = ArchiveItem(
        identifier = "a-tour-of-the-world",
        title = "A Tour of the World",
        server = "ia800503.us.archive.org",
        dir = "/3/items/a-tour-of-the-world",
        files = emptyList(),
        alternateServers = listOf("ia600503.us.archive.org"),
    )
    private val file = ArchiveFile("A TOUR OF THE WORLD.pdf", 1_806_193, "Text PDF")

    @Test
    fun candidatesTryEachHostThenTheArchiveEndpoint() {
        val urls = InternetArchive.candidateFileUrls(item, file.name)
        assertEquals(
            listOf(
                "https://ia800503.us.archive.org/3/items/a-tour-of-the-world/A%20TOUR%20OF%20THE%20WORLD.pdf",
                "https://ia600503.us.archive.org/3/items/a-tour-of-the-world/A%20TOUR%20OF%20THE%20WORLD.pdf",
                "https://archive.org/download/a-tour-of-the-world/A%20TOUR%20OF%20THE%20WORLD.pdf",
            ),
            urls,
        )
    }

    @Test
    fun candidatesStillIncludeArchiveEndpointWhenServerIsMissing() {
        val broken = item.copy(server = "", alternateServers = emptyList())
        assertEquals(
            listOf("https://archive.org/download/a-tour-of-the-world/A%20TOUR%20OF%20THE%20WORLD.pdf"),
            InternetArchive.candidateFileUrls(broken, file.name),
        )
    }

    @Test
    fun resolveFallsThroughBrokenHostsToTheWorkingCandidate() {
        val tried = mutableListOf<String>()
        val resolved = InternetArchive.resolveFileUrl(item, file) { url ->
            tried += url
            when {
                url.contains("ia800503") -> throw IllegalStateException("HTTP 404")
                url.contains("ia600503") -> KiwixCatalog.HeadResult(file.sizeBytes, "application/pdf")
                else -> error("should not reach the archive endpoint")
            }
        }
        assertEquals(item.alternateServers.single(), resolved!!.url.substringAfter("https://").substringBefore('/'))
        assertEquals(file.sizeBytes, resolved.sizeBytes)
        assertEquals(2, tried.size)
    }

    @Test
    fun resolveSkipsHtmlErrorPagesAndWrongSizes() {
        val resolved = InternetArchive.resolveFileUrl(item, file) { url ->
            when {
                url.contains("ia800503") -> KiwixCatalog.HeadResult(512, "text/html")
                url.contains("ia600503") -> KiwixCatalog.HeadResult(999, "application/pdf")
                else -> KiwixCatalog.HeadResult(file.sizeBytes, "application/pdf")
            }
        }
        assertTrue(resolved!!.url.startsWith("https://archive.org/download/a-tour-of-the-world/"))
    }

    @Test
    fun resolveFallsBackToArchiveEndpointWhenOffline() {
        val resolved = InternetArchive.resolveFileUrl(item, file) { throw java.io.IOException("offline") }
        assertEquals(
            "https://archive.org/download/a-tour-of-the-world/A%20TOUR%20OF%20THE%20WORLD.pdf",
            resolved!!.url,
        )
        assertEquals(file.sizeBytes, resolved.sizeBytes)
    }

    @Test
    fun rejectsUnsafeNamesForCanonicalEndpoint() {
        assertNull(InternetArchive.canonicalFileUrl("a-tour-of-the-world", "../secret.pdf"))
        assertNull(InternetArchive.canonicalFileUrl("not valid", "book.pdf"))
    }

    @Test
    fun metadataParserReadsAlternateHosts() {
        val parsed = InternetArchive.parseMetadata(
            """
            {
              "server": "ia800503.us.archive.org",
              "d1": "ia800503.us.archive.org",
              "d2": "ia600503.us.archive.org",
              "dir": "/3/items/example",
              "metadata": { "identifier": "example", "title": "Example" },
              "files": [{ "name": "book.pdf", "size": "10", "format": "Text PDF" }]
            }
            """.trimIndent(),
        )
        assertEquals(listOf("ia800503.us.archive.org", "ia600503.us.archive.org"), parsed.alternateServers)
    }
}
