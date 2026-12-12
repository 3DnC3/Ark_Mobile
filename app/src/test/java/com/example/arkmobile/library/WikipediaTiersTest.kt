package com.example.arkmobile.library

import com.example.arkmobile.storage.VolumeCapacity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WikipediaTiersTest {

    private fun entry(fileName: String, size: Long = 1_000L, updated: String = "2026-09-18T00:00:00Z") =
        KiwixEntry(
            id = "id-$fileName",
            title = "Wikipedia",
            summary = "",
            language = "eng",
            category = "wikipedia",
            arkCategory = "08_General_Reference",
            publisher = "Kiwix",
            updated = updated,
            sizeBytes = size,
            downloadUrl = "https://download.kiwix.org/zim/wikipedia/$fileName",
            sha256Url = "https://download.kiwix.org/zim/wikipedia/$fileName.sha256",
            sha256Checksum = null,
            license = "CC BY-SA",
            mimeType = "application/x-zim",
            variant = "Standard",
        )

    @Test
    fun tiersAreCumulativeByRank() {
        assertTrue(WikipediaTiers.isCumulative())
        assertEquals(
            listOf(WikipediaTier.ESSENTIAL, WikipediaTier.STANDARD, WikipediaTier.COMPREHENSIVE),
            WikipediaTier.entries.toList(),
        )
        assertEquals(0, WikipediaTier.ESSENTIAL.rank)
        assertEquals(2, WikipediaTier.COMPREHENSIVE.rank)
    }

    @Test
    fun resolvesNewestEntryPerTierAndIgnoresOtherFlavors() {
        val entries = listOf(
            entry("wikipedia_en_top_mini_2026-06.zim"),
            entry("wikipedia_en_top_mini_2026-09.zim"),
            entry("wikipedia_en_top1m_mini_2026-11.zim"),
            entry("wikipedia_en_all_maxi_2026-08.zim"),
            entry("wikipedia_en_all_nopic_2026-06.zim", size = 49L),
            entry("wikipedia_en-simple_all_mini_2026-09.zim", size = 5L),
            entry("wikipedia_en_medical_maxi_2026-01.zim", size = 9L),
        )
        val resolved = WikipediaTiers.resolve(entries)
        assertEquals("wikipedia_en_top_mini_2026-09.zim", WikipediaTiers.fileNameOf(resolved[WikipediaTier.ESSENTIAL]!!))
        assertEquals("wikipedia_en_top1m_mini_2026-11.zim", WikipediaTiers.fileNameOf(resolved[WikipediaTier.STANDARD]!!))
        assertEquals("wikipedia_en_all_maxi_2026-08.zim", WikipediaTiers.fileNameOf(resolved[WikipediaTier.COMPREHENSIVE]!!))
        assertEquals(3, resolved.size)
    }

    @Test
    fun tierAndDateParsing() {
        assertEquals(WikipediaTier.ESSENTIAL, WikipediaTiers.tierOfFileName("wikipedia_en_top_mini_2026-09.zim"))
        assertEquals(WikipediaTier.STANDARD, WikipediaTiers.tierOfFileName("wikipedia_en_top1m_mini_2026-11.zim"))
        assertEquals(WikipediaTier.COMPREHENSIVE, WikipediaTiers.tierOfFileName("wikipedia_en_all_maxi_2026-02.zim"))
        assertNull(WikipediaTiers.tierOfFileName("wikipedia_en_all_nopic_2026-06.zim"))
        assertNull(WikipediaTiers.tierOfFileName("wikipedia_en-simple_all_mini_2026-09.zim"))
        assertEquals("2026-09", WikipediaTiers.dateOfFileName("wikipedia_en_top_mini_2026-09.zim"))
        assertNull(WikipediaTiers.dateOfFileName("wikipedia_en_top_mini.zim"))
    }

    @Test
    fun updateDetectionComparesDatesWithinTheSameTier() {
        val installed = "wikipedia_en_top_mini_2026-06.zim"
        assertTrue(WikipediaTiers.isUpdateAvailable(installed, entry("wikipedia_en_top_mini_2026-09.zim")))
        assertFalse(WikipediaTiers.isUpdateAvailable(installed, entry("wikipedia_en_top_mini_2026-06.zim")))
        assertFalse(WikipediaTiers.isUpdateAvailable(installed, entry("wikipedia_en_top_mini_2026-01.zim")))
        assertFalse(WikipediaTiers.isUpdateAvailable(installed, entry("wikipedia_en_top1m_mini_2026-11.zim")))
    }

    @Test
    fun currentInstalledPicksHighestTierThenNewest() {
        val names = listOf(
            "wikipedia_en_top_mini_2026-09.zim",
            "wikipedia_en_top1m_mini_2026-04.zim",
            "wikipedia_en_top1m_mini_2026-11.zim",
            "notes.pdf",
        )
        assertEquals("wikipedia_en_top1m_mini_2026-11.zim", WikipediaTiers.currentInstalled(names))
        assertNull(WikipediaTiers.currentInstalled(listOf("notes.pdf")))
    }

    private fun evaluate(
        tier: WikipediaTier,
        entry: KiwixEntry?,
        installed: String?,
        capacity: VolumeCapacity?,
        partial: Long = 0L,
        downloadState: WikipediaTierState? = null,
    ) = WikipediaTiers.evaluate(
        tier = tier,
        entry = entry,
        installedFileName = installed,
        capacity = capacity,
        partialBytesForFile = { partial },
        downloadStateForFile = { downloadState },
    )

    @Test
    fun eligibilityGreyOutAtTheReserveBoundary() {
        val capacity = VolumeCapacity(totalBytes = 1_000L, availableBytes = 200L) // usable 150
        val fits = evaluate(WikipediaTier.ESSENTIAL, entry("wikipedia_en_top_mini_2026-09.zim", size = 150L), null, capacity)
        assertEquals(WikipediaTierState.AVAILABLE, fits.state)
        assertEquals(150L, fits.requiredNowBytes)
        val tooBig = evaluate(WikipediaTier.ESSENTIAL, entry("wikipedia_en_top_mini_2026-09.zim", size = 151L), null, capacity)
        assertEquals(WikipediaTierState.INSUFFICIENT_STORAGE, tooBig.state)
        val belowReserve = VolumeCapacity(totalBytes = 1_000L, availableBytes = 40L)
        val blocked = evaluate(WikipediaTier.ESSENTIAL, entry("wikipedia_en_top_mini_2026-09.zim", size = 10L), null, belowReserve)
        assertEquals(WikipediaTierState.INSUFFICIENT_STORAGE, blocked.state)
    }

    @Test
    fun eligibilityInstalledUpdateAndUnknownStates() {
        val capacity = VolumeCapacity(totalBytes = 10_000L, availableBytes = 9_000L)
        val installed = evaluate(
            WikipediaTier.ESSENTIAL,
            entry("wikipedia_en_top_mini_2026-09.zim"),
            "wikipedia_en_top_mini_2026-09.zim",
            capacity,
        )
        assertEquals(WikipediaTierState.ALREADY_INSTALLED, installed.state)
        val update = evaluate(
            WikipediaTier.ESSENTIAL,
            entry("wikipedia_en_top_mini_2026-09.zim"),
            "wikipedia_en_top_mini_2026-06.zim",
            capacity,
        )
        assertEquals(WikipediaTierState.UPDATE_AVAILABLE, update.state)
        val missing = evaluate(WikipediaTier.STANDARD, null, null, capacity)
        assertEquals(WikipediaTierState.NOT_IN_CATALOG, missing.state)
        val unknownSize = evaluate(
            WikipediaTier.ESSENTIAL,
            entry("wikipedia_en_top_mini_2026-09.zim", size = 0L),
            null,
            capacity,
        )
        assertEquals(WikipediaTierState.AVAILABLE, unknownSize.state)
    }

    @Test
    fun eligibilityDownloadingAndFailedTakePrecedence() {
        val capacity = VolumeCapacity(totalBytes = 1_000L, availableBytes = 60L) // usable 10
        val entry = entry("wikipedia_en_top_mini_2026-09.zim", size = 500L)
        val downloading = evaluate(WikipediaTier.ESSENTIAL, entry, null, capacity, downloadState = WikipediaTierState.DOWNLOADING)
        assertEquals(WikipediaTierState.DOWNLOADING, downloading.state)
        val failed = evaluate(WikipediaTier.ESSENTIAL, entry, null, capacity, partial = 400L, downloadState = WikipediaTierState.FAILED)
        assertEquals(WikipediaTierState.FAILED, failed.state)
        assertEquals(100L, failed.requiredNowBytes)
    }

    @Test
    fun queueRecordsRoundTripThroughJson() {
        val records = listOf(
            WikipediaDownloadQueue.Record(
                tierKey = "essential",
                catalogId = "abc",
                fileName = "wikipedia_en_top_mini_2026-09.zim",
                url = "https://download.kiwix.org/zim/wikipedia/wikipedia_en_top_mini_2026-09.zim",
                expectedBytes = 123L,
                sha256Url = "https://example.test/x.sha256",
                state = WikipediaDownloadQueue.State.FAILED,
                error = "boom",
                updatedAtEpochMs = 42L,
            ),
        )
        val decoded = WikipediaDownloadQueue.decode(WikipediaDownloadQueue.encode(records))
        assertEquals(records, decoded)
        assertEquals(emptyList<WikipediaDownloadQueue.Record>(), WikipediaDownloadQueue.decode("{}"))
    }
}
