package com.example.arkmobile.shared.offline

import com.example.arkmobile.shared.model.downloadAllowed
import com.example.arkmobile.shared.model.nextSmallerQwen
import com.example.arkmobile.shared.model.rangeStart
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OfflineTest {
    @Test
    fun distanceUsesMetersThenKilometers() {
        val meters = haversineMeters(39.0, -76.0, 39.0, -76.01)
        assertTrue(meters in 800.0..1000.0)
        assertTrue(formatDistance(850.0, false).endsWith(" m"))
        assertTrue(formatDistance(2_500.0, false).endsWith(" km"))
        assertTrue(formatDistance(100.0, true).endsWith(" ft"))
        assertTrue(formatDistance(2_000.0, true).endsWith(" mi"))
    }

    @Test
    fun readinessAveragesCappedRatios() {
        assertEquals(0.0, readiness(emptyList()))
        assertEquals(0.5, readiness(listOf(Stock(1, 2), Stock(5, 1, excluded = true))))
        assertEquals(1.0, readiness(listOf(Stock(9, 3))))
    }

    @Test
    fun blankTitleUsesFiveWords() {
        assertEquals("one two three four five", noteTitle("", "one two three four five six"))
        assertEquals("Kept", noteTitle(" Kept ", "ignored"))
    }

    @Test
    fun interruptedNoteKeepsThePreviousText() {
        assertEquals("old", commitNote("old", "new", renameSucceeded = false))
        assertEquals("new", commitNote("old", "new", renameSucceeded = true))
    }

    @Test
    fun missingBibleDoesNotInventAVerse() {
        val missing = "The Bible database is not in this build."
        assertEquals(missing, bibleReply(null, missing))
        assertFalse(bibleReply(null, missing).contains("Genesis"))
        assertEquals("No matches.", bibleReply("", missing))
        assertTrue(bibleShowsChapter(""))
        assertFalse(bibleShowsChapter("manna"))
    }

    @Test
    fun storageFilterAndSort() {
        val rows = listOf(
            StorageEntry("b.txt", "b.txt", false, 10, 2),
            StorageEntry("a.pmtiles", "a.pmtiles", false, 50, 1),
            StorageEntry("dir", "dir", true, 0, 3),
        )
        assertEquals(listOf("a.pmtiles"), filterStorage(rows, "", "maps").map { it.name })
        assertEquals(listOf("dir", "b.txt", "a.pmtiles"), sortStorage(rows, 4).map { it.name })
    }

    @Test
    fun downloadRefusalAndSmallerModel() {
        assertFalse(downloadAllowed(100, com.example.arkmobile.shared.model.ModelCatalog.byId("qwen3.5-0.8b")!!))
        assertEquals(0L, rangeStart(0L))
        assertEquals(40L, rangeStart(40L))
        val smaller = nextSmallerQwen("qwen3.5-4b")
        assertEquals("qwen3.5-2b", smaller?.id)
        assertNull(nextSmallerQwen("qwen3.5-0.8b"))
    }
}
