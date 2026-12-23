package com.example.arkmobile.library

import com.example.arkmobile.storage.VolumeCapacity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CuratedZimCatalogTest {

    @Test
    fun catalogHasTheSheetEntries() {
        assertEquals(200, CuratedZimCatalog.zimEntries.size)
        assertTrue(CuratedZimCatalog.zimEntries.all { it.url.endsWith(".zim") })
        assertTrue(CuratedZimCatalog.zimEntries.all { it.url.contains("/zim/") })
        assertEquals(
            CuratedZimCatalog.zimEntries.map { it.title }.distinct().size,
            CuratedZimCatalog.zimEntries.size,
        )
        assertEquals(
            listOf(
                "Preparedness & Survival",
                "Medical & Health",
                "Food & Cooking",
                "Engineering & Technology",
                "General Reference",
                "Nature, Outdoor & Geophagy",
                "Science and Education",
                "Security and Privacy",
                "Other Interest",
            ),
            CuratedZimCatalog.categories,
        )
        assertEquals(23, CuratedZimCatalog.booksIn("Preparedness & Survival").size)
        assertEquals(22, CuratedZimCatalog.listedIn("Preparedness & Survival").size)
        assertTrue(
            CuratedZimCatalog.booksIn("Preparedness & Survival")
                .any { it.title == CuratedZimCatalog.SURVIVOR_LIBRARY_TITLE },
        )
        assertFalse(
            CuratedZimCatalog.listedIn("Preparedness & Survival")
                .any { it.title == CuratedZimCatalog.SURVIVOR_LIBRARY_TITLE },
        )
        assertEquals("01_Preparedness_Survival", CuratedZimCatalog.folderId("Preparedness & Survival"))
        assertEquals("06_Nature_Outdoor_Geography", CuratedZimCatalog.folderId("Nature, Outdoor & Geophagy"))
        assertEquals("09_Other_Interests", CuratedZimCatalog.folderId("Other Interest"))
        val first = CuratedZimCatalog.zimEntries.first()
        assertEquals("True prepper", first.title)
        assertEquals("1.3 GB", first.sizeLabel)
    }

    @Test
    fun prefixFolderAndDateDerivation() {
        val knots = CuratedZimCatalog.zimEntries.first { it.title == "Knots by Wikipedia" }
        assertEquals("wikipedia", knots.folder)
        assertEquals("wikipedia_en_knots_maxi_", knots.prefix)
        assertEquals("2026-10", knots.listedDate)
        val bricks = CuratedZimCatalog.zimEntries.first { it.title == "Bricks Q&A" }
        assertEquals("stack_exchange", bricks.folder)
        assertEquals("bricks.stackexchange.com_en_all_", bricks.prefix)
        val urban = CuratedZimCatalog.zimEntries.first { it.title == "Urban Prepper" }
        assertEquals("videos", urban.folder)
        assertEquals("urban-prepper_en_all_", urban.prefix)
        assertEquals("2026-11a", urban.listedDate)
        val disaster = CuratedZimCatalog.zimEntries.first { it.title == "Post Disaster Resource Library" }
        assertEquals("other", disaster.folder)
        assertEquals("zimgit-post-disaster_en_", disaster.prefix)
    }

    @Test
    fun newestInIndexPicksNewestDateForThePattern() {
        val index = """
            <a href="wikipedia_en_all_nopic_2026-03.zim">wikipedia_en_all_nopic_2026-03.zim</a>
            <a href="wikipedia_en_all_nopic_2026-06.zim">wikipedia_en_all_nopic_2026-06.zim</a>
            <a href="wikipedia_en_all_maxi_2026-08.zim">wikipedia_en_all_maxi_2026-08.zim</a>
            <a href="wikipedia_en_medicine_maxi_2026-10.zim">wikipedia_en_medicine_maxi_2026-10.zim</a>
        """.trimIndent()
        assertEquals(
            "wikipedia_en_all_nopic_2026-06.zim",
            CuratedZimCatalog.newestInIndex("wikipedia_en_all_nopic_", index),
        )
        assertEquals(null, CuratedZimCatalog.newestInIndex("wikivoyage_en_all_nopic_", index))
    }

    @Test
    fun newestUrlFallsBackToListedUrlWhenIndexMisses() {
        val entry = CuratedZimCatalog.zimEntries.first { it.title == "Knots by Wikipedia" }
        assertEquals(entry.url, CuratedZimCatalog.newestUrlFor(entry, null))
        assertEquals(
            "https://download.kiwix.org/zim/wikipedia/wikipedia_en_knots_maxi_2026-12.zim",
            CuratedZimCatalog.newestUrlFor(entry, """<a href="wikipedia_en_knots_maxi_2026-12.zim">x</a>"""),
        )
    }

    @Test
    fun installedAndUpdateDetectionUsesNewestInstalledEdition() {
        val names = listOf(
            "based.cooking_en_all_2026-01.zim",
            "based.cooking_en_all_2026-08.zim",
            "notes.pdf",
        )
        assertEquals(
            "based.cooking_en_all_2026-08.zim",
            CuratedZimCatalog.installedFor("based.cooking_en_all_", names),
        )
        assertFalse(
            CuratedZimCatalog.isUpdateAvailable(
                "based.cooking_en_all_", names, "based.cooking_en_all_2026-08.zim",
            ),
        )
        assertTrue(
            CuratedZimCatalog.isUpdateAvailable(
                "based.cooking_en_all_", names, "based.cooking_en_all_2027-01.zim",
            ),
        )
    }

    private fun sampleEntry() = CuratedZim(
        title = "Based Cooking",
        url = "https://download.kiwix.org/zim/zimit/based.cooking_en_all_2026-08.zim",
        category = "Food & Cooking",
        sizeLabel = "1 MB",
    )

    private fun resolved(entry: CuratedZim, fileName: String, size: Long = 1_000L) = ResolvedCurated(
        entry = entry,
        resolvedFileName = fileName,
        resolvedUrl = "https://download.kiwix.org/zim/${entry.folder}/$fileName",
        sizeBytes = size,
        sha256Url = "",
    )

    private fun evaluate(
        entry: CuratedZim,
        resolved: ResolvedCurated?,
        installed: List<String>,
        capacity: VolumeCapacity?,
        downloadState: WikipediaTierState? = null,
    ) = CuratedZimCatalog.evaluate(entry, resolved, installed, capacity, { 0L }, { downloadState })

    @Test
    fun installedEntriesLeaveTheSelection() {
        val installedEntry = sampleEntry()
        val waiting = installedEntry.copy(
            title = "Ready.gov",
            url = "https://download.kiwix.org/zim/zimit/ready.gov_en_all_2026-10.zim",
        )
        val cards = listOf(
            CuratedCard(
                installedEntry,
                resolved(installedEntry, installedEntry.fileName),
                WikipediaTierState.ALREADY_INSTALLED,
                0L,
                "Installed.",
            ),
            CuratedCard(
                waiting,
                resolved(waiting, waiting.fileName),
                WikipediaTierState.AVAILABLE,
                10L,
                "Not installed.",
            ),
        )
        assertEquals(
            listOf(waiting),
            CuratedZimCatalog.withoutInstalled(listOf(installedEntry, waiting), cards),
        )
    }

    @Test
    fun evaluateInstalledUpdateAndAvailableStates() {
        val entry = sampleEntry()
        val capacity = VolumeCapacity(totalBytes = 10_000L, availableBytes = 9_000L)
        val newest = resolved(entry, "based.cooking_en_all_2026-08.zim")
        assertEquals(
            WikipediaTierState.ALREADY_INSTALLED,
            evaluate(entry, newest, listOf("based.cooking_en_all_2026-08.zim"), capacity).state,
        )
        assertEquals(
            WikipediaTierState.UPDATE_AVAILABLE,
            evaluate(entry, resolved(entry, "based.cooking_en_all_2027-01.zim"), listOf("based.cooking_en_all_2026-08.zim"), capacity).state,
        )
        assertEquals(
            WikipediaTierState.AVAILABLE,
            evaluate(entry, newest, emptyList(), capacity).state,
        )
        assertEquals(
            WikipediaTierState.NOT_IN_CATALOG,
            evaluate(entry, null, emptyList(), capacity).state,
        )
    }

    @Test
    fun evaluateGreyOutsWhenNewArchiveWouldBreachTheReserve() {
        val entry = sampleEntry()
        // usable = 200 - 50 = 150; file needs 1000 with the old edition present.
        val small = VolumeCapacity(totalBytes = 1_000L, availableBytes = 200L)
        val card = evaluate(entry, resolved(entry, "based.cooking_en_all_2026-08.zim"), listOf("based.cooking_en_all_2026-01.zim"), small)
        assertEquals(WikipediaTierState.INSUFFICIENT_STORAGE, card.state)
        val failed = evaluate(
            entry, resolved(entry, "based.cooking_en_all_2026-08.zim"), emptyList(), small,
            downloadState = WikipediaTierState.FAILED,
        )
        assertEquals(WikipediaTierState.FAILED, failed.state)
    }

    @Test
    fun queueRecordsAcceptCuratedTierKeys() {
        val records = listOf(
            WikipediaDownloadQueue.Record(
                tierKey = "curated:based.cooking_en_all_",
                catalogId = "based.cooking_en_all",
                fileName = "based.cooking_en_all_2026-08.zim",
                url = "https://download.kiwix.org/zim/zimit/based.cooking_en_all_2026-08.zim",
                expectedBytes = 15_000_000L,
                sha256Url = "https://download.kiwix.org/zim/zimit/based.cooking_en_all_2026-08.zim.sha256",
                state = WikipediaDownloadQueue.State.QUEUED,
                updatedAtEpochMs = 7L,
            ),
        )
        assertEquals(records, WikipediaDownloadQueue.decode(WikipediaDownloadQueue.encode(records)))
    }
}
