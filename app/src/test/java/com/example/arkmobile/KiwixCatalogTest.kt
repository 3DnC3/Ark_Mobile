package com.example.arkmobile

import com.example.arkmobile.library.KiwixCatalog
import com.example.arkmobile.library.KiwixCategoryMapper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KiwixCatalogTest {

    @Test
    fun parsesOpdsV2XmlFeedAndExtractsEntries() {
        val sampleXml = """
            <?xml version="1.0" encoding="utf-8"?>
            <feed xmlns="http://www.w3.org/2005/Atom" xmlns:opds="http://opds-spec.org/2010/catalog" xmlns:dcterms="http://purl.org/dc/terms/">
              <title>Kiwix OPDS Catalog</title>
              <totalResults>42</totalResults>
              <link rel="next" href="https://opds.library.kiwix.org/catalog/v2/entries?start=50&amp;count=50"/>
              <entry>
                <id>urn:uuid:68e0d9b4-7b7d-4b53-8386-4f40f25e9858</id>
                <title>Wikipedia Medical Encyclopedia</title>
                <summary>Complete offline medical encyclopedia for healthcare workers.</summary>
                <language>eng</language>
                <category term="medical" label="Medical"/>
                <publisher>Kiwix</publisher>
                <issued>2024-01-15</issued>
                <rights>CC-BY-SA 4.0</rights>
                <link rel="http://opds-spec.org/acquisition" href="https://download.kiwix.org/zim/wikipedia/wikipedia_en_medical_maxi_2024-01.zim" type="application/x-zim" length="1572864000"/>
                <link rel="http://opds-spec.org/acquisition" href="https://download.kiwix.org/zim/wikipedia/wikipedia_en_medical_maxi_2024-01.zim.sha256" type="text/plain"/>
              </entry>
            </feed>
        """.trimIndent()

        val feed = KiwixCatalog.parseOpdsFeed(sampleXml)

        assertEquals(42, feed.totalResults)
        assertEquals("https://opds.library.kiwix.org/catalog/v2/entries?start=50&count=50", feed.nextUrl)
        assertEquals(1, feed.entries.size)

        val item = feed.entries[0]
        assertEquals("68e0d9b4-7b7d-4b53-8386-4f40f25e9858", item.id)
        assertEquals("Wikipedia Medical Encyclopedia", item.title)
        assertEquals("Complete offline medical encyclopedia for healthcare workers.", item.summary)
        assertEquals("eng", item.language)
        assertEquals("Medical", item.category)
        assertEquals("02_Medical_Health", item.arkCategory)
        assertEquals("Kiwix", item.publisher)
        assertEquals("2024-01-15", item.updated)
        assertEquals("CC-BY-SA 4.0", item.license)
        assertEquals("https://download.kiwix.org/zim/wikipedia/wikipedia_en_medical_maxi_2024-01.zim", item.downloadUrl)
        assertEquals("https://download.kiwix.org/zim/wikipedia/wikipedia_en_medical_maxi_2024-01.zim.sha256", item.sha256Url)
        assertEquals("Maxi", item.variant)
        assertEquals(1_572_864_000L, item.sizeBytes)
    }

    @Test
    fun parsesLiveOpdsV2Meta4AcquisitionLinks() {
        // The live catalog links acquisitions as .zim.meta4 metalinks with a
        // plain-text <category>; the entry must expose the canonical .zim
        // URL, a derived .sha256 sidecar, and the mapped category.
        val sampleXml = """
            <?xml version="1.0" encoding="utf-8"?>
            <feed xmlns="http://www.w3.org/2005/Atom" xmlns:opds="http://opds-spec.org/2010/catalog">
              <totalResults>1</totalResults>
              <entry>
                <id>urn:uuid:50e94998-c1ec-b5e7-ec34-499f1d907c30</id>
                <title>Wikipedia</title>
                <summary>The free encyclopedia</summary>
                <language>eng</language>
                <category>wikipedia</category>
                <publisher>openZIM</publisher>
                <issued>2026-08-25</issued>
                <link rel="http://opds-spec.org/acquisition/open-access" type="application/x-zim" href="https://lb.download.kiwix.org/zim/wikipedia/wikipedia_en_all_maxi_2026-08.zim.meta4" length="127418088448" />
              </entry>
            </feed>
        """.trimIndent()

        val item = KiwixCatalog.parseOpdsFeed(sampleXml).entries.single()
        assertEquals("https://lb.download.kiwix.org/zim/wikipedia/wikipedia_en_all_maxi_2026-08.zim", item.downloadUrl)
        assertEquals("https://lb.download.kiwix.org/zim/wikipedia/wikipedia_en_all_maxi_2026-08.zim.sha256", item.sha256Url)
        assertEquals("wikipedia", item.category)
        assertEquals("08_General_Reference", item.arkCategory)
        assertEquals(127_418_088_448L, item.sizeBytes)
        assertEquals("Maxi", item.variant)
    }

    @Test
    fun mapsKiwixCategoriesToArkCategories() {
        assertEquals("02_Medical_Health", KiwixCategoryMapper.mapCategory("Medical", "Medical Handbook"))
        assertEquals("03_Food_Cooking", KiwixCategoryMapper.mapCategory("Food", "Recipes & Cooking"))
        assertEquals("01_Preparedness_Survival", KiwixCategoryMapper.mapCategory("Survival", "First Aid & Survival"))
        assertEquals("04_Engineering_Technology", KiwixCategoryMapper.mapCategory("stack_exchange", "Stack Overflow Programming"))
        assertEquals("05_Science_Education", KiwixCategoryMapper.mapCategory("phet", "Interactive Physics Simulations"))
        assertEquals("06_Nature_Outdoor_Geography", KiwixCategoryMapper.mapCategory("wikivoyage", "Travel Guide"))
        assertEquals("07_Security_Privacy", KiwixCategoryMapper.mapCategory("Security", "Cryptography and Privacy"))
        assertEquals("01_Preparedness_Survival", KiwixCategoryMapper.mapCategory("Military", "Army Field Manuals"))
        assertEquals("08_General_Reference", KiwixCategoryMapper.mapCategory("wikipedia", "Wikipedia English"))
        assertEquals("09_Other_Interests", KiwixCategoryMapper.mapCategory("other", "Chess Strategy Games"))
    }

    @Test
    fun buildsUrlWithQueryFiltersAndPagination() {
        val url = KiwixCatalog.buildEntriesUrl(
            query = "medical",
            category = "medical",
            language = "eng",
            start = 50,
            count = 25,
        )
        assertTrue(url.contains("q=medical"))
        assertTrue(url.contains("category=medical"))
        assertTrue(url.contains("lang=eng"))
        assertTrue(url.contains("start=50"))
        assertTrue(url.contains("count=25"))
    }
}
