package com.example.arkmobile.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TopicCatalogTest {

    @Test
    fun readinessGroupsHostedAndLinkedFilesByShelf() {
        val catalog = ReadinessLibraryCatalog.parse(
            """
            {
              "shelves": [
                {
                  "id": "red-cross",
                  "name": "Red Cross",
                  "items": [
                    {"t": "Ready Checklist", "b": 325098, "k": "pdf", "u": "https://www.redcross.org/files/Ready-Checklist.pdf"},
                    {"t": "A web page", "k": "page", "u": "https://www.redcross.org/prepare"}
                  ]
                },
                {
                  "id": "fema-and-ready-gov",
                  "name": "FEMA and Ready.gov",
                  "items": [
                    {"t": "12 Ways to Prepare", "b": 265666, "k": "pdf", "f": "FEMA and Ready.gov/12 Ways to Prepare.pdf"},
                    {"t": "Heat page", "b": 12000, "k": "page", "f": "CDC/Heat.html"}
                  ]
                }
              ]
            }
            """.trimIndent(),
        )
        assertEquals(listOf("Red Cross", "FEMA and Ready.gov"), catalog.topics)
        val checklist = catalog.filesIn("Red Cross").single()
        assertEquals("pdf", checklist.extension)
        assertEquals("02_Medical_Health", checklist.folderId)
        assertEquals("https://www.redcross.org/files/Ready-Checklist.pdf", checklist.url)
        assertFalse(checklist.url.contains(' '))
        val fema = catalog.filesIn("FEMA and Ready.gov")
        assertEquals(2, fema.size)
        assertTrue(fema[0].url.startsWith("https://readyisonyou.com/library/file/"))
        assertTrue(fema[0].url.contains("12%20Ways%20to%20Prepare.pdf"))
        assertEquals("html", fema[1].extension)
        assertTrue(fema[0].fileName.endsWith(".pdf"))
        assertEquals(265666L, fema[0].exactSizeBytes)
    }

    @Test
    fun universityReadsTopicSectionsAndPdfLinks() {
        val html = """
            <nav id="guide-topics"><h2>Browse by topic</h2></nav>
            <section class="tg-section" id="guides-navigation">
              <h2>Navigation &amp; trip planning</h2>
              <ul>
                <li class="tg-row">
                  <div><h3>Finding Your Way</h3><small>U.S. Geological Survey · 2 pages</small></div>
                  <a href="https://thesurvivaluniversity.com/wp-content/uploads/2026/11/Finding-Your-Way.pdf">Download PDF</a>
                </li>
              </ul>
            </section>
            <section class="tg-section" id="guides-food-water">
              <h2>Food, nutrition &amp; safe water</h2>
              <ul>
                <li class="tg-row">
                  <h3>Boil Water</h3>
                  <a href="/wp-content/uploads/2026/11/Boil-Water.pdf">Download PDF</a>
                </li>
              </ul>
            </section>
            <section class="tg-section" id="guides-radio">
              <h2>Ham, GMRS, FRS &amp; emergency radio</h2>
              <h3 class="tg-radio-subhead">Frequency lists and channel cards</h3>
              <ul>
                <li class="tg-row">
                  <h4>FRS, GMRS, MURS and NOAA Frequency Card</h4>
                  <a href="https://thesurvivaluniversity.com/wp-content/uploads/2026/11/Frequency-Card.pdf">Download PDF</a>
                </li>
              </ul>
            </section>
        """.trimIndent()
        val catalog = SurvivalUniversityCatalog.parse(html)
        assertEquals(
            listOf(
                "Navigation & trip planning",
                "Food, nutrition & safe water",
                "Ham, GMRS, FRS & emergency radio",
            ),
            catalog.topics,
        )
        val map = catalog.filesIn("Navigation & trip planning").single()
        assertEquals("Finding Your Way", map.title)
        assertEquals("2 pages", map.sizeLabel)
        assertEquals(0L, map.exactSizeBytes)
        assertEquals("06_Nature_Outdoor_Geography", map.folderId)
        assertTrue(map.url.endsWith("Finding-Your-Way.pdf"))
        assertEquals("03_Food_Cooking", catalog.filesIn("Food, nutrition & safe water").single().folderId)
        assertEquals(
            "FRS, GMRS, MURS and NOAA Frequency Card",
            catalog.filesIn("Ham, GMRS, FRS & emergency radio").single().title,
        )
        assertEquals("04_Engineering_Technology", catalog.filesIn("Ham, GMRS, FRS & emergency radio").single().folderId)
        assertTrue(catalog.files.all { it.fileName.endsWith(".pdf") })
    }

    @Test
    fun codexReadsTopicsAndResolvesTheDocumentPdf() {
        val html = """
            <h2>The field manuals. Free to read.</h2>
            <h2>FIRST AID</h2>
            <a href="/pages/library/fm-4-25-11-first-aid">
              <h3>First Aid</h3><span>2002 PDF · 2.6 MB</span>
            </a>
            <a href="/pages/library/cdc-about-heat-and-your-health"><h3>About Heat and Your Health</h3></a>
            <h2>FOOD</h2>
            <a href="https://survivalcodex.com/pages/library/usda-aib-539-complete-guide-to-home-canning">
              <h3>Complete Guide to Home Canning</h3>
              <a href="//survivalcodex.com/cdn/shop/files/canning.pdf?v=9">PDF · 16.5 MB</a>
            </h3>
        """.trimIndent()
        val catalog = SurvivalCodexCatalog.parse(html)
        assertEquals(listOf("FIRST AID", "FOOD"), catalog.topics)
        val firstAid = catalog.filesIn("FIRST AID")
        assertEquals(2, firstAid.size)
        assertTrue(firstAid[0].needsResolve)
        assertEquals("https://survivalcodex.com/pages/library/fm-4-25-11-first-aid", firstAid[0].url)
        assertEquals("2.6 MB", firstAid[0].sizeLabel)
        // A rounded display label must never become an exact download requirement.
        assertEquals(0L, firstAid[0].exactSizeBytes)
        assertEquals("02_Medical_Health", firstAid[0].folderId)
        val canning = catalog.filesIn("FOOD").single()
        assertFalse(canning.needsResolve)
        assertEquals("https://survivalcodex.com/cdn/shop/files/canning.pdf?v=9", canning.url)
        assertEquals("03_Food_Cooking", canning.folderId)
        assertEquals("16.5 MB", canning.sizeLabel)
        assertEquals(0L, canning.exactSizeBytes)

        val resolved = SurvivalCodexCatalog.fileFromDocument(
            """<a href="//survivalcodex.com/cdn/shop/files/guide.epub">EPUB</a>
               <a href="//survivalcodex.com/cdn/shop/files/guide.pdf?v=3">Open the PDF · 2.6 MB</a>""",
        )
        assertEquals("https://survivalcodex.com/cdn/shop/files/guide.pdf?v=3", resolved?.first)
        assertEquals("pdf", resolved?.second)
        assertNull(
            SurvivalCodexCatalog.fileFromDocument("<p>No file on this page.</p>"),
        )
    }

    @Test
    fun codexSnapshotHasThePublishedLibrary() {
        val catalog = SurvivalCodexCatalog.snapshot()
        assertEquals(9, catalog.topics.size)
        assertEquals(49, catalog.files.size)
        assertTrue(catalog.files.all { it.needsResolve && it.extension == "pdf" })
        assertTrue(catalog.files.all { it.exactSizeBytes == 0L })
        assertEquals(4, catalog.filesIn("FIRST AID").size)
        assertEquals(14, catalog.filesIn("HAZARDS").size)
        assertTrue(catalog.files.all { it.fileName.endsWith(".pdf") })
    }
}
