package com.example.arkmobile.identify

import com.example.arkmobile.SourceLinkKind
import com.example.arkmobile.library.rag.RagHit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlantZimKnowledgeTest {

    private val dandelion = knowledge(
        candidate = "Taraxacum officinale",
        aliases = listOf("Dandelion"),
        source = "edibleplantdb.zim · Taraxacum officinale — Dandelion",
        target = "06_Nature_Outdoor_Geography/edibleplantdb.zim|A/Taraxacum_officinale",
        text = "Taraxacum officinale leaves are edible. The plant is not the same as catsear.",
    )
    private val catsear = knowledge(
        candidate = "Hypochaeris radicata",
        aliases = listOf("Catsear"),
        source = "edibleplantdb.zim · Hypochaeris radicata — Catsear",
        target = "06_Nature_Outdoor_Geography/edibleplantdb.zim|A/Hypochaeris_radicata",
        text = "Hypochaeris radicata is a lookalike of dandelion.",
    )
    private val articles = listOf(dandelion, catsear)
    private val requested = listOf("Taraxacum officinale", "Hypochaeris radicata")

    @Test
    fun scientificNameReturnsOnlyThatCandidatesArticle() {
        val hits = PlantZimKnowledge.hitsFor(
            articles,
            requested,
            query = "Taraxacum officinale",
            requiredTaxon = "Taraxacum officinale",
        )
        assertEquals(listOf(dandelion.hit), hits)
        assertEquals("Taraxacum officinale", hits.first().locator)
    }

    @Test
    fun missingArticleDoesNotBorrowAnotherSpecies() {
        val hits = PlantZimKnowledge.hitsFor(
            articles,
            requested + "Phaenocoma prolifera",
            query = "Phaenocoma prolifera",
            requiredTaxon = "Phaenocoma prolifera",
        )
        assertTrue(hits.isEmpty())
    }

    @Test
    fun genusRoundDoesNotClaimASpeciesArticle() {
        val hits = PlantZimKnowledge.hitsFor(
            articles,
            requested,
            query = "Taraxacum sp.",
            requiredTaxon = "Taraxacum",
        )
        assertTrue(hits.isEmpty())
    }

    @Test
    fun articleTitleQueryKeepsTheMatchingCandidate() {
        val hits = PlantZimKnowledge.hitsFor(
            articles,
            requested,
            query = "Taraxacum officinale — Dandelion",
            requiredTaxon = null,
        )
        assertEquals(listOf(dandelion.hit), hits)
    }

    @Test
    fun commonNameIsUsedOnlyWhenTheArchiveSuppliedIt() {
        val hits = PlantZimKnowledge.hitsFor(
            articles,
            requested,
            query = "Dandelion",
            requiredTaxon = null,
        )
        assertEquals(listOf(dandelion.hit), hits)
        val shared = PlantZimKnowledge.hitsFor(
            listOf(dandelion, catsear.copy(aliases = listOf("Dandelion"))),
            requested,
            query = "Dandelion",
            requiredTaxon = null,
        )
        assertTrue(shared.isEmpty())
    }

    @Test
    fun speciesArticleDropsPassagesThatNameADifferentSubject() {
        val bible = RagHit("Bible (KJV)", "Matthew 6:28", "Consider the lilies of the field", 55.0)
        val sameSpecies = RagHit(
            "field-guide.txt",
            "Taraxacum officinale",
            "Taraxacum officinale leaves can be eaten.",
            2.0,
        )
        val kept = PlantZimKnowledge.mergeForCandidate(listOf(dandelion.hit), listOf(bible, sameSpecies))
        assertEquals(listOf(dandelion.hit.source, sameSpecies.source), kept.map { it.source })
    }

    @Test
    fun speciesArticleDoesNotReceiveAnotherSpeciesToxicity() {
        val otherSpecies = RagHit(
            "edibleplantdb.zim · Taraxacum erythrospermum",
            "Taraxacum erythrospermum",
            "Taraxacum erythrospermum is poisonous. Taraxacum officinale is edible and can be eaten raw.",
            4.0,
        )
        val genusArticle = RagHit(
            "edibleplantdb.zim · Taraxacum",
            "Taraxacum",
            "The genus Taraxacum includes both edible and toxic species.",
            3.0,
        )
        val evidence = PlantZimKnowledge.speciesEvidence(
            direct = listOf(dandelion.hit),
            retrieved = listOf(otherSpecies, genusArticle),
            requestedNames = requested,
            query = "Taraxacum officinale",
            requiredTaxon = "Taraxacum officinale",
        )
        assertEquals(listOf(dandelion.hit), evidence)
        assertTrue(evidence.none { it.text.contains("poisonous") })
    }

    @Test
    fun missingArticleStaysEmptyInsteadOfUsingUnrelatedEvidence() {
        val bible = RagHit("Bible (KJV)", "Matthew 6:28", "Consider the lilies of the field", 55.0)
        val otherSpecies = RagHit(
            "edibleplantdb.zim · Hypochaeris radicata — Catsear",
            "Hypochaeris radicata",
            "Hypochaeris radicata is edible. It is not poisonous.",
            4.0,
        )
        val evidence = PlantZimKnowledge.speciesEvidence(
            direct = emptyList(),
            retrieved = listOf(bible, otherSpecies),
            requestedNames = requested + "Phaenocoma prolifera",
            query = "Phaenocoma prolifera",
            requiredTaxon = "Phaenocoma prolifera",
        )
        assertTrue(evidence.isEmpty())
    }

    @Test
    fun genusRoundDoesNotAttachASpeciesArticle() {
        val evidence = PlantZimKnowledge.speciesEvidence(
            direct = emptyList(),
            retrieved = listOf(dandelion.hit),
            requestedNames = requested,
            query = "Taraxacum sp.",
            requiredTaxon = "Taraxacum",
        )
        assertTrue(evidence.isEmpty())
    }

    @Test
    fun fieldGuideThatNamesTheSpeciesStaysDistinctFromThePlantArchive() {
        val guide = RagHit(
            "field-guide.txt",
            "Taraxacum officinale",
            "Taraxacum officinale leaves can be eaten.",
            2.0,
        )
        val evidence = PlantZimKnowledge.speciesEvidence(
            direct = emptyList(),
            retrieved = listOf(guide),
            requestedNames = requested,
            query = "Taraxacum officinale",
            requiredTaxon = "Taraxacum officinale",
        )
        assertEquals(listOf(guide), evidence)
        assertEquals(
            "These lines are from other documents in your library. No plant-archive article was used.",
            PlantZimKnowledge.otherDocumentNote(archiveInstalled = true, sources = evidence.map { it.source }),
        )
        assertNull(
            PlantZimKnowledge.otherDocumentNote(
                archiveInstalled = true,
                sources = listOf(dandelion.hit.source),
            ),
        )
    }

    @Test
    fun missingArticleNoteSaysTheSpeciesEvidenceIsUnavailable() {
        assertEquals(
            "Closest on-device guess: Phaenocoma prolifera. No article for this species was found in the plant archive, so species-specific edibility and toxicity are unavailable.",
            PlantZimKnowledge.missingArticleNote(archiveInstalled = true, scientificName = "Phaenocoma prolifera"),
        )
        assertEquals(
            "Closest on-device guess: Phaenocoma prolifera. The plant archive is not installed, so no species article is available.",
            PlantZimKnowledge.missingArticleNote(archiveInstalled = false, scientificName = "Phaenocoma prolifera"),
        )
    }

    @Test
    fun questionWithoutAScientificNameKeepsOrdinaryRetrieval() {
        val bible = RagHit("Bible (KJV)", "Matthew 6:28", "Consider the lilies of the field", 55.0)
        assertEquals(
            listOf(bible),
            PlantZimKnowledge.speciesEvidence(
                direct = emptyList(),
                retrieved = listOf(bible),
                requestedNames = emptyList(),
                query = "yellow flower",
                requiredTaxon = null,
            ),
        )
    }

    @Test
    fun unverifiedNamesLinkToTheirArticlesAndFamilyPage() {
        val water = knowledge(
            candidate = "Pontederia crassipes",
            aliases = emptyList(),
            source = "edibleplantdb.zim · Pontederia crassipes — Water hyacinth",
            target = "06_Nature_Outdoor_Geography/edibleplantdb.zim|plants/3881/pontederia-crassipes",
            text = "Family: Pontederiaceae. The leaves are round and glossy.",
        )
        val lettuce = knowledge(
            candidate = "Pistia stratiotes",
            aliases = emptyList(),
            source = "edibleplantdb.zim · Pistia stratiotes — Water Lettuce",
            target = "06_Nature_Outdoor_Geography/edibleplantdb.zim|plants/7686/pistia-stratiotes",
            text = "Pistia stratiotes forms a floating rosette.",
        )
        val family = knowledge(
            candidate = "Pontederiaceae",
            aliases = emptyList(),
            source = "edibleplantdb.zim · Pontederiaceae",
            target = "06_Nature_Outdoor_Geography/edibleplantdb.zim|plants/family/pontederiaceae",
            text = "Pickerelweed family.",
        )
        val check = PlantZimKnowledge.verification(
            articles = listOf(water, lettuce),
            orderedNames = listOf("Pontederia crassipes", "Halosaccion glandiforme", "Pistia stratiotes"),
            familyName = "Pontederiaceae",
            familyArticle = family,
        )
        requireNotNull(check)
        assertEquals(
            listOf("Pontederia crassipes", "Pistia stratiotes", "Pontederiaceae"),
            check.links.map { it.label },
        )
        assertEquals(water.hit.linkTarget, check.links[0].target)
        assertEquals(family.hit.linkTarget, check.familyLink?.target)
        assertEquals(false, check.familyFromSpeciesArticle)
        assertEquals("Pontederia crassipes — Water hyacinth", check.matches.first().title)
        assertTrue(check.matches.first().traits.any { it.contains("leaves") })
        assertEquals("Water Lettuce", check.matchFor("Pistia stratiotes")?.title?.substringAfter("—")?.trim())
    }

    @Test
    fun familyWithoutItsOwnPageOpensTheSpeciesArticle() {
        val water = knowledge(
            candidate = "Pontederia crassipes",
            aliases = emptyList(),
            source = "edibleplantdb.zim · Pontederia crassipes — Water hyacinth",
            target = "06_Nature_Outdoor_Geography/edibleplantdb.zim|plants/3881/pontederia-crassipes",
            text = "Family: Pontederiaceae. The leaves float.",
        )
        val check = PlantZimKnowledge.verification(
            articles = listOf(water),
            orderedNames = listOf("Pontederia crassipes"),
            familyName = "Pontederiaceae",
            familyArticle = null,
        )
        requireNotNull(check)
        assertEquals(true, check.familyFromSpeciesArticle)
        assertEquals("Pontederiaceae", check.familyLink?.label)
        assertEquals(water.hit.linkTarget, check.familyLink?.target)
    }

    @Test
    fun aMissedNameDoesNotInventAPlantDatabaseLink() {
        assertNull(
            PlantZimKnowledge.verification(
                articles = emptyList(),
                orderedNames = listOf("Halosaccion glandiforme"),
                familyName = null,
            ),
        )
    }

    @Test
    fun mergeKeepsThePlantArticleAheadOfADuplicateLibraryHit() {
        val other = RagHit("Bible (KJV)", "Matthew 6:28", "Consider the lilies", 55.0)
        val duplicate = dandelion.hit.copy(text = "short snippet", score = 80.0)
        val merged = PlantZimKnowledge.merge(listOf(dandelion.hit), listOf(other, duplicate))
        assertEquals(dandelion.hit, merged.first())
        assertEquals(2, merged.size)
        assertEquals("Consider the lilies", merged[1].text)
    }

    private fun knowledge(
        candidate: String,
        aliases: List<String>,
        source: String,
        target: String,
        text: String,
    ) = CandidateKnowledge(
        candidate = candidate,
        aliases = aliases,
        hit = RagHit(
            source = source,
            locator = candidate,
            text = text,
            score = 1.0,
            linkKind = SourceLinkKind.ZIM_ARTICLE,
            linkTarget = target,
        ),
    )
}
