package com.example.arkmobile

import com.example.arkmobile.library.ArchiveHit
import com.example.arkmobile.library.InternetArchive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InternetArchiveDedupTest {

    @Test
    fun sameTitleSameAuthorKeepsMostUpdatedEdition() {
        val hits = listOf(
            ArchiveHit("old-edition", "Where There Is No Doctor", "Werner, David", "2001-01-01", "2020-01-01"),
            ArchiveHit("mid-edition", "Where there is no doctor", "David Werner", "2014-06-01", "2021-01-01"),
            ArchiveHit("new-edition", "Where There Is No Doctor!", "David Werner", "2023-03-15", "2022-01-01"),
        )
        val deduped = InternetArchive.dedupeHits(hits)
        assertEquals(listOf("new-edition"), deduped.map { it.identifier })
    }

    @Test
    fun sameTitleDifferentAuthorsAreKept() {
        val hits = listOf(
            ArchiveHit("werner-edition", "Where There Is No Doctor", "David Werner", "2023-01-01", ""),
            ArchiveHit("smith-edition", "Where There Is No Doctor", "Jane Smith", "2010-01-01", ""),
        )
        assertEquals(
            listOf("werner-edition", "smith-edition"),
            InternetArchive.dedupeHits(hits).map { it.identifier },
        )
    }

    @Test
    fun initialAndBlankCreatorVariantsCollapseIntoAuthoredCopy() {
        val hits = listOf(
            ArchiveHit("initial-form", "Where There Is No Doctor", "d Werner", "2001-01-01", ""),
            ArchiveHit("blank-creator", "Where There Is No Doctor", "", "2010-01-01", ""),
            ArchiveHit("full-form", "Where There Is No Doctor", "David Werner", "2023-01-01", ""),
            ArchiveHit("hindi-edition", "WHERE THERE IS NO DOCTOR - HINDI - DAVID WERNER", "David Werner", "2015-01-01", ""),
        )
        assertEquals(
            listOf("full-form", "hindi-edition"),
            InternetArchive.dedupeHits(hits).map { it.identifier },
        )
    }

    @Test
    fun authorSuffixInTitleDoesNotSplitDuplicateGroup() {
        val hits = listOf(
            ArchiveHit("d-werner", "Where There Is No Doctor A Village Health Care Handbook d Werner", "d Werner", "2001-01-01", ""),
            ArchiveHit("plain-subtitle", "Where there is no doctor : a village health care handbook", "", "2010-01-01", ""),
            ArchiveHit("full-name", "Where There Is No Doctor A Village Health Care Handbook David Werner", "David Werner", "2023-01-01", ""),
        )
        assertEquals(
            listOf("full-name"),
            InternetArchive.dedupeHits(hits).map { it.identifier },
        )
    }

    @Test
    fun blankCreatorSuffixAndMultiAuthorFormsCollapse() {
        val hits = listOf(
            ArchiveHit("suffix-blank", "Where There Is No Doctor A Village Health Care Handbook d Werner", "", "", "2016-01-01"),
            ArchiveHit("dated-single", "Where there is no doctor : a village health care handbook", "Werner, David, 1934-", "1983-01-01", ""),
            ArchiveHit("multi-author", "Where There Is No Doctor A Village Health Care Handbook David Werner", "David Werner, Carol Thuman, Jane Maxwell", "1992-06-10", "2026-01-01"),
        )
        assertEquals(
            listOf("multi-author"),
            InternetArchive.dedupeHits(hits).map { it.identifier },
        )
    }

    @Test
    fun addedDateBreaksDateTiesAndOrderIsPreserved() {
        val hits = listOf(
            ArchiveHit("first", "Alpha Book", "Ann Author", "2020-01-01", "2020-06-01"),
            ArchiveHit("other", "Beta Book", "Bob Writer", "2019-01-01", "2019-06-01"),
            ArchiveHit("first-newer", "Alpha Book", "Author, Ann", "2020-01-01", "2023-06-01"),
        )
        assertEquals(
            listOf("first-newer", "other"),
            InternetArchive.dedupeHits(hits).map { it.identifier },
        )
    }

    @Test
    fun parseSearchPageDedupesAndKeepsServerTotal() {
        val json = """
            {"response":{"numFound":42,"docs":[
              {"identifier":"old1","title":"Field Manual","creator":"US Army","date":"1990-01-01","addeddate":"2015-01-01"},
              {"identifier":"new1","title":"Field Manual","creator":"Army, US","date":"2020-01-01","addeddate":"2016-01-01"},
              {"identifier":"other1","title":"Cooking Basics","creator":"Ann Cook","date":"2018-01-01","addeddate":"2018-02-01"}
            ]}}
        """.trimIndent()
        val page = InternetArchive.parseSearchPage(json)
        assertEquals(42, page.numFound)
        assertEquals(listOf("new1", "other1"), page.hits.map { it.identifier })
        assertEquals("Army, US", page.hits.first().creator)
    }

    @Test
    fun searchUrlRequestsCreatorAndDates() {
        val url = InternetArchive.searchUrl("field manual", 1)
        assertTrue(url.contains("fl[]=creator"))
        assertTrue(url.contains("fl[]=date"))
        assertTrue(url.contains("fl[]=addeddate"))
    }
}
