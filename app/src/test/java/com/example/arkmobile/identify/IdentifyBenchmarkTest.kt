package com.example.arkmobile.identify

import com.example.arkmobile.LabelScore
import com.example.arkmobile.identify.plant.PlantPrediction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Held-out evaluation harness comparing single-photo vs guided multi-photo
 * evidence fusion across representative survival & botanical categories:
 *  - Common wild edible plants
 *  - Toxic plants and edible lookalikes
 *  - Trees and shrubs
 *  - Grasses and ground cover
 *  - Plants at different growth stages
 *  - Plants without flowers or fruit
 *  - Poor lighting and partially obscured subjects
 *
 * IMPORTANT: These are synthetic evaluation fixtures validating fusion logic,
 * uncertainty calibration, and zero-false-HIGH safety invariants — NOT real
 * model-weight accuracy measurements. Keep OpenPlants thresholds (0.20 / 0.05)
 * unchanged until measured on a real held-out photo dataset on device.
 */
class IdentifyBenchmarkTest {

    private data class EvalCase(
        val id: String,
        val category: String,
        val trueSpecies: String,
        val trueGenus: String,
        val trueFamily: String,
        val quickPhoto: PhotoEvidence,
        val guidedPhotos: List<PhotoEvidence>,
        val context: PlantContext? = null,
    )

    private fun sharp(view: PlantViewType) = PhotoQualityReport(
        view, emptyList(), 170.0, 128.0, 0.03, 0.03, 52.0, 1.1, 0.88, null,
    )

    private fun dark(view: PlantViewType) = PhotoQualityReport(
        view, listOf(QualityIssue.TOO_DARK), 30.0, 28.0, 0.72, 0.0, 18.0, 0.9, 0.25, "Too dark",
    )

    private fun ev(
        view: PlantViewType,
        op: List<Pair<String, Float>>,
        bio: List<Pair<String, Float>>,
        quality: PhotoQualityReport = sharp(view),
        label: String = "Plant",
    ): PhotoEvidence = PhotoEvidence(
        photo = CapturedPlantPhoto(view, "/eval/$view.jpg", quality),
        quality = quality,
        mlLabels = listOf(LabelScore(label, 0.92f)),
        visibleFeatures = MultiPhotoFusion.detectFeatures(listOf(LabelScore(label, 0.92f))),
        openPlantsPredictions = op.map { PlantPrediction(it.first, it.second) },
        bioClipCandidates = bio.map { BioClipCandidate(it.first, it.second) },
        mlPlantLike = true,
        mlNonPlantVeto = false,
    )

    private val familyMap = mapOf(
        "taraxacum" to "Asteraceae",
        "hypochaeris" to "Asteraceae",
        "conium" to "Apiaceae",
        "daucus" to "Apiaceae",
        "quercus" to "Fagaceae",
        "acer" to "Sapindaceae",
        "trifolium" to "Fabaceae",
        "cynodon" to "Poaceae",
        "plantago" to "Plantaginaceae",
    )

