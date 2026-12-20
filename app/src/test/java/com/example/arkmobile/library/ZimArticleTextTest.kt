package com.example.arkmobile.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ZimArticleTextTest {
    @Test
    fun htmlKeepsStructureAndDropsChrome() {
        val html = """
            <html lang="en">
            <head>
              <title>Amoxicillin</title>
              <script>var secret = "DROPME";</script>
              <style>.x{color:red}</style>
            </head>
            <body>
              <nav>Home</nav>
              <div class="mw-editsection">edit</div>
              <div id="toc">contents</div>
              <h2>Dosage</h2>
              <p>Take one <a href="https://example.test/dose">tablet</a> daily.</p>
              <ul><li>Morning</li><li>Night</li></ul>
              <table>
                <tr><th>Drug</th><th>Dose</th></tr>
                <tr><td>Amoxicillin</td><td>500 mg</td></tr>
              </table>
              <a href="#top">Back</a>
              <a href="javascript:void(0)">Click</a>
            </body>
            </html>
        """.trimIndent()
        val rendered = ZimArticleText.render("text/html", html.toByteArray(), "fr")
        assertEquals("en", rendered.language)
        assertEquals("Amoxicillin", rendered.title)
        assertTrue(rendered.text.contains("[Dosage]"))
        assertTrue(rendered.text.contains("tablet (https://example.test/dose)"))
        assertTrue(rendered.text.contains("- Morning"))
        assertTrue(rendered.text.contains("- Night"))
        assertTrue(rendered.text.contains("Drug"))
        assertTrue(rendered.text.contains("500 mg"))
        assertTrue(rendered.text.contains("Back"))
        assertTrue(rendered.text.contains("Click"))
        assertFalse(rendered.text.contains("DROPME"))
        assertFalse(rendered.text.contains("Home"))
        assertFalse(rendered.text.contains("contents"))
        assertFalse(rendered.text.contains("javascript:"))
        assertFalse(rendered.text.contains("#top"))
        val split = PassageText.splitResult(rendered.title!!, rendered.text)
        assertEquals("Dosage", split.drafts.first { it.sectionTitle == "Dosage" }.sectionTitle)
        assertTrue(split.drafts.any { it.text.contains("tablet") })
    }

    @Test
    fun plainAndMarkdownStayReadable() {
        val plain = ZimArticleText.render("text/plain", "Keep this sentence.".toByteArray(), null)
        assertEquals("Keep this sentence.", plain.text)
        val markdown = ZimArticleText.render(
            "text/markdown",
            "# Brewing\n\nHeat the water.".toByteArray(),
            "en",
        )
        assertTrue(markdown.text.contains("[Brewing]"))
        assertTrue(markdown.text.contains("Heat the water."))
        assertEquals("en", markdown.language)
    }
}
