package com.example.arkmobile.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ZimTextTest {
    @Test
    fun readerUrlRoundTripsSpacesAndKeepsTheArchivePath() {
        val url = ZimText.zimUrl("A/Foo Bar")
        assertEquals("https://zim.local/A/Foo%20Bar", url)
        assertEquals("A/Foo Bar", ZimText.pathFromUrl(url))
        assertEquals("A/Foo Bar", ZimText.pathFromUrl("$url#section"))
        assertNull(ZimText.pathFromUrl("https://example.com/A/Foo"))
        val directory = ZimText.zimUrl("C/www.nhs.uk/medicines/")
        assertEquals("https://zim.local/C/www.nhs.uk/medicines/", directory)
        assertEquals("C/www.nhs.uk/medicines/", ZimText.pathFromUrl("$directory#a"))
        assertEquals(
            "www.nhs.uk/medicines/aciclovir/",
            ZimText.webPath("https://www.nhs.uk/medicines/aciclovir/"),
        )
        assertNull(ZimText.webPath(directory))
    }

    @Test
    fun fragmentsArePreservedForAnchorNavigation() {
        val url = ZimText.zimUrl("A/Foo Bar", "See also")
        assertEquals("https://zim.local/A/Foo%20Bar#See%20also", url)
        assertEquals("See also", ZimText.fragmentFromUrl(url))
        assertEquals("A/Foo Bar", ZimText.pathFromUrl(url))
        assertEquals("", ZimText.fragmentFromUrl(ZimText.zimUrl("A/Foo")))
        assertEquals("", ZimText.fragmentFromUrl("https://example.com/x"))
        assertEquals("https://zim.local/A/Foo", ZimText.zimUrl("A/Foo", ""))
    }

    @Test
    fun htmlBecomesPlainTextWithoutScriptOrTags() {
        val html = "<html><style>body{}</style><script>alert(1)</script><p>Boil &amp; simmer</p></html>"
        val plain = ZimText.plain("text/html; charset=utf-8", html.toByteArray())
        assertEquals("Boil & simmer", plain)
        assertTrue(ZimText.prompt(plain, "How do I cook?").contains("Question: How do I cook?"))
    }
}