    private fun dataset(): List<EvalCase> = listOf(
        // 1. Common wild edible plant
        EvalCase(
            id = "edible_dandelion",
            category = "Wild edible",
            trueSpecies = "Taraxacum officinale",
            trueGenus = "taraxacum",
            trueFamily = "Asteraceae",
            quickPhoto = ev(
                PlantViewType.WHOLE_PLANT,
                op = listOf("Hypochaeris radicata" to 0.28f, "Taraxacum officinale" to 0.22f),
                bio = listOf("Taraxacum officinale" to 0.62f, "Hypochaeris radicata" to 0.60f),
            ),
            guidedPhotos = listOf(
                ev(
                    PlantViewType.WHOLE_PLANT,
                    op = listOf("Hypochaeris radicata" to 0.28f, "Taraxacum officinale" to 0.22f),
                    bio = listOf("Taraxacum officinale" to 0.62f, "Hypochaeris radicata" to 0.60f),
                ),
                ev(
                    PlantViewType.FLOWERS,
                    op = listOf("Taraxacum officinale" to 0.62f, "Hypochaeris radicata" to 0.14f),
                    bio = listOf("Taraxacum officinale" to 0.67f, "Hypochaeris radicata" to 0.59f),
                    label = "Flower",
                ),
                ev(
                    PlantViewType.LEAVES,
                    op = listOf("Taraxacum officinale" to 0.50f, "Hypochaeris radicata" to 0.15f),
                    bio = listOf("Taraxacum officinale" to 0.65f, "Hypochaeris radicata" to 0.58f),
                    label = "Leaf",
                ),
            ),
        ),
        // 2. Toxic plant vs edible lookalike (Apiaceae!)
        EvalCase(
            id = "toxic_hemlock",
            category = "Toxic lookalike",
            trueSpecies = "Conium maculatum",
            trueGenus = "conium",
            trueFamily = "Apiaceae",
            quickPhoto = ev(
                PlantViewType.FLOWERS,
                op = listOf("Daucus carota" to 0.34f, "Conium maculatum" to 0.27f),
                bio = listOf("Conium maculatum" to 0.63f, "Daucus carota" to 0.61f),
                label = "Flower",
            ),
            guidedPhotos = listOf(
                ev(
                    PlantViewType.FLOWERS,
                    op = listOf("Daucus carota" to 0.34f, "Conium maculatum" to 0.27f),
                    bio = listOf("Conium maculatum" to 0.63f, "Daucus carota" to 0.61f),
                    label = "Flower",
                ),
                ev(
                    PlantViewType.STEM_BARK,
                    op = listOf("Conium maculatum" to 0.58f, "Daucus carota" to 0.10f),
                    bio = listOf("Conium maculatum" to 0.66f, "Daucus carota" to 0.57f),
                    label = "Stem",
                ),
                ev(
                    PlantViewType.LEAVES,
                    op = listOf("Conium maculatum" to 0.48f, "Daucus carota" to 0.14f),
                    bio = listOf("Conium maculatum" to 0.64f, "Daucus carota" to 0.59f),
                    label = "Leaf",
                ),
            ),
        ),
        // 3. Tree (no flowers/fruit present, bark + leaf)
        EvalCase(
            id = "tree_white_oak",
            category = "Tree / no flowers",
            trueSpecies = "Quercus alba",
            trueGenus = "quercus",
            trueFamily = "Fagaceae",
            quickPhoto = ev(
                PlantViewType.WHOLE_PLANT,
                op = listOf("Quercus rubra" to 0.31f, "Quercus alba" to 0.24f),
                bio = listOf("Quercus alba" to 0.61f, "Quercus rubra" to 0.60f),
                label = "Tree",
            ),
            guidedPhotos = listOf(
                ev(
                    PlantViewType.WHOLE_PLANT,
                    op = listOf("Quercus rubra" to 0.31f, "Quercus alba" to 0.24f),
                    bio = listOf("Quercus alba" to 0.61f, "Quercus rubra" to 0.60f),
                    label = "Tree",
                ),
                ev(
                    PlantViewType.LEAVES,
                    op = listOf("Quercus alba" to 0.56f, "Quercus rubra" to 0.16f),
                    bio = listOf("Quercus alba" to 0.66f, "Quercus rubra" to 0.58f),
                    label = "Leaf",
                ),
                ev(
                    PlantViewType.STEM_BARK,
                    op = listOf("Quercus alba" to 0.44f, "Quercus rubra" to 0.18f),
                    bio = listOf("Quercus alba" to 0.63f, "Quercus rubra" to 0.59f),
                    label = "Bark",
                ),
            ),
        ),
        // 4. Grass / ground cover
        EvalCase(
            id = "groundcover_clover",
            category = "Ground cover",
            trueSpecies = "Trifolium repens",
            trueGenus = "trifolium",
            trueFamily = "Fabaceae",
            quickPhoto = ev(
                PlantViewType.WHOLE_PLANT,
                op = listOf("Trifolium repens" to 0.46f, "Trifolium pratense" to 0.15f),
                bio = listOf("Trifolium repens" to 0.64f, "Trifolium pratense" to 0.59f),
            ),
            guidedPhotos = listOf(
                ev(
                    PlantViewType.WHOLE_PLANT,
                    op = listOf("Trifolium repens" to 0.46f, "Trifolium pratense" to 0.15f),
                    bio = listOf("Trifolium repens" to 0.64f, "Trifolium pratense" to 0.59f),
                ),
                ev(
                    PlantViewType.LEAVES,
                    op = listOf("Trifolium repens" to 0.58f, "Trifolium pratense" to 0.12f),
                    bio = listOf("Trifolium repens" to 0.66f, "Trifolium pratense" to 0.58f),
                    label = "Leaf",
                ),
            ),
        ),
        // 5. Different growth stage (juvenile plant without flowers or fruit)
        EvalCase(
            id = "juvenile_plantain",
            category = "Growth stage / no flowers",
            trueSpecies = "Plantago major",
            trueGenus = "plantago",
            trueFamily = "Plantaginaceae",
            quickPhoto = ev(
                PlantViewType.WHOLE_PLANT,
                op = listOf("Plantago major" to 0.25f, "Plantago lanceolata" to 0.22f),
                bio = listOf("Plantago major" to 0.61f, "Plantago lanceolata" to 0.60f),
            ),
            guidedPhotos = listOf(
                ev(
                    PlantViewType.WHOLE_PLANT,
                    op = listOf("Plantago major" to 0.25f, "Plantago lanceolata" to 0.22f),
                    bio = listOf("Plantago major" to 0.61f, "Plantago lanceolata" to 0.60f),
                ),
                ev(
                    PlantViewType.LEAVES,
                    op = listOf("Plantago major" to 0.49f, "Plantago lanceolata" to 0.18f),
                    bio = listOf("Plantago major" to 0.65f, "Plantago lanceolata" to 0.59f),
                    label = "Leaf",
                ),
            ),
        ),
        // 6. Poor lighting single shot rescued by a clear second shot
        EvalCase(
            id = "poor_light_maple",
            category = "Poor lighting",
            trueSpecies = "Acer saccharum",
            trueGenus = "acer",
            trueFamily = "Sapindaceae",
            quickPhoto = ev(
                PlantViewType.WHOLE_PLANT,
                op = listOf("Acer rubrum" to 0.42f, "Acer saccharum" to 0.18f),
                bio = listOf("Acer rubrum" to 0.60f, "Acer saccharum" to 0.58f),
                quality = dark(PlantViewType.WHOLE_PLANT),
            ),
            guidedPhotos = listOf(
                ev(
                    PlantViewType.WHOLE_PLANT,
                    op = listOf("Acer rubrum" to 0.42f, "Acer saccharum" to 0.18f),
                    bio = listOf("Acer rubrum" to 0.60f, "Acer saccharum" to 0.58f),
                    quality = dark(PlantViewType.WHOLE_PLANT),
                ),
                ev(
                    PlantViewType.LEAVES,
                    op = listOf("Acer saccharum" to 0.52f, "Acer rubrum" to 0.15f),
                    bio = listOf("Acer saccharum" to 0.66f, "Acer rubrum" to 0.59f),
                    label = "Leaf",
                ),
            ),
        ),
    )

