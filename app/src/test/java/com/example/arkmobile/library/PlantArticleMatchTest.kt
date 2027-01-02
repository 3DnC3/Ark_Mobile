package com.example.arkmobile.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlantArticleMatchTest {

    @Test
    fun titleMatchRequiresTheWholeScientificName() {
        assertTrue(PlantArticleMatch.titleContainsName("Taraxacum officinale — Dandelion", "Taraxacum officinale"))
        assertTrue(!PlantArticleMatch.titleContainsName("Ampelopteris prolifera", "Phaenocoma prolifera"))
        assertTrue(!PlantArticleMatch.titleContainsName("Taraxacum", "Taraxacum officinale"))
    }

    @Test
    fun bestHitPrefersTheArticleNamedAfterTheSpecies() {
        val roundup = ZimHit("a", "Notes that mention Taraxacum officinale and other weeds", "")
        val article = ZimHit("b", "Taraxacum officinale — Dandelion", "")
        val chosen = PlantArticleMatch.bestHit(listOf(roundup, article), "Taraxacum officinale")
        assertEquals("b", chosen?.path)
    }

    @Test
    fun aliasesComeOnlyFromTheTitleOrALabeledLine() {
        assertEquals(
            listOf("Dandelion"),
            PlantArticleMatch.aliasesFromTitle("Taraxacum officinale — Dandelion", "Taraxacum officinale"),
        )
        assertEquals(
            listOf("Common Dandelion", "Blowball"),
            PlantArticleMatch.aliasesFromTitle(
                "Taraxacum officinale (Common Dandelion, Blowball)",
                "Taraxacum officinale",
            ),
        )
        assertTrue(PlantArticleMatch.aliasesFromTitle("Taraxacum officinale", "Taraxacum officinale").isEmpty())
        val text = "Dandelion is a common word here.\nCommon names: dandelion, blowball\nIt is edible."
        assertEquals(
            listOf("dandelion", "blowball"),
            PlantArticleMatch.aliasesFromText(text, "Taraxacum officinale"),
        )
        assertTrue(PlantArticleMatch.aliasesFromText("This plant is edible and yellow.", "Taraxacum officinale").isEmpty())
    }

    @Test
    fun bestHitIsNullWhenNoTitleContainsTheName() {
        val hits = listOf(ZimHit("a", "Ampelopteris prolifera", ""))
        assertNull(PlantArticleMatch.bestHit(hits, "Phaenocoma prolifera"))
    }

    @Test
    fun exactTitleBeatsALongerTitleThatStartsWithTheSameName() {
        val subspecies = ZimHit("sub", "Taraxacum officinale subsp. ceratophorum", "")
        val exact = ZimHit("exact", "Taraxacum officinale", "")
        val chosen = PlantArticleMatch.bestHit(listOf(subspecies, exact), "Taraxacum officinale")
        assertEquals("exact", chosen?.path)
        assertTrue(PlantArticleMatch.titleStartsWithName("Taraxacum officinale — Dandelion", "Taraxacum officinale"))
    }

    @Test
    fun similarSpeciesTitleIsNotTheRequestedArticle() {
        assertNull(PlantArticleMatch.bestHit(listOf(ZimHit("a", "Taraxacum officinarum", "")), "Taraxacum officinale"))
        assertTrue(!PlantArticleMatch.titleStartsWithName("Taraxacum officinarum", "Taraxacum officinale"))
        assertTrue(!PlantArticleMatch.titleStartsWithName("Taraxacum", "Taraxacum officinale"))
        // A title that contains the name but does not start with it is still
        // the species article when it is already in the hit list. The title
        // index cannot see it; full-text search remains the fallback.
        val wrapped = ZimHit("wrapped", "Dandelion (Taraxacum officinale)", "")
        assertEquals("wrapped", PlantArticleMatch.bestHit(listOf(wrapped), "Taraxacum officinale")?.path)
        assertEquals("Dandelion (Taraxacum officinale)", PlantArticleMatch.bestHit(listOf(wrapped), "Taraxacum officinale")?.title)
        assertTrue(!PlantArticleMatch.titleStartsWithName(wrapped.title, "Taraxacum officinale"))
    }

    @Test
    fun capitalizationStillRequiresTheWholeBinomial() {
        assertTrue(PlantArticleMatch.sameName("TARAXACUM OFFICINALE", "Taraxacum officinale"))
        assertTrue(PlantArticleMatch.titleStartsWithName("TARAXACUM OFFICINALE — Dandelion", "taraxacum officinale"))
        val exact = ZimHit("exact", "TARAXACUM OFFICINALE", "")
        val longer = ZimHit("longer", "TARAXACUM OFFICINALE SUBSP. CERATOPHORUM", "")
        val chosen = PlantArticleMatch.bestHit(listOf(longer, exact), "Taraxacum officinale")
        assertEquals("exact", chosen?.path)
        assertEquals("TARAXACUM OFFICINALE", chosen?.title)
        assertNull(PlantArticleMatch.bestHit(listOf(ZimHit("other", "TARAXACUM OFFICINARUM", "")), "Taraxacum officinale"))
        assertTrue(PlantArticleMatch.titleLookupPrefixes("Taraxacum officinale").contains("taraxacum officinale"))
        assertTrue(PlantArticleMatch.titleLookupPrefixes("Taraxacum").isEmpty())
        assertTrue(PlantArticleMatch.isFamilyName("Pontederiaceae"))
        assertTrue(PlantArticleMatch.isFamilyName("Apiaceae"))
        assertTrue(PlantArticleMatch.isFamilyName("Poaceae"))
        assertTrue(!PlantArticleMatch.isFamilyName("Pontederia"))
        assertTrue(!PlantArticleMatch.isFamilyName("Pontederia crassipes"))
        assertTrue(PlantArticleMatch.titleLookupPrefixes("Pontederiaceae").isEmpty())
        assertTrue(PlantArticleMatch.familyLookupPrefixes("Pontederiaceae").contains("Pontederiaceae"))
        assertTrue(PlantArticleMatch.familyLookupPrefixes("pontederiaceae").contains("Pontederiaceae"))
        assertTrue(PlantArticleMatch.familyLookupPrefixes("Pontederia").isEmpty())
    }

    @Test
    fun unicodeNormalizationMatchesTheSameBinomialOnly() {
        val nfc = "Cinch\u00f3na officinalis"
        val nfd = "Cincho\u0301na officinalis"
        assertTrue(PlantArticleMatch.sameName(nfc, nfd))
        assertTrue(PlantArticleMatch.titleContainsName("CINCH\u00d3NA OFFICINALIS — Quinine", nfd))
        assertTrue(PlantArticleMatch.titleStartsWithName("cinchona officinalis", nfc))
        val stored = ZimHit("quinine", "CINCH\u00d3NA OFFICINALIS", "")
        val chosen = PlantArticleMatch.bestHit(listOf(stored), nfd)
        assertEquals("quinine", chosen?.path)
        assertEquals("CINCH\u00d3NA OFFICINALIS", chosen?.title)
        assertTrue(!PlantArticleMatch.titleContainsName("Cinchona officinarum", nfc))
        assertTrue(!PlantArticleMatch.sameName("Taraxacum officinale", "Taraxacum officinarum"))
        val prefixes = PlantArticleMatch.titleLookupPrefixes(nfc)
        assertTrue(prefixes.contains(java.text.Normalizer.normalize(nfc, java.text.Normalizer.Form.NFC)))
        assertTrue(prefixes.contains("cinchona officinalis"))
        assertTrue(prefixes.none { PlantArticleMatch.binomialTokens(it).size < 2 })
    }

    @Test
    fun severalTitlesThatOnlyMentionTheNameAreNotAMatch() {
        val notes = ZimHit("notes", "Notes that mention Taraxacum officinale", "")
        val guide = ZimHit("guide", "Guide to Taraxacum officinale and relatives", "")
        assertNull(PlantArticleMatch.bestHit(listOf(notes, guide), "Taraxacum officinale"))
    }
}
