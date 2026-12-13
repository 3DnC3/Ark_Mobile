package com.example.arkmobile.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownAndCsvTest {

    @Test
    fun markdownHeadingsBoldCodeAndLists() {
        val html = MarkdownHtml.convert(
            """
            # Title <script>alert(1)</script>
            Some **bold** and *italic* and `code` text.
            - first
            - second
            1. one
            2. two
            ```
            val x = 1 < 2
            ```
            """.trimIndent(),
        )
        assertTrue(html.contains("<h1>Title &lt;script&gt;alert(1)&lt;/script&gt;</h1>"))
        assertTrue(html.contains("<strong>bold</strong>"))
        assertTrue(html.contains("<em>italic</em>"))
        assertTrue(html.contains("<code>code</code>"))
        assertTrue(html.contains("<ul><li>first</li><li>second</li></ul>"))
        assertTrue(html.contains("<ol><li>one</li><li>two</li></ol>"))
        assertTrue(html.contains("<pre>val x = 1 &lt; 2"))
        assertFalse(html.contains("<script>alert"))
    }

    @Test
    fun markdownLinksOnlyHttp() {
        val html = MarkdownHtml.convert("[ok](https://example.com) [no](javascript:alert(1))")
        assertTrue(html.contains("<a href=\"https://example.com\">ok</a>"))
        assertFalse(html.contains("javascript:"))
    }

    @Test
    fun csvParsesQuotedCommasAndEscapedQuotes() {
        val rows = CsvParser.parse("Name,Note\n\"Smith, John\",\"Say \"\"hi\"\"\"\nplain,row\n")
        assertEquals(3, rows.size)
        assertEquals(listOf("Name", "Note"), rows[0])
        assertEquals(listOf("Smith, John", "Say \"hi\""), rows[1])
        assertEquals(listOf("plain", "row"), rows[2])
    }

    @Test
    fun csvSkipsBlankLinesAndHandlesCrlf() {
        val rows = CsvParser.parse("a,b\r\n\r\nc,d\r\n")
        assertEquals(listOf(listOf("a", "b"), listOf("c", "d")), rows)
    }
}
