package com.example.arkmobile.identify

import com.example.arkmobile.library.rag.RagHit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IdentifyFlowTest {

    private fun hit(source: String, text: String) = RagHit(source, source, text, 1.0)

    private fun scored(vararg hits: RagHit, terms: List<String>): List<ScoredHit> =
        hits.map { ScoredHit(it, IdentifyScoring.coverageOf(it, terms)) }

    @Test
    fun parserReadsStructuredVisionReply() {
        val description = VisionDescriptionParser.parse(
            """
            KIND: pill
            NAME: 
            COLOR: white
            SHAPE: round, scored
            SIZE: about 1 cm
            MARKINGS: imprint W9 325 on one side
            TEXT: 325
            UNCLEAR: no
            """.trimIndent(),
        )
        assertEquals(SubjectKind.PILL, description.kind)
        assertEquals("white", description.color)
        assertEquals("round, scored", description.shape)
        assertEquals("imprint W9 325 on one side", description.markings)
        assertEquals("325", description.text)
        assertFalse(description.unclear)
        assertTrue(description.looksLikeMedicine())
        assertEquals(DescriberSource.VISION_MODEL, description.source)
    }

    @Test
    fun parserFlagsUnclearAndToleratesProse() {
        val description = VisionDescriptionParser.parse(
            "Here is what I see:\nKIND: unclear\nNAME: maybe a mushroom\nUNCLEAR: yes, the photo is blurry",
        )
        assertEquals(SubjectKind.UNCLEAR, description.kind)
        assertTrue(description.unclear)
        assertEquals("maybe a mushroom", description.name)
    }

    @Test
    fun coverageCountsMatchedTerms() {
        val terms = listOf("dandelion", "leaves", "edible", "yellow")
        val hit = hit("guide.txt", "Dandelion leaves are edible and nutritious.")
        // "yellow" is a generic appearance word and never counts.
        assertEquals(1.0, IdentifyScoring.coverageOf(hit, terms), 0.001)
        assertEquals(0.0, IdentifyScoring.coverageOf(hit, emptyList()), 0.001)
        // Generic-only queries (e.g. a black photo: "dark, black") match nothing.
        val genericTerms = listOf("dark", "brown", "black")
        assertEquals(0.0, IdentifyScoring.coverageOf(hit, genericTerms), 0.001)
        assertEquals(
            ConfidenceTier.LOW,
            IdentifyScoring.tierFor(
                genericTerms,
                scored(hit("dark-matter.txt", "dark brown black"), terms = genericTerms),
                VisionDescription(
                    kind = SubjectKind.PLANT,
                    color = "dark brown, black",
                    source = DescriberSource.VISION_MODEL,
                ),
            ),
        )
    }

    @Test
    fun parserSanitizesPlaceholderValues() {
        val description = VisionDescriptionParser.parse(
            "KIND: plant\nNAME: blank\nCOLOR: none\nMARKINGS: not visible\nUNCLEAR: yes",
        )
        assertEquals("", description.name)
        assertEquals("", description.color)
        assertEquals("", description.markings)
        assertTrue(description.unclear)
        assertTrue(description.isBlank())
    }

    @Test
    fun highConfidenceFromStrongCoverage() {
        val terms = listOf("dandelion", "leaves", "edible")
        val description = VisionDescription(
            kind = SubjectKind.PLANT,
            name = "Dandelion",
            source = DescriberSource.VISION_MODEL,
        )
        val hits = scored(
            hit("wild-edibles.txt", "Dandelion leaves are edible and can be eaten raw."),
            terms = terms,
        )
        assertEquals(ConfidenceTier.HIGH, IdentifyScoring.tierFor(terms, hits, description))
    }

    @Test
    fun highConfidenceFromNameInSourceWithModerateCoverage() {
        val terms = listOf("death", "cap", "gills", "white")
        val description = VisionDescription(
            kind = SubjectKind.PLANT,
            name = "Death Cap",
            source = DescriberSource.VISION_MODEL,
        )
        val hits = scored(
            hit("death-cap-guide.txt", "The death cap has white gills and deadly toxins."),
            terms = terms,
        )
        // 4/4 terms in text and the name in the source name: HIGH.
        assertEquals(ConfidenceTier.HIGH, IdentifyScoring.tierFor(terms, hits, description))
    }

    @Test
    fun labelFallbackIsCappedAtMedium() {
        val terms = listOf("dandelion", "leaves", "edible")
        val description = VisionDescription(
            kind = SubjectKind.OTHER,
            name = "Dandelion",
            source = DescriberSource.ML_LABELS,
        )
        val hits = scored(
            hit("wild-edibles.txt", "Dandelion leaves are edible and can be eaten raw."),
            terms = terms,
        )
        assertEquals(ConfidenceTier.MEDIUM, IdentifyScoring.tierFor(terms, hits, description))
    }

    @Test
    fun userTextIsCappedAtMedium() {
        val terms = listOf("dandelion", "leaves", "edible")
        val description = VisionDescription(
            kind = SubjectKind.OTHER,
            name = "dandelion leaves edible",
            source = DescriberSource.USER_TEXT,
        )
        val hits = scored(
            hit("wild-edibles.txt", "Dandelion leaves are edible and can be eaten raw."),
            terms = terms,
        )
        assertEquals(ConfidenceTier.MEDIUM, IdentifyScoring.tierFor(terms, hits, description))
    }

    @Test
    fun unclearPhotoAlwaysTakesLowPath() {
        val terms = listOf("dandelion", "leaves", "edible")
        val description = VisionDescription(
            kind = SubjectKind.UNCLEAR,
            name = "Dandelion",
            unclear = true,
            source = DescriberSource.VISION_MODEL,
        )
        val hits = scored(
            hit("wild-edibles.txt", "Dandelion leaves are edible and can be eaten raw."),
            terms = terms,
        )
        assertEquals(ConfidenceTier.LOW, IdentifyScoring.tierFor(terms, hits, description))
    }

    @Test
    fun weakOrMissingHitsAreLow() {
        val terms = listOf("dandelion", "leaves", "edible", "yellow", "jagged", "milky")
        val description = VisionDescription(
            kind = SubjectKind.PLANT,
            name = "Unknown plant",
            source = DescriberSource.VISION_MODEL,
        )
        val hits = scored(
            hit("survival.txt", "Carry water and a shelter plan."),
            terms = terms,
        )
        assertEquals(ConfidenceTier.LOW, IdentifyScoring.tierFor(terms, hits, description))
        assertEquals(ConfidenceTier.LOW, IdentifyScoring.tierFor(terms, emptyList(), description))
        assertEquals(ConfidenceTier.LOW, IdentifyScoring.tierFor(emptyList(), hits, description))
    }

    @Test
    fun nameTokensIncludeNameAndImprintCodes() {
        val pill = VisionDescription(
            kind = SubjectKind.PILL,
            markings = "imprint W9 325",
            source = DescriberSource.VISION_MODEL,
        )
        assertTrue(IdentifyScoring.nameTokens(pill).contains("325"))
        val plant = VisionDescription(name = "Death Cap", source = DescriberSource.VISION_MODEL)
        assertEquals(listOf("death", "cap"), IdentifyScoring.nameTokens(plant))
    }

    @Test
    fun analyzeQuotesDirectLinesByCategory() {
        val hits = scored(
            hit(
                "plant-guide.txt",
                "Dandelion has jagged leaves and yellow flowers. " +
                    "The leaves are edible raw or cooked in soups. " +
                    "This plant is poisonous to livestock in large amounts. " +
                    "A poultice of the root is used for treating skin wounds.",
            ),
            terms = listOf("dandelion"),
        )
        val info = IdentifyScoring.analyze(
            hits,
            VisionDescription(name = "Dandelion", source = DescriberSource.VISION_MODEL),
        )
        assertTrue(info.description.any { it.contains("jagged leaves") })
        assertTrue(info.edible.any { it.contains("edible raw") })
        assertTrue(info.poison.any { it.contains("poisonous") })
        assertTrue(info.medicinal.any { it.contains("poultice") })
    }

    @Test
    fun sentencesOfDropsTruncatedTrailingFragment() {
        val sentences = IdentifyScoring.sentencesOf(
            "The leaves are highly nutritious and eaten raw in salads. " +
                "The leaves are highly nutritious: 100g raw contains 3.1mg i",
        )
        assertEquals(1, sentences.size)
        assertTrue(sentences[0].contains("salads"))
    }

    @Test
    fun analyzeChatPageQuotesOnlyThePrimaryPage() {
        // The trunk/mast line is the kind of unrelated sentence that used
        // to leak into Medicinal via the bare "used for" pattern; on the
        // dandelion page there is no medicinal sentence, so the section
        // must stay empty rather than quoting it.
        val page = "Dandelion leaves are broad, lobed and toothed, rising in a rosette. " +
            "The leaves are edible raw or cooked and highly nutritious. " +
            "When sufficiently straight and high, the trunk has been used for ship's masts. " +
            "Its hollow flower stem carries a single yellow flower head."
        val info = IdentifyScoring.analyzeChatPage(
            page,
            promptTerms = listOf("dandelion", "plant", "look", "like"),
            prompt = "What does a dandelion plant look like",
        )
        assertTrue(info.edible.any { it.contains("edible raw") })
        assertTrue(info.medicinal.none { it.contains("ship's masts") })
        assertTrue(info.description.any { it.contains("lobed and toothed") })
        assertTrue(info.description.none { it.contains("ship's masts") })
    }

    @Test
    fun analyzeChatPageRanksDescriptionByRelevanceNotSnippetOrder() {
        // Snippet-opener salad line must not win Description over the
        // actual appearance lines when stronger candidates exist.
        val page = "They are somewhat bitter in salads, though tender young leaves are milder. " +
            "Dandelion leaves are broad, lobed and toothed, rising in a rosette from a taproot. " +
            "Its hollow flower stem is leafless and carries one yellow flower head."
        val info = IdentifyScoring.analyzeChatPage(
            page,
            promptTerms = listOf("dandelion", "plant", "look", "like"),
            prompt = "What does a dandelion plant look like",
        )
        assertEquals(
            "Dandelion leaves are broad, lobed and toothed, rising in a rosette from a taproot.",
            info.description.firstOrNull(),
        )
        assertTrue(info.description.none { it.contains("bitter in salads") })
    }

    @Test
    fun analyzeChatPageDropsPageNoise() {
        val page = "Edible Plant Database Find Plants Families Survival Guide About Licensing Home Plants. " +
            "Dandelion leaves are broad, lobed and toothed, rising in a rosette from a taproot."
        val info = IdentifyScoring.analyzeChatPage(
            page,
            promptTerms = listOf("dandelion"),
            prompt = "What does a dandelion plant look like",
        )
        assertTrue(info.description.none { it.contains("Find Plants") })
        assertTrue(info.description.any { it.contains("lobed and toothed") })
    }

    @Test
    fun followUpQueriesAreSpecificAndDeduped() {
        val description = VisionDescription(
            kind = SubjectKind.PLANT,
            name = "yellow flowering weed",
            markings = "jagged leaves",
            source = DescriberSource.VISION_MODEL,
        )
        val followUps = IdentifyScoring.followUpQueries(
            description,
            "edibleplantdb.zim · Taraxacum officinale — Dandelion",
            "yellow flowering weed jagged leaves",
        )
        // Candidate name from the top hit is the key deepening query.
        assertTrue(followUps.any { it.first.contains("Taraxacum officinale") })
        assertTrue(followUps.any { it.second == "Taraxacum officinale" })
        // No blank or duplicate-of-original queries.
        assertTrue(followUps.all { it.first.isNotBlank() })
        assertTrue(followUps.none { it.first == "yellow flowering weed jagged leaves" })
    }

    @Test
    fun requireNameForHighBlocksCoverageOnlyHigh() {
        val terms = listOf("yellow", "flower")
        val description = VisionDescription(
            kind = SubjectKind.PLANT,
            name = "Some weed",
            source = DescriberSource.VISION_MODEL,
        )
        val hits = scored(
            hit("generic-guide.txt", "A yellow flower grows here."),
            terms = terms,
        )
        // Distinctive terms exclude generic "yellow": only "flower" counts,
        // and with no name match the strict mode cannot reach HIGH.
        assertEquals(
            ConfidenceTier.MEDIUM,
            IdentifyScoring.tierFor(terms, hits, description, requireNameForHigh = true),
        )
    }

    @Test
    fun maxAchievableTierCaps() {
        assertEquals(
            ConfidenceTier.HIGH,
            IdentifyScoring.maxAchievableTier(
                VisionDescription(source = DescriberSource.VISION_MODEL),
            ),
        )
        assertEquals(
            ConfidenceTier.MEDIUM,
            IdentifyScoring.maxAchievableTier(
                VisionDescription(source = DescriberSource.ML_LABELS),
            ),
        )
        assertEquals(
            ConfidenceTier.LOW,
            IdentifyScoring.maxAchievableTier(
                VisionDescription(unclear = true, source = DescriberSource.VISION_MODEL),
            ),
        )
        assertEquals(ConfidenceTier.MEDIUM, IdentifyScoring.maxAchievableTier(null))
    }

    @Test
    fun pillKindAndWordsTriggerMedicineDetection() {
        assertTrue(VisionDescription(kind = SubjectKind.PILL).looksLikeMedicine())
        assertTrue(
            VisionDescription(kind = SubjectKind.OTHER, shape = "round white tablet")
                .looksLikeMedicine(),
        )
        assertFalse(
            VisionDescription(kind = SubjectKind.PLANT, name = "Dandelion")
                .looksLikeMedicine(),
        )
    }
}
