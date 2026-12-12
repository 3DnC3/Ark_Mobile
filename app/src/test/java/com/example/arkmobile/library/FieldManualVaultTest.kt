package com.example.arkmobile.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FieldManualVaultTest {

    private val searchSample = """
        2458 publications match; 1 to 10 below.

        ## AFDP 1: The Air Force
        id: afdp_1_undated (2019, active, Air Force, AFDP, 20 pages)
        https://www.trex-arms.com/field-manual-vault/afdp-1-2019-06
        > Purpose: Air Force doctrine is the extant and emerging best practices...

        ## FM 3-25.26: Map Reading and Land Navigation
        id: fm_3-25-26_2001-07 (2001, superseded, Army, FM, 400 pages)
        https://www.trex-arms.com/field-manual-vault/fm-3-25-26-2001-07

        More: page 2.
    """.trimIndent()

    @Test
    fun categoriesAreTheSixPublishedOnes() {
        assertEquals(
            listOf(
                "Doctrine & Field Manuals",
                "Technical & Equipment Manuals",
                "Histories & Studies",
                "Standards, Tests & Policy",
                "Training & Courses",
                "Declassified & Intelligence",
            ),
            FieldManualVault.categories,
        )
    }

    @Test
    fun parseSearchTextExtractsTotalAndManuals() {
        val page = FieldManualVault.parseSearchText(searchSample)
        assertEquals(2458, page.total)
        assertEquals(2, page.manuals.size)
        val first = page.manuals[0]
        assertEquals("AFDP 1: The Air Force", first.heading)
        assertEquals("afdp_1_undated", first.id)
        assertEquals("2019, active, Air Force, AFDP, 20 pages", first.metadata)
        assertEquals("afdp-1-2019-06", first.slug)
        assertEquals("fm_3-25-26_2001-07", page.manuals[1].id)
    }

    @Test
    fun parsePublicationTextExtractsPdfAndEdition() {
        val text = """
            # AFDP 1: The Air Force
            id: afdp_1_undated
            Edition: 2019-06-03 (active)
            Air Force, AFDP, 20 pages

            Purpose: Air Force doctrine...

            Vault page: https://www.trex-arms.com/field-manual-vault/afdp-1-2019-06
            PDF: https://files.trex-arms.com/pdf/af/afdp/afdp_1_undated.pdf
            EPUB: https://files.trex-arms.com/epub/af/afdp/afdp_1_undated.epub
        """.trimIndent()
        val detail = FieldManualVault.parsePublicationText(text)
        assertNotNull(detail)
        assertEquals("AFDP 1: The Air Force", detail!!.heading)
        assertEquals("afdp_1_undated", detail.id)
        assertEquals("2019-06-03 (active)", detail.edition)
        assertEquals("https://files.trex-arms.com/pdf/af/afdp/afdp_1_undated.pdf", detail.pdfUrl)
        assertEquals("afdp_1_undated.pdf", detail.pdfFileName)
        assertEquals("afdp_1_undated.epub", detail.epubFileName)
        assertEquals(0L, detail.epubSizeBytes)
        assertEquals("afdp-1-2019-06", detail.slug)
    }

    @Test
    fun parsePublicationTextRejectsMissingPdf() {
        assertNull(FieldManualVault.parsePublicationText("# X\nid: x_1\nEdition: 2020-01-01 (active)\n"))
    }

    @Test
    fun extractToolTextUnwrapsSseDataLine() {
        val body = "event: message\ndata: {\"result\":{\"content\":[{\"type\":\"text\",\"text\":\"hello\"}]}}\n"
        assertEquals("hello", FieldManualVault.extractToolText(body))
        assertTrue(runCatching {
            FieldManualVault.extractToolText("data: {\"result\":{\"isError\":true,\"content\":[{\"type\":\"text\",\"text\":\"Publication not found\"}]}}")
        }.exceptionOrNull()?.message?.contains("Publication not found") == true)
    }
}
