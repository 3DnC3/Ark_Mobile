package com.example.arkmobile.identify

import com.example.arkmobile.LabelScore
import com.example.arkmobile.LibraryIdentifySearch
import com.example.arkmobile.identify.plant.PlantPrediction
import com.example.arkmobile.library.rag.RagHit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MultiPhotoFusionTest {

    private fun sharpReport(viewType: PlantViewType) = PhotoQualityReport(
        viewType = viewType,
        issues = emptyList(),
        blurScore = 180.0,
        meanBrightness = 128.0,
        darkFraction = 0.02,
        brightFraction = 0.02,
        contrastStdDev = 55.0,
        centerFocusRatio = 1.2,
        overallScore = 0.90,
        guidance = null,
    )

    private fun poorReport(viewType: PlantViewType, issue: QualityIssue = QualityIssue.BLURRY) = PhotoQualityReport(
        viewType = viewType,
        issues = listOf(issue),
        blurScore = 12.0,
        meanBrightness = 120.0,
        darkFraction = 0.05,
        brightFraction = 0.05,
        contrastStdDev = 30.0,
        centerFocusRatio = 0.8,
        overallScore = 0.22,
        guidance = ImageQualityMath.guidanceFor(viewType, listOf(issue)),
    )

    private fun evidence(
        viewType: PlantViewType,
        op: List<PlantPrediction> = emptyList(),
        bio: List<BioClipCandidate> = emptyList(),
        vis: List<VisualCandidate> = emptyList(),
        labels: List<LabelScore> = listOf(LabelScore("Plant", 0.90f)),
        quality: PhotoQualityReport = sharpReport(viewType),
        veto: Boolean = false,
    ) = PhotoEvidence(
        photo = CapturedPlantPhoto(viewType, "/tmp/${viewType.name}.jpg", quality),
        quality = quality,
        mlLabels = labels,
        visibleFeatures = MultiPhotoFusion.detectFeatures(labels),
        openPlantsPredictions = op,
        bioClipCandidates = bio,
        visualCandidates = vis,
        mlPlantLike = LibraryIdentifySearch.hasPlantLikeLabel(labels),
        mlNonPlantVeto = veto || LibraryIdentifySearch.blocksPlantIdentification(labels),
    )

    @Test
    fun dualModelAgreementAcrossMultipleViewsReachesHigh() {
        val result = MultiPhotoFusion.fuse(
            listOf(
                evidence(
                    PlantViewType.WHOLE_PLANT,
                    op = listOf(PlantPrediction("Taraxacum officinale", 0.45f), PlantPrediction("Hypochaeris radicata", 0.12f)),
                    bio = listOf(BioClipCandidate("Taraxacum officinale", 0.65f), BioClipCandidate("Hypochaeris radicata", 0.59f)),
                ),
                evidence(
                    PlantViewType.FLOWERS,
                    op = listOf(PlantPrediction("Taraxacum officinale", 0.62f), PlantPrediction("Sonchus oleraceus", 0.08f)),
                    bio = listOf(BioClipCandidate("Taraxacum officinale", 0.67f), BioClipCandidate("Sonchus oleraceus", 0.58f)),
                    labels = listOf(LabelScore("Flower", 0.95f)),
                ),
            ),
        )
        assertEquals(ConfidenceTier.HIGH, result.tier)
        assertEquals("Taraxacum officinale", result.topSpecies)
        assertTrue(result.modelsAgreeOnSpecies)
        assertTrue(result.crossPhotoConsistency >= 0.99)
    }

    @Test
    fun singleModelAloneNeverReachesHighEvenWithSameEncoderVisualMatch() {
        val bioOnly = MultiPhotoFusion.fuse(
            listOf(
                evidence(
                    PlantViewType.FLOWERS,
                    bio = listOf(BioClipCandidate("Taraxacum officinale", 0.68f), BioClipCandidate("Hypochaeris radicata", 0.56f)),
                    vis = listOf(VisualCandidate("a", "Taraxacum officinale — Dandelion", 0.92)),
                    labels = listOf(LabelScore("Flower", 0.95f)),
                ),
            ),
        )
        assertEquals(ConfidenceTier.MEDIUM, bioOnly.tier)
        assertFalse(bioOnly.modelsAgreeOnSpecies)
        assertTrue(bioOnly.uncertaintyReasons.any { it.contains("single-model", ignoreCase = true) })

        // Verify BioClipScoring respects visualIsIndependent = false.
        assertFalse(
            BioClipScoring.accepted(
                candidates = listOf(
                    BioClipCandidate("Taraxacum officinale", 0.56f),
                    BioClipCandidate("Hypochaeris radicata", 0.555f),
                ),
                visualTitles = listOf("Taraxacum officinale — Dandelion"),
                mlPlantLike = false,
                mlNonPlantVeto = false,
                minSimilarityForMl = 0.58f,
                minMarginForMl = 0.01f,
                visualIsIndependent = false,
            ),
        )
    }

    @Test
    fun genusAgreementWithSpeciesDisagreementReturnsGenusOnly() {
        val result = MultiPhotoFusion.fuse(
            listOf(
                evidence(
                    PlantViewType.LEAVES,
                    op = listOf(PlantPrediction("Quercus alba", 0.38f), PlantPrediction("Quercus rubra", 0.22f)),
                    bio = listOf(BioClipCandidate("Quercus rubra", 0.63f), BioClipCandidate("Quercus alba", 0.61f)),
                ),
            ),
        )
        assertEquals(ConfidenceTier.GENUS_ONLY, result.tier)
        assertNull(result.topSpecies)
        assertEquals("Quercus", result.topGenus)
        assertTrue(result.modelsAgreeOnGenus)
        assertFalse(result.modelsAgreeOnSpecies)
        assertTrue(result.uncertaintyReasons.any { it.contains("OpenPlants favored Quercus alba") })
    }

    @Test
    fun familyAgreementWithGenusDisagreementReturnsFamilyOnly() {
        val families = mapOf(
            "conium" to "Apiaceae",
            "daucus" to "Apiaceae",
        )
        val result = MultiPhotoFusion.fuse(
            evidenceList = listOf(
                evidence(
                    PlantViewType.FLOWERS,
                    op = listOf(PlantPrediction("Conium maculatum", 0.35f), PlantPrediction("Anthriscus sylvestris", 0.12f)),
                    bio = listOf(BioClipCandidate("Daucus carota", 0.64f), BioClipCandidate("Conium maculatum", 0.58f)),
                ),
            ),
            familyByGenus = families,
        )
        assertEquals(ConfidenceTier.FAMILY_ONLY, result.tier)
        assertNull(result.topSpecies)
        assertNull(result.topGenus)
        assertEquals("Apiaceae", result.topFamily)
        assertTrue(result.modelsAgreeOnFamily)
    }

    @Test
    fun sharpDisagreementAcrossFamiliesReturnsLow() {
        val families = mapOf(
            "taraxacum" to "Asteraceae",
            "trifolium" to "Fabaceae",
        )
        val result = MultiPhotoFusion.fuse(
            evidenceList = listOf(
                evidence(
                    PlantViewType.LEAVES,
                    op = listOf(PlantPrediction("Taraxacum officinale", 0.42f)),
                    bio = listOf(BioClipCandidate("Trifolium repens", 0.63f)),
                ),
            ),
            familyByGenus = families,
        )
        assertEquals(ConfidenceTier.LOW, result.tier)
        assertNull(result.topSpecies)
        assertTrue(result.uncertaintyReasons.any { it.contains("disagree", ignoreCase = true) })
    }

    @Test
    fun nonPlantVetoReturnsUnidentified() {
        val result = MultiPhotoFusion.fuse(
            listOf(
                evidence(
                    PlantViewType.WHOLE_PLANT,
                    op = listOf(PlantPrediction("Taraxacum officinale", 0.65f)),
                    bio = listOf(BioClipCandidate("Taraxacum officinale", 0.64f)),
                    labels = listOf(LabelScore("Pill", 0.96f)),
                    veto = true,
                ),
            ),
        )
        assertEquals(ConfidenceTier.UNIDENTIFIED, result.tier)
        assertNull(result.topSpecies)
    }

    @Test
    fun singleBadPhotoDoesNotRejectEntireSession() {
        val result = MultiPhotoFusion.fuse(
            listOf(
                evidence(
                    PlantViewType.LEAVES,
                    quality = poorReport(PlantViewType.LEAVES, QualityIssue.BLURRY),
                    op = listOf(PlantPrediction("Wrong plant", 0.90f)),
                    bio = listOf(BioClipCandidate("Wrong plant", 0.69f)),
                ),
                evidence(
                    PlantViewType.FLOWERS,
                    quality = sharpReport(PlantViewType.FLOWERS),
                    op = listOf(PlantPrediction("Taraxacum officinale", 0.55f)),
                    bio = listOf(BioClipCandidate("Taraxacum officinale", 0.66f)),
                    labels = listOf(LabelScore("Flower", 0.92f)),
                ),
            ),
        )
        assertEquals("Taraxacum officinale", result.topSpecies)
        assertEquals(ConfidenceTier.HIGH, result.tier)
        assertEquals(1, result.qualityWarnings.size)
        assertTrue(result.qualityWarnings.first().contains("leaf photograph is too blurry", ignoreCase = true))
    }

    @Test
    fun flowerPhotoOutweighsWholePlantWhenScoresCompete() {
        val result = MultiPhotoFusion.fuse(
            listOf(
                evidence(
                    PlantViewType.WHOLE_PLANT,
                    op = listOf(PlantPrediction("Species alpha", 0.40f)),
                    bio = listOf(BioClipCandidate("Species alpha", 0.62f)),
                ),
                evidence(
                    PlantViewType.FLOWERS,
                    op = listOf(PlantPrediction("Species beta", 0.45f)),
                    bio = listOf(BioClipCandidate("Species beta", 0.63f)),
                    labels = listOf(LabelScore("Flower", 0.93f)),
                ),
            ),
        )
        assertEquals("Species beta", result.candidates.first().scientificName)
    }

    @Test
    fun optionalContextNeverExcludesUnexpectedSpecies() {
        val result = MultiPhotoFusion.fuse(
            evidenceList = listOf(
                evidence(
                    PlantViewType.FLOWERS,
                    op = listOf(PlantPrediction("Cultivated orchid", 0.50f)),
                    bio = listOf(BioClipCandidate("Cultivated orchid", 0.66f)),
                ),
            ),
            context = PlantContext(region = "Alaska", habitat = PlantHabitat.WOODLAND, season = PlantSeason.WINTER),
            contextSupportBySpecies = emptyMap(),
        )
        assertNotNull(result.topSpecies)
        assertEquals("Cultivated orchid", result.topSpecies)
    }

    @Test
    fun botanicalExtractorReadsFamilyCommonNamesLookalikesAndHabitat() {
        val hit = ScoredHit(
            RagHit(
                source = "edibleplantdb.zim · Daucus carota — Wild Carrot, Queen Anne's Lace",
                locator = "Daucus carota",
                text = "Family: Apiaceae. Common names: wild carrot, Queen Anne's lace. " +
                    "Its finely dissected leaves grow in open fields and roadsides during summer. " +
                    "Often confused with Conium maculatum (poison hemlock), a deadly poisonous look-alike with purple-spotted smooth stems.",
                score = 1.0,
            ),
            coverage = 1.0,
        )
        val details = BotanicalExtractor.extract(
            scientificName = "Daucus carota",
            hits = listOf(hit),
            context = PlantContext(habitat = PlantHabitat.FIELD, season = PlantSeason.SUMMER),
        )
        assertEquals("Apiaceae", details.family)
        assertTrue(details.commonNames.any { it.contains("Wild Carrot", ignoreCase = true) })
        assertTrue(details.lookalikes.any { it.contains("Conium maculatum") })
        assertTrue(details.toxicLookalikes.any { it.contains("poison hemlock", ignoreCase = true) })
        assertTrue(details.habitatMatches.isNotEmpty())
    }

    private fun strongAgreement(viewType: PlantViewType, labels: List<LabelScore>) = evidence(
        viewType,
        op = listOf(
            PlantPrediction("Taraxacum officinale", 0.55f),
            PlantPrediction("Hypochaeris radicata", 0.10f),
        ),
        bio = listOf(
            BioClipCandidate("Taraxacum officinale", 0.66f),
            BioClipCandidate("Hypochaeris radicata", 0.55f),
        ),
        labels = labels,
    )

    @Test
    fun handHoldingALeafDoesNotRejectThePlant() {
        val result = MultiPhotoFusion.fuse(
            listOf(
                strongAgreement(PlantViewType.LEAVES, listOf(LabelScore("Leaf", 0.92f), LabelScore("Hand", 0.88f))),
                strongAgreement(PlantViewType.FLOWERS, listOf(LabelScore("Flower", 0.94f))),
            ),
        )
        assertEquals(ConfidenceTier.HIGH, result.tier)
        assertEquals("Taraxacum officinale", result.topSpecies)
        assertTrue(result.agreementNotes.any { it.contains("hand") && it.contains("background context") })
        assertFalse(result.uncertaintyReasons.any { it.contains("may not show a plant") })
    }

    @Test
    fun personBehindAPlantDoesNotOverridePlantEvidence() {
        val result = MultiPhotoFusion.fuse(
            listOf(
                strongAgreement(
                    PlantViewType.WHOLE_PLANT,
                    listOf(LabelScore("Plant", 0.84f), LabelScore("Person", 0.96f)),
                ),
                strongAgreement(PlantViewType.LEAVES, listOf(LabelScore("Leaf", 0.90f))),
            ),
        )
        assertEquals("Taraxacum officinale", result.topSpecies)
        assertEquals(ConfidenceTier.HIGH, result.tier)
        assertTrue(result.agreementNotes.any { it.contains("person") && it.contains("do not override") })
    }

    @Test
    fun plantBesideABottleKeepsThePlant() {
        val result = MultiPhotoFusion.fuse(
            listOf(
                strongAgreement(
                    PlantViewType.FLOWERS,
                    listOf(LabelScore("Flower", 0.91f), LabelScore("Bottle", 0.85f)),
                ),
                strongAgreement(PlantViewType.LEAVES, listOf(LabelScore("Leaf", 0.90f))),
            ),
        )
        assertEquals(ConfidenceTier.HIGH, result.tier)
        assertEquals("Taraxacum officinale", result.topSpecies)
        assertTrue(result.agreementNotes.any { it.contains("bottle") })
    }

    @Test
    fun smallPlantRegionWithAPlantLabelIsKept() {
        val result = MultiPhotoFusion.fuse(
            listOf(
                strongAgreement(
                    PlantViewType.WHOLE_PLANT,
                    listOf(LabelScore("Plant", 0.71f), LabelScore("Person", 0.96f)),
                ),
                strongAgreement(PlantViewType.FLOWERS, listOf(LabelScore("Flower", 0.93f))),
            ),
        )
        assertEquals("Taraxacum officinale", result.topSpecies)
        assertTrue(result.tier == ConfidenceTier.HIGH || result.tier == ConfidenceTier.MEDIUM)
    }

    @Test
    fun plantLabelBelowTheGateAsksForACloserPhoto() {
        val result = MultiPhotoFusion.fuse(
            listOf(
                strongAgreement(
                    PlantViewType.WHOLE_PLANT,
                    listOf(LabelScore("Plant", 0.50f), LabelScore("Person", 0.96f)),
                ),
            ),
        )
        assertNull(result.topSpecies)
        assertTrue(result.tier == ConfidenceTier.LOW || result.tier == ConfidenceTier.UNIDENTIFIED)
        assertNotEquals(ConfidenceTier.HIGH, result.tier)
        val notes = result.uncertaintyReasons.joinToString(" ")
        assertTrue(notes.contains("closer photo"))
        assertFalse(notes.contains("may not show a plant"))
    }

    @Test
    fun bottleWithNoPlantIsNotNamedAsASpecies() {
        val result = MultiPhotoFusion.fuse(
            listOf(
                strongAgreement(PlantViewType.WHOLE_PLANT, listOf(LabelScore("Bottle", 0.95f))),
            ),
        )
        assertNull(result.topSpecies)
        assertNotEquals(ConfidenceTier.HIGH, result.tier)
        assertNotEquals(ConfidenceTier.MEDIUM, result.tier)
        val notes = (result.uncertaintyReasons + result.agreementNotes).joinToString(" ")
        assertTrue(notes.contains("closer photo"))
        assertFalse(notes.contains("may not show a plant"))
    }

    @Test
    fun animalWithNoPlantStaysUnidentified() {
        val result = MultiPhotoFusion.fuse(
            listOf(
                strongAgreement(PlantViewType.WHOLE_PLANT, listOf(LabelScore("Dog", 0.96f))),
            ),
        )
        assertEquals(ConfidenceTier.UNIDENTIFIED, result.tier)
        assertNull(result.topSpecies)
        assertTrue(result.uncertaintyReasons.any { it.contains("may not show a plant") })
    }

    @Test
    fun severalPlantLabelsStillIdentify() {
        val result = MultiPhotoFusion.fuse(
            listOf(
                strongAgreement(
                    PlantViewType.WHOLE_PLANT,
                    listOf(
                        LabelScore("Plant", 0.90f),
                        LabelScore("Flower", 0.86f),
                        LabelScore("Leaf", 0.82f),
                        LabelScore("Tree", 0.75f),
                    ),
                ),
                strongAgreement(PlantViewType.FLOWERS, listOf(LabelScore("Flower", 0.94f), LabelScore("Leaf", 0.80f))),
            ),
        )
        assertEquals(ConfidenceTier.HIGH, result.tier)
        assertEquals("Taraxacum officinale", result.topSpecies)
    }

    @Test
    fun medicineBesideAPlantDoesNotReachHigh() {
        val result = MultiPhotoFusion.fuse(
            listOf(
                strongAgreement(
                    PlantViewType.LEAVES,
                    listOf(LabelScore("Leaf", 0.90f), LabelScore("Pill", 0.93f)),
                ),
                strongAgreement(PlantViewType.FLOWERS, listOf(LabelScore("Flower", 0.94f))),
            ),
        )
        assertNotEquals(ConfidenceTier.HIGH, result.tier)
        assertNull(result.topSpecies)
        assertTrue(result.uncertaintyReasons.any { it.contains("closer photo") })
        assertFalse(result.uncertaintyReasons.any { it.contains("may not show a plant") })
    }

    @Test
    fun visualIndexSpeciesOutsideTheClassifiersIsKeptAsANote() {
        val plain = listOf(
            strongAgreement(PlantViewType.WHOLE_PLANT, listOf(LabelScore("Plant", 0.90f))),
            strongAgreement(PlantViewType.FLOWERS, listOf(LabelScore("Flower", 0.94f))),
        )
        val without = MultiPhotoFusion.fuse(plain)
        val withIndex = MultiPhotoFusion.fuse(
            listOf(
                evidence(
                    PlantViewType.WHOLE_PLANT,
                    op = plain[0].openPlantsPredictions,
                    bio = plain[0].bioClipCandidates,
                    vis = listOf(VisualCandidate("oak", "Quercus alba — White Oak", 0.84)),
                    labels = listOf(LabelScore("Plant", 0.90f)),
                ),
                plain[1],
            ),
        )
        assertEquals(without.tier, withIndex.tier)
        assertEquals(without.topSpecies, withIndex.topSpecies)
        assertEquals(
            without.candidates.map { it.fusedScore },
            withIndex.candidates.map { it.fusedScore },
        )
        assertEquals("Taraxacum officinale", withIndex.topSpecies)
        assertFalse(withIndex.modelsRan.any { it.contains("visual", ignoreCase = true) })
        val note = withIndex.agreementNotes.joinToString(" ")
        assertTrue(note.contains("Quercus alba"))
        assertTrue(note.contains("neither classifier"))
        assertTrue(note.contains("not independent confirmation"))
    }
}
