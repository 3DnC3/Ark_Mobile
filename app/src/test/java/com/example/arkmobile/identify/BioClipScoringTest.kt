package com.example.arkmobile.identify

import com.example.arkmobile.LabelScore
import com.example.arkmobile.LibraryIdentifySearch
import com.example.arkmobile.library.rag.RagHit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BioClipScoringTest {

    private fun rank(
        embedding: FloatArray,
        taxa: FloatArray,
        norms: FloatArray,
        labels: List<String>,
        topK: Int = 5,
    ): List<BioClipCandidate> =
        BioClipScoring.rank(embedding, taxa, norms, labels, dim = 2, topK = topK)

    @Test
    fun rankOrdersByCosine() {
        // Rows: alpha=[1,0], beta=[0,1], gamma=[0.6,0.8]; query=[1,0].
        val result = rank(
            embedding = floatArrayOf(1f, 0f),
            taxa = floatArrayOf(1f, 0f, 0f, 1f, 0.6f, 0.8f),
            norms = floatArrayOf(1f, 1f, 1f),
            labels = listOf("Alpha one", "Beta two", "Gamma three"),
            topK = 2,
        )
        assertEquals(listOf("Alpha one", "Gamma three"), result.map { it.label })
        assertEquals(1.0f, result[0].similarity, 0.0001f)
        assertEquals(0.6f, result[1].similarity, 0.0001f)
    }

    @Test
    fun rankNormalizesNonUnitRowsAndEmbedding() {
        val result = rank(
            embedding = floatArrayOf(5f, 0f),
            taxa = floatArrayOf(2f, 0f),
            norms = floatArrayOf(2f),
            labels = listOf("Alpha one"),
        )
        assertEquals(1.0f, result[0].similarity, 0.0001f)
    }

    @Test
    fun rankRejectsShapeMismatch() {
        val labels = listOf("Alpha one")
        assertTrue(
            rank(floatArrayOf(1f), floatArrayOf(1f, 0f), floatArrayOf(1f), labels).isEmpty(),
        )
        assertTrue(
            rank(floatArrayOf(1f, 0f), floatArrayOf(1f, 0f, 0f), floatArrayOf(1f), labels)
                .isEmpty(),
        )
        assertTrue(
            rank(
                floatArrayOf(1f, 0f),
                floatArrayOf(1f, 0f),
                floatArrayOf(1f),
                emptyList(),
            ).isEmpty(),
        )
    }

    private fun accepted(
        candidates: List<BioClipCandidate>,
        visualTitles: List<String> = emptyList(),
        mlPlantLike: Boolean = false,
        mlVeto: Boolean = false,
    ): Boolean = BioClipScoring.accepted(
        candidates = candidates,
        visualTitles = visualTitles,
        mlPlantLike = mlPlantLike,
        mlNonPlantVeto = mlVeto,
        minSimilarityForMl = 0.58f,
        minMarginForMl = 0.01f,
    )

    @Test
    fun acceptedByMobileNetGenusCorroboration() {
        val candidates = listOf(
            BioClipCandidate("Hypochaeris radicata", 0.60f),
            BioClipCandidate("Taraxacum officinale", 0.59f),
        )
        // Same genus in a MobileNet candidate (even via the runner-up).
        assertTrue(
            accepted(candidates, visualTitles = listOf("Taraxacum officinale — Dandelion")),
        )
        assertFalse(
            accepted(candidates, visualTitles = listOf("Pilea microphylla — Rockweed")),
        )
    }

    @Test
    fun acceptedByMlPlantLabelWithClearWinnerOnly() {
        val clear = listOf(
            BioClipCandidate("Taraxacum officinale", 0.62f),
            BioClipCandidate("Hypochaeris radicata", 0.60f),
        )
        assertTrue(accepted(clear, mlPlantLike = true))

        val tight = listOf(
            BioClipCandidate("Taraxacum officinale", 0.62f),
            BioClipCandidate("Hypochaeris radicata", 0.615f),
        )
        assertFalse(accepted(tight, mlPlantLike = true))

        val weak = listOf(
            BioClipCandidate("Taraxacum officinale", 0.55f),
            BioClipCandidate("Hypochaeris radicata", 0.50f),
        )
        assertFalse(accepted(weak, mlPlantLike = true))
        assertFalse(accepted(clear, mlPlantLike = false))
    }

    @Test
    fun nonPlantVetoOverridesCorroboration() {
        val candidates = listOf(BioClipCandidate("Taraxacum officinale", 0.62f))
        assertFalse(
            accepted(
                candidates,
                visualTitles = listOf("Taraxacum officinale — Dandelion"),
                mlPlantLike = true,
                mlVeto = true,
            ),
        )
        assertFalse(accepted(emptyList(), mlPlantLike = true))
    }

    @Test
    fun genusAndMarginHelpers() {
        assertEquals("taraxacum", BioClipScoring.genusOf("Taraxacum officinale — Dandelion"))
        assertEquals("pilea", BioClipScoring.genusOf("  Pilea microphylla"))
        assertEquals(
            0.02f,
            BioClipScoring.margin(
                listOf(
                    BioClipCandidate("A b", 0.62f),
                    BioClipCandidate("C d", 0.60f),
                ),
            ),
            0.001f,
        )
    }

    @Test
    fun bioClipDescriptionsCapAtMedium() {
        val description = VisionDescription(
            kind = SubjectKind.PLANT,
            name = "Taraxacum officinale",
            source = DescriberSource.BIOCLIP,
        )
        val terms = listOf("taraxacum", "officinale")
        val hit = RagHit(
            source = "edibleplantdb.zim · Taraxacum officinale — Dandelion",
            locator = "edibleplantdb.zim · Taraxacum officinale — Dandelion",
            text = "Taraxacum officinale leaves are edible raw or cooked.",
            score = 60.0,
        )
        val scored = listOf(ScoredHit(hit, IdentifyScoring.coverageOf(hit, terms)))
        assertEquals(1.0, scored[0].coverage, 0.001)
        // Perfect text coverage from a BioCLIP name alone still caps at
        // MEDIUM; only visual corroboration (elsewhere) lifts to HIGH.
        assertEquals(
            ConfidenceTier.MEDIUM,
            IdentifyScoring.tierFor(terms, scored, description),
        )
        assertEquals(
            ConfidenceTier.MEDIUM,
            IdentifyScoring.maxAchievableTier(description),
        )
    }

    @Test
    fun mlLabelGateHelpers() {
        assertTrue(
            LibraryIdentifySearch.hasPlantLikeLabel(listOf(LabelScore("Flower", 0.9f))),
        )
        assertFalse(
            LibraryIdentifySearch.hasPlantLikeLabel(listOf(LabelScore("Flower", 0.5f))),
        )
        assertTrue(
            LibraryIdentifySearch.hasNonPlantVetoLabel(listOf(LabelScore("Tablet", 0.95f))),
        )
        assertFalse(
            LibraryIdentifySearch.hasPlantLikeLabel(listOf(LabelScore("Tablet", 0.95f))),
        )
        assertFalse(
            LibraryIdentifySearch.hasNonPlantVetoLabel(listOf(LabelScore("Flower", 0.95f))),
        )
        assertFalse(LibraryIdentifySearch.hasNonPlantVetoLabel(listOf(LabelScore("Person", 0.96f))))
        assertFalse(LibraryIdentifySearch.hasNonPlantVetoLabel(listOf(LabelScore("Bottle", 0.91f))))
        assertFalse(LibraryIdentifySearch.hasNonPlantVetoLabel(listOf(LabelScore("Hand", 0.88f))))
        assertTrue(LibraryIdentifySearch.hasBackgroundObjectLabel(listOf(LabelScore("Person", 0.96f))))
        assertTrue(LibraryIdentifySearch.hasBackgroundObjectLabel(listOf(LabelScore("Hand", 0.88f))))
        assertTrue(LibraryIdentifySearch.hasBackgroundObjectLabel(listOf(LabelScore("Bottle", 0.91f))))
        assertFalse(LibraryIdentifySearch.hasBackgroundObjectLabel(listOf(LabelScore("Tablet", 0.95f))))
        assertTrue(LibraryIdentifySearch.blocksPlantIdentification(listOf(LabelScore("Dog", 0.95f))))
        assertFalse(
            LibraryIdentifySearch.blocksPlantIdentification(
                listOf(LabelScore("Dog", 0.95f), LabelScore("Leaf", 0.90f)),
            ),
        )
        assertFalse(
            LibraryIdentifySearch.blocksPlantIdentification(
                listOf(LabelScore("Person", 0.96f), LabelScore("Plant", 0.80f)),
            ),
        )
    }
}