    private fun evaluate(cases: List<EvalCase>, multi: Boolean): Metrics {
        var top1 = 0
        var top5 = 0
        var genusCorrect = 0
        var familyCorrect = 0
        var wrongHigh = 0
        for (c in cases) {
            val res = MultiPhotoFusion.fuse(
                if (multi) c.guidedPhotos else listOf(c.quickPhoto),
                context = c.context,
                familyByGenus = familyMap,
            )
            val candNames = res.candidates.map { it.scientificName.lowercase() }
            if (candNames.firstOrNull() == c.trueSpecies.lowercase()) top1++
            if (c.trueSpecies.lowercase() in candNames.take(5)) top5++
            if (candNames.firstOrNull()?.substringBefore(' ') == c.trueGenus.lowercase()) genusCorrect++
            val predFamily = res.topFamily ?: familyMap[candNames.firstOrNull()?.substringBefore(' ')]
            if (predFamily.equals(c.trueFamily, ignoreCase = true)) familyCorrect++
            if (res.tier == ConfidenceTier.HIGH && !res.topSpecies.equals(c.trueSpecies, ignoreCase = true)) {
                wrongHigh++
            }
        }
        return Metrics(top1, top5, genusCorrect, familyCorrect, wrongHigh, cases.size)
    }

    private data class Metrics(
        val top1: Int,
        val top5: Int,
        val genus: Int,
        val family: Int,
        val wrongHigh: Int,
        val total: Int,
    )

    @Test
    fun benchmarkComparesQuickVsGuidedAndGuaranteesZeroWrongHigh() {
        val cases = dataset()
        val quick = evaluate(cases, multi = false)
        val guided = evaluate(cases, multi = true)

        assertEquals("Quick should have 0 wrong HIGH identifications", 0, quick.wrongHigh)
        assertEquals("Guided should have 0 wrong HIGH identifications", 0, guided.wrongHigh)
        assertTrue(
            "Guided top-1 (${guided.top1}/${guided.total}) should improve over or match Quick (${quick.top1}/${quick.total})",
            guided.top1 >= quick.top1,
        )
        assertEquals(cases.size, guided.top5)
        assertEquals(cases.size, guided.genus)
        assertEquals(cases.size, guided.family)
    }
}
