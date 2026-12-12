package com.example.arkmobile.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CuratedInternetArchiveCatalogTest {

    @Test
    fun catalogHas98Searches() {
        assertEquals(98, CuratedInternetArchiveCatalog.entries.size)
        assertTrue(CuratedInternetArchiveCatalog.entries.all { it.searchUrl.startsWith("https://archive.org/search?query=") })
        assertEquals(
            CuratedInternetArchiveCatalog.entries.map { it.title }.distinct().size,
            CuratedInternetArchiveCatalog.entries.size,
        )
    }

    @Test
    fun titlePhraseQueriesAreExtractedAsPlainText() {
        assertEquals(
            "Where There Is No Doctor",
            CuratedInternetArchiveEntry.queryOf("https://archive.org/search?query=title%3A%22Where+There+Is+No+Doctor%22"),
        )
        assertEquals(
            "Gray's Anatomy",
            CuratedInternetArchiveEntry.queryOf("https://archive.org/search?query=title%3A%22Gray%27s+Anatomy%22"),
        )
        assertEquals(
            "Complete Guide to Home Canning",
            CuratedInternetArchiveEntry.queryOf("https://archive.org/search?query=title%3A%22Complete+Guide+to+Home+Canning%22"),
        )
    }

    @Test
    fun plainQueriesDecodePlusAndPercentEscapes() {
        assertEquals(
            "wilderness medicine",
            CuratedInternetArchiveEntry.queryOf("https://archive.org/search?query=wilderness+medicine"),
        )
        assertEquals(
            "US Army survival manual",
            CuratedInternetArchiveEntry.queryOf("https://archive.org/search?query=US+Army+survival+manual"),
        )
    }

    @Test
    fun firstAndLastEntriesAreThePublishedOnes() {
        assertEquals(
            "Where There Is No Doctor",
            CuratedInternetArchiveCatalog.entries.first().title,
        )
        assertEquals(
            "Physics Handbooks",
            CuratedInternetArchiveCatalog.entries.last().title,
        )
    }
}
