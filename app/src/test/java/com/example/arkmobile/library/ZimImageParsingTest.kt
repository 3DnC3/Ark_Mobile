package com.example.arkmobile.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ZimImageParsingTest {

    @Test
    fun extractsImgSourcesInOrder() {
        val html = """
            <p>hi</p><img src="a/one.jpg" alt="x">
            <IMG SRC='b/two.png'>
            <img alt="y" src="../shared/three.webp">
            <img src="data:image/png;base64,AAAA">
        """.trimIndent()
        assertEquals(
            listOf("a/one.jpg", "b/two.png", "../shared/three.webp", "data:image/png;base64,AAAA"),
            ZimImageParsing.extractImageSources(html),
        )
    }

    @Test
    fun prefersDataSrcOverPlaceholderSrc() {
        // Wikipedia-style lazy loading: src is a tiny SVG placeholder,
        // the real raster image lives in data-src.
        val html = """
            <img src="data:image/svg+xml;charset=UTF-8,%3Csvg%3E" data-src="images/real/photo.jpg" alt="x">
            <picture><source srcset="images/from-source.webp 1x, images/big.webp 2x"><img src="images/fallback.png"></picture>
        """.trimIndent()
        assertEquals(
            listOf("images/real/photo.jpg", "images/from-source.webp", "images/fallback.png"),
            ZimImageParsing.extractImageSources(html),
        )
    }

    @Test
    fun resolvesRelativeAndRootPaths() {
        assertEquals(
            "A/images/flower.jpg",
            ZimImageParsing.resolveImagePath("A/Taraxacum_officinale", "images/flower.jpg"),
        )
        assertEquals(
            "shared/three.webp",
            ZimImageParsing.resolveImagePath("A/Taraxacum_officinale", "../shared/three.webp"),
        )
        assertEquals(
            "images/root.jpg",
            ZimImageParsing.resolveImagePath("A/B/C", "/images/root.jpg"),
        )
        assertEquals(
            "A/images/flower.jpg",
            ZimImageParsing.resolveImagePath("A/B", "./images/flower.jpg"),
        )
    }

    @Test
    fun rejectsExternalAndEscapingPaths() {
        assertNull(ZimImageParsing.resolveImagePath("A/B", "https://example.com/x.jpg"))
        assertNull(ZimImageParsing.resolveImagePath("A/B", "data:image/png;base64,AAAA"))
        assertNull(ZimImageParsing.resolveImagePath("A/B", ""))
        // Escaping above the root clamps to the root instead of rejecting:
        // root-level articles still reference "../images/...".
        assertEquals(
            "etc/passwd",
            ZimImageParsing.resolveImagePath("A/B", "../../etc/passwd"),
        )
        assertEquals(
            "images/flower.jpg",
            ZimImageParsing.resolveImagePath("Dandelion", "../images/flower.jpg"),
        )
    }

    @Test
    fun stripsQueryAndFragment() {
        assertEquals(
            "A/img.jpg",
            ZimImageParsing.resolveImagePath("A/B", "img.jpg?v=2#frag"),
        )
    }

    @Test
    fun displayableMimesAreRasterOnly() {
        assertTrue(ZimImageParsing.isDisplayableImageMime("image/jpeg"))
        assertTrue(ZimImageParsing.isDisplayableImageMime("IMAGE/PNG"))
        assertTrue(!ZimImageParsing.isDisplayableImageMime("image/svg+xml"))
        assertEquals("jpg", ZimImageParsing.extensionForMime("image/jpeg"))
        assertEquals("webp", ZimImageParsing.extensionForMime("image/webp"))
    }
}
