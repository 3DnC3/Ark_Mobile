package com.example.arkmobile.identify

import com.example.arkmobile.LabelScore
import com.example.arkmobile.LibraryIdentifySearch
import com.example.arkmobile.identify.plant.PlantPrediction
import com.example.arkmobile.identify.plant.PlantSafetyValidator
import java.util.Locale

/**
 * Visible plant feature hints detected from ML Kit image labels.
 * Helps verify what part of the plant a photograph actually shows — even in
 * Quick Identify or when a user attaches a photo under an approximate step.
 */
enum class VisibleFeature(val label: String) {
    FLOWER("flowers"),
    LEAF("leaves"),
    FRUIT_SEED("fruit/seeds"),
    STEM_BARK("stem/bark"),
    TREE_SHRUB("tree/shrub"),
    GRASS("grass/herb"),
    WHOLE_PLANT("plant foliage"),
    NON_PLANT("non-plant object"),
}

/** Evidence collected from a single photograph within an identification session. */
data class PhotoEvidence(
    val photo: CapturedPlantPhoto,
    val quality: PhotoQualityReport,
    val mlLabels: List<LabelScore> = emptyList(),
    val visibleFeatures: Set<VisibleFeature> = emptySet(),
    val openPlantsPredictions: List<PlantPrediction> = emptyList(),
    val bioClipCandidates: List<BioClipCandidate> = emptyList(),
    /**
     * Same-encoder BioCLIP visual-index matches. Helpful for displaying
     * related articles and tie-breaking, NEVER counted as independent
     * confirmation of BioCLIP.
     */
    val visualCandidates: List<VisualCandidate> = emptyList(),
    val mlPlantLike: Boolean = false,
    val mlNonPlantVeto: Boolean = false,
) {
    /** Normalized view-based diagnostic weight adjusted for image quality. */
    val effectiveWeight: Double
        get() {
            if (!quality.isUsable) return 0.10
            val qualityMultiplier = (0.45 + 0.55 * quality.overallScore).coerceIn(0.25, 1.0)
            // Boost slightly if the detected image content confirms a high-value
            // diagnostic organ (flowers or fruit) even if captured as Whole Plant.
            val viewWeight = maxOf(
                photo.viewType.diagnosticWeight,
                when {
                    VisibleFeature.FLOWER in visibleFeatures -> 1.35
                    VisibleFeature.FRUIT_SEED in visibleFeatures -> 1.25
                    VisibleFeature.LEAF in visibleFeatures -> 1.10
                    else -> 0.0
                },
            )
            return viewWeight * qualityMultiplier
        }
}

/** One fused candidate species across all photographs and models. */
data class FusedCandidate(
    val scientificName: String,
    val genus: String,
    val family: String? = null,
    /** Normalized evidence score in 0..1 (ranking score, NOT a calibrated probability). */
    val fusedScore: Double,
    val openPlantsScore: Double = 0.0,
    val bioClipScore: Double = 0.0,
    val visualSupportScore: Double = 0.0,
    val contextBoost: Double = 0.0,
    val supportingViews: Set<PlantViewType> = emptySet(),
    val supportedByOpenPlants: Boolean = false,
    val supportedByBioClip: Boolean = false,
)

/** Outcome of evaluating one or more photographs together as a single session. */
data class SessionFusionResult(
    val tier: ConfidenceTier,
    val topSpecies: String?,
    val topGenus: String?,
    val topFamily: String?,
    val candidates: List<FusedCandidate>,
    val modelsRan: Set<String>,
    val modelsAgreeOnSpecies: Boolean,
    val modelsAgreeOnGenus: Boolean,
    val modelsAgreeOnFamily: Boolean,
    val crossPhotoConsistency: Double,
    val uncertaintyReasons: List<String>,
    val agreementNotes: List<String>,
    val contributingPhotos: List<PhotoEvidence>,
    val qualityWarnings: List<String>,
    val openPlantsUncertainFlag: Boolean,
    val nonPlantVetoCount: Int,
)

/**
 * Pure multi-photo, multi-model evidence fusion engine.
 *
 * Key guarantees:
 *  - Evaluates photographs as one session rather than blindly averaging scores.
 *  - Applies diagnostic weights (flowers/fruit > leaves > bark/whole plant)
 *    scaled by measured photo quality.
 *  - Treats OpenPlants and BioCLIP as independent models; NEVER double-counts
 *    BioCLIP visual-index hits as independent confirmation.
 *  - Never treats softmax outputs as calibrated probabilities.
 *  - Supports HIGH, MEDIUM, GENUS_ONLY, FAMILY_ONLY, LOW, and UNIDENTIFIED.
 *  - Preserves existing OpenPlants thresholds ([PlantSafetyValidator]) as
 *    diagnostic signals rather than short-circuiting the other model.
 */
object MultiPhotoFusion {

    private val FLOWER_WORDS = setOf("flower", "flowers", "petal", "petals", "blossom", "wildflower", "rose", "daisy", "sunflower")
    private val LEAF_WORDS = setOf("leaf", "leaves", "foliage", "fern", "ivy", "clover", "frond")
    private val FRUIT_WORDS = setOf("fruit", "fruits", "berry", "berries", "seed", "seeds", "cone", "pod", "acorn", "nut", "vegetable")
    private val BARK_WORDS = setOf("bark", "trunk", "stem", "branch", "twig", "wood")
    private val TREE_WORDS = setOf("tree", "trees", "shrub", "bush", "forest", "woodland", "conifer", "evergreen")
    private val GRASS_WORDS = setOf("grass", "grasses", "lawn", "sedge", "reed", "weed")
    private val PLANT_WORDS = setOf("plant", "plants", "flora", "vegetation", "herb", "garden", "nature", "outdoor", "outdoors", "green")

    fun detectFeatures(labels: List<LabelScore>, minConfidence: Float = 0.45f): Set<VisibleFeature> {
        val features = mutableSetOf<VisibleFeature>()
        for (label in labels) {
            if (label.confidence < minConfidence) continue
            val word = label.name.trim().lowercase()
            // Background objects and hard non-plants are visible context.
            // They do not, by themselves, decide that the photo has no plant.
            if (LibraryIdentifySearch.hasNonPlantVetoLabel(listOf(label)) ||
                LibraryIdentifySearch.hasBackgroundObjectLabel(listOf(label))
            ) {
                features += VisibleFeature.NON_PLANT
            }
            when {
                word in FLOWER_WORDS -> features += VisibleFeature.FLOWER
                word in LEAF_WORDS -> features += VisibleFeature.LEAF
                word in FRUIT_WORDS -> features += VisibleFeature.FRUIT_SEED
                word in BARK_WORDS -> features += VisibleFeature.STEM_BARK
                word in TREE_WORDS -> features += VisibleFeature.TREE_SHRUB
                word in GRASS_WORDS -> features += VisibleFeature.GRASS
                word in PLANT_WORDS -> features += VisibleFeature.WHOLE_PLANT
            }
        }
        return features
    }

    /**
     * Combines all photo evidence, optional environmental context, and any
     * known genus→family mappings from the offline botanical library.
     */
    fun fuse(
        evidenceList: List<PhotoEvidence>,
        context: PlantContext? = null,
        familyByGenus: Map<String, String> = emptyMap(),
        contextSupportBySpecies: Map<String, Double> = emptyMap(),
    ): SessionFusionResult {
        if (evidenceList.isEmpty()) {
            return emptyResult()
        }

        val qualityWarnings = evidenceList
            .mapNotNull { it.quality.guidance }
            .distinct()

        val usableEvidence = evidenceList.filter { it.quality.isUsable }
        if (usableEvidence.isEmpty()) {
            return SessionFusionResult(
                tier = ConfidenceTier.UNIDENTIFIED,
                topSpecies = null,
                topGenus = null,
                topFamily = null,
                candidates = emptyList(),
                modelsRan = emptySet(),
                modelsAgreeOnSpecies = false,
                modelsAgreeOnGenus = false,
                modelsAgreeOnFamily = false,
                crossPhotoConsistency = 0.0,
                uncertaintyReasons = listOf("None of the captured photographs were clear enough for reliable analysis."),
                agreementNotes = emptyList(),
                contributingPhotos = evidenceList,
                qualityWarnings = qualityWarnings,
                openPlantsUncertainFlag = true,
                nonPlantVetoCount = evidenceList.count { hardOnly(it) },
            )
        }

        val hardOnlyCount = usableEvidence.count { hardOnly(it) }
        val plantLikeCount = usableEvidence.count { plantLike(it) }
        val anyOpenPlants = usableEvidence.any { it.openPlantsPredictions.isNotEmpty() }
        val anyBioClip = usableEvidence.any { it.bioClipCandidates.isNotEmpty() }

        val modelsRan = mutableSetOf<String>()
        if (anyOpenPlants) modelsRan += "OpenPlants ViT-Base"
        if (anyBioClip) modelsRan += "BioCLIP 2.5 Mobile"
        if (usableEvidence.any { it.mlLabels.isNotEmpty() }) modelsRan += "ML Kit"

        if (hardOnlyCount > 0 && hardOnlyCount >= plantLikeCount && hardOnlyCount * 2 >= usableEvidence.size) {
            return SessionFusionResult(
                tier = ConfidenceTier.UNIDENTIFIED,
                topSpecies = null,
                topGenus = null,
                topFamily = null,
                candidates = emptyList(),
                modelsRan = modelsRan,
                modelsAgreeOnSpecies = false,
                modelsAgreeOnGenus = false,
                modelsAgreeOnFamily = false,
                crossPhotoConsistency = 0.0,
                uncertaintyReasons = listOf("The image labels strongly suggest this photo may not show a plant."),
                agreementNotes = emptyList(),
                contributingPhotos = usableEvidence,
                qualityWarnings = qualityWarnings,
                openPlantsUncertainFlag = false,
                nonPlantVetoCount = hardOnlyCount,
            )
        }

        if (!anyOpenPlants && !anyBioClip) {
            return SessionFusionResult(
                tier = ConfidenceTier.UNIDENTIFIED,
                topSpecies = null,
                topGenus = null,
                topFamily = null,
                candidates = emptyList(),
                modelsRan = modelsRan,
                modelsAgreeOnSpecies = false,
                modelsAgreeOnGenus = false,
                modelsAgreeOnFamily = false,
                crossPhotoConsistency = 0.0,
                uncertaintyReasons = listOf("Neither plant classification model produced candidate species."),
                agreementNotes = emptyList(),
                contributingPhotos = usableEvidence,
                qualityWarnings = qualityWarnings,
                openPlantsUncertainFlag = false,
                nonPlantVetoCount = hardOnlyCount,
            )
        }

        // Accumulate per-model, per-species weighted support WITHOUT blindly averaging
        // incompatible raw scales (softmax 0..1 vs cosine ~0.52..0.67).
        class Acc(val canonical: String) {
            var opWeightSum = 0.0
            var opNormTotal = 0.0
            var bcWeightSum = 0.0
            var bcNormTotal = 0.0
            var visSupport = 0.0
            var opHits = 0
            var bcHits = 0
            val views = mutableSetOf<PlantViewType>()
        }

        val accMap = LinkedHashMap<String, Acc>()
        val visualAlternatives = mutableListOf<VisualAlt>()
        var totalOpWeight = 0.0
        var totalBcWeight = 0.0

        val perPhotoOpTop = mutableListOf<String>()
        val perPhotoBcTop = mutableListOf<String>()
        var openPlantsUncertainAny = false

        for (ev in usableEvidence) {
            val w = ev.effectiveWeight
            if (ev.openPlantsPredictions.isNotEmpty()) {
                totalOpWeight += w
                if (PlantSafetyValidator.uncertain(ev.openPlantsPredictions)) {
                    openPlantsUncertainAny = true
                }
                perPhotoOpTop += normalizeKey(ev.openPlantsPredictions.first().name)
                // Softmax scores are uncalibrated: normalize within photo to top-1 relative strength
                // blended with raw score so low-confidence flat distributions stay weak.
                val maxP = ev.openPlantsPredictions.maxOf { it.probability }.coerceAtLeast(0.01f)
                ev.openPlantsPredictions.forEachIndexed { idx, pred ->
                    val key = normalizeKey(pred.name)
                    if (key.isBlank()) return@forEachIndexed
                    val acc = accMap.getOrPut(key) { Acc(pred.name.trim()) }
                    val rankFactor = rankDecay(idx)
                    // Blended score keeps flat/uncertain softmax low while respecting clear winners.
                    val strength = (0.65 * pred.probability.toDouble() + 0.35 * (pred.probability / maxP) * pred.probability.toDouble())
                        .coerceIn(0.0, 1.0)
                    acc.opWeightSum += w * strength * rankFactor
                    acc.opNormTotal += w
                    acc.opHits++
                    acc.views += ev.photo.viewType
                }
            }
            if (ev.bioClipCandidates.isNotEmpty()) {
                totalBcWeight += w
                perPhotoBcTop += normalizeKey(ev.bioClipCandidates.first().label)
                val minSim = IdentifyConfig.BIOCLIP_ML_MIN_SIMILARITY - 0.08f
                val maxSim = 0.72f
                ev.bioClipCandidates.forEachIndexed { idx, cand ->
                    val key = normalizeKey(cand.label)
                    if (key.isBlank()) return@forEachIndexed
                    val acc = accMap.getOrPut(key) { Acc(cand.label.trim()) }
                    val scaledSim = ((cand.similarity - minSim) / (maxSim - minSim)).toDouble().coerceIn(0.05, 1.0)
                    val rankFactor = rankDecay(idx)
                    acc.bcWeightSum += w * scaledSim * rankFactor
                    acc.bcNormTotal += w
                    acc.bcHits++
                    acc.views += ev.photo.viewType
                }
            }
            // Same-encoder BioCLIP visual-index matches. A hit that neither
            // classifier proposed is kept as an alternative note. It is never
            // inserted into the fused ranking and never counted as a second model.
            for (vis in ev.visualCandidates) {
                val visBinomial = extractBinomial(vis.title)
                val key = normalizeKey(visBinomial)
                if (key.isBlank() || vis.similarity < IdentifyConfig.VISUAL_MIN_SIMILARITY) continue
                val acc = accMap[key]
                if (acc == null) {
                    visualAlternatives += VisualAlt(visBinomial, key, vis.similarity, inClassifiers = false)
                    continue
                }
                val tinySupport = ((vis.similarity - IdentifyConfig.VISUAL_MIN_SIMILARITY) / 0.40)
                    .coerceIn(0.0, 1.0) * 0.05
                acc.visSupport = maxOf(acc.visSupport, tinySupport)
                visualAlternatives += VisualAlt(visBinomial, key, vis.similarity, inClassifiers = true)
            }
        }

        // Compute per-model top winners across the whole session.
        val opTopEntry = accMap.entries
            .filter { it.value.opHits > 0 }
            .maxByOrNull { it.value.opWeightSum }
        val bcTopEntry = accMap.entries
            .filter { it.value.bcHits > 0 }
            .maxByOrNull { it.value.bcWeightSum }

        val opTopSpecies = opTopEntry?.value?.canonical
        val bcTopSpecies = bcTopEntry?.value?.canonical
        val opTopGenus = opTopSpecies?.let { BioClipScoring.genusOf(it) }.orEmpty()
        val bcTopGenus = bcTopSpecies?.let { BioClipScoring.genusOf(it) }.orEmpty()
        val opTopFamily = familyByGenus[opTopGenus]
        val bcTopFamily = familyByGenus[bcTopGenus]

        val bothModelsRan = anyOpenPlants && anyBioClip
        val agreeSpecies = bothModelsRan &&
            opTopSpecies != null && bcTopSpecies != null &&
            normalizeKey(opTopSpecies) == normalizeKey(bcTopSpecies)
        val agreeGenus = bothModelsRan &&
            opTopGenus.isNotBlank() && opTopGenus == bcTopGenus
        val agreeFamily = bothModelsRan &&
            !opTopFamily.isNullOrBlank() && opTopFamily.equals(bcTopFamily, ignoreCase = true)

        // Fuse candidate scores:
        //  - Both models active: require balanced evidence from both (50/50 weights).
        //  - One model active: normalize to that model alone (and cap tier at MEDIUM!).
        //  - Visual-index support is stored for tie-breaks only. It is NOT added
        //    to the ranking score, so the same BioCLIP encoder cannot raise
        //    confidence or push a result to HIGH.
        //  - Context support: gentle boost (max +0.06), NEVER excludes any species!
        val fused = accMap.entries.map { (key, acc) ->
            val opNorm = if (totalOpWeight > 0.0) (acc.opWeightSum / totalOpWeight).coerceIn(0.0, 1.0) else 0.0
            val bcNorm = if (totalBcWeight > 0.0) (acc.bcWeightSum / totalBcWeight).coerceIn(0.0, 1.0) else 0.0
            val baseScore = when {
                bothModelsRan -> 0.50 * opNorm + 0.50 * bcNorm
                anyOpenPlants -> opNorm
                else -> bcNorm
            }
            val ctxBoost = (contextSupportBySpecies[key] ?: 0.0).coerceIn(0.0, 0.06)
            val genus = BioClipScoring.genusOf(acc.canonical)
            val totalScore = (baseScore + ctxBoost).coerceIn(0.0, 1.0)
            FusedCandidate(
                scientificName = acc.canonical,
                genus = genus,
                family = familyByGenus[genus],
                fusedScore = totalScore,
                openPlantsScore = opNorm,
                bioClipScore = bcNorm,
                visualSupportScore = acc.visSupport,
                contextBoost = ctxBoost,
                supportingViews = acc.views.toSet(),
                supportedByOpenPlants = acc.opHits > 0,
                supportedByBioClip = acc.bcHits > 0,
            )
        }.sortedWith(
            compareByDescending<FusedCandidate> { it.fusedScore }
                .thenByDescending { it.visualSupportScore },
        )

        val leader = fused.firstOrNull()
        val runnerUp = fused.getOrNull(1)
        val scoreMargin = if (leader != null && runnerUp != null) {
            leader.fusedScore - runnerUp.fusedScore
        } else {
            leader?.fusedScore ?: 0.0
        }

        // Cross-photo consistency: measure genus agreement among views instead of
        // requiring flower and leaf photos to produce identical species probabilities.
        val allPhotoTopGenera = (perPhotoOpTop + perPhotoBcTop)
            .map { BioClipScoring.genusOf(it) }
            .filter { it.isNotBlank() }
        val consistency = if (allPhotoTopGenera.size <= 1) {
            1.0
        } else {
            val dominant = allPhotoTopGenera.groupingBy { it }.eachCount().maxOf { it.value }
            dominant.toDouble() / allPhotoTopGenera.size.toDouble()
        }

        val uncertaintyReasons = mutableListOf<String>()
        val agreementNotes = mutableListOf<String>()

        if (bothModelsRan) {
            when {
                agreeSpecies -> agreementNotes += "Both OpenPlants and BioCLIP agree on $opTopSpecies."
                agreeGenus -> {
                    agreementNotes += "Both models agree on genus ${opTopGenus.replaceFirstChar { it.uppercase() }}, but disagree on species."
                    uncertaintyReasons += "OpenPlants favored $opTopSpecies while BioCLIP favored $bcTopSpecies."
                }
                agreeFamily -> {
                    agreementNotes += "Both models point to family $opTopFamily, but disagree on genus."
                    uncertaintyReasons += "OpenPlants favored $opTopSpecies while BioCLIP favored $bcTopSpecies."
                }
                else -> {
                    uncertaintyReasons += "Models disagree: OpenPlants favored $opTopSpecies while BioCLIP favored $bcTopSpecies."
                }
            }
        } else if (anyOpenPlants) {
            uncertaintyReasons += "Only OpenPlants ran for this session (BioCLIP unavailable); single-model results cannot reach HIGH confidence."
        } else {
            uncertaintyReasons += "Only BioCLIP ran for this session (OpenPlants unavailable or skipped for memory); single-model results cannot reach HIGH confidence."
        }

        if (openPlantsUncertainAny) {
            uncertaintyReasons += "OpenPlants softmax score did not exceed its existing uncertainty threshold (20% / 5 pp margin; uncalibrated score)."
        }
        if (usableEvidence.size > 1 && consistency < 0.6) {
            uncertaintyReasons += "Different photographs suggested different genera (cross-photo agreement ${"%.0f".format(Locale.US, consistency * 100)}%)."
        }
        if (hardOnlyCount > 0) {
            uncertaintyReasons += "$hardOnlyCount photograph(s) triggered a non-plant label warning."
        }
        val backgroundNames = usableEvidence
            .flatMap { it.mlLabels }
            .filter { LibraryIdentifySearch.hasBackgroundObjectLabel(listOf(it)) }
            .map { it.name.trim().lowercase() }
            .distinct()
        if (plantLikeCount > 0 && backgroundNames.isNotEmpty()) {
            agreementNotes += "Also detected: ${backgroundNames.joinToString(", ")}. " +
                "Those labels are background context and do not override the plant evidence."
        }
        noteVisualDisagreement(visualAlternatives, leader, agreementNotes)
        if (context != null && !context.isEmpty() && contextSupportBySpecies.isEmpty()) {
            agreementNotes += "Optional context (${context.summaryLine()}) noted; no species were excluded."
        }

        // Determine honest taxonomic ConfidenceTier!
        // fusedScore excludes visual-index support, so that index cannot reach HIGH.
        val mlGateOk = hardOnlyCount == 0 && (plantLikeCount > 0 || usableEvidence.all { it.mlLabels.isEmpty() })
        val strongQuality = usableEvidence.any { it.quality.overallScore >= 0.48 }
        val distinctViews = usableEvidence.map { it.photo.viewType }.toSet().size
        val mixedHardAndPlant = usableEvidence.any { hardSubject(it) && plantLike(it) }
        val backgroundWithoutPlant = usableEvidence.any {
            !plantLike(it) && !hardSubject(it) && LibraryIdentifySearch.hasBackgroundObjectLabel(it.mlLabels)
        }

        var tier = when {
            leader == null -> ConfidenceTier.UNIDENTIFIED
            bothModelsRan && agreeSpecies && mlGateOk && strongQuality &&
                !openPlantsUncertainAny && leader.fusedScore >= 0.42 &&
                (scoreMargin >= 0.08 || distinctViews >= 2) &&
                consistency >= 0.60 ->
                ConfidenceTier.HIGH
            bothModelsRan && agreeSpecies && mlGateOk && leader.fusedScore >= 0.25 ->
                ConfidenceTier.MEDIUM
            bothModelsRan && agreeGenus && !agreeSpecies && mlGateOk ->
                ConfidenceTier.GENUS_ONLY
            bothModelsRan && agreeFamily && !agreeGenus && mlGateOk ->
                ConfidenceTier.FAMILY_ONLY
            bothModelsRan && !agreeGenus && !agreeFamily ->
                ConfidenceTier.LOW
            !bothModelsRan && mlGateOk && leader.fusedScore >= 0.25 -> {
                // Single-model path: cap at MEDIUM (never HIGH without a second independent model!).
                // If top candidates share a genus with weak species separation, report GENUS_ONLY.
                val sameGenusClose = runnerUp != null &&
                    runnerUp.genus == leader.genus &&
                    scoreMargin < 0.06
                if (sameGenusClose) ConfidenceTier.GENUS_ONLY else ConfidenceTier.MEDIUM
            }
            !mlGateOk && hardOnlyCount > 0 -> ConfidenceTier.UNIDENTIFIED
            else -> ConfidenceTier.LOW
        }

        if (mixedHardAndPlant) {
            if (tier == ConfidenceTier.HIGH || tier == ConfidenceTier.MEDIUM) {
                tier = ConfidenceTier.LOW
            }
            uncertaintyReasons += "A non-plant subject was also detected beside the plant. " +
                "Take a closer photo of just the plant before treating a name as an identification."
        } else if (backgroundWithoutPlant && plantLikeCount == 0 && hardOnlyCount == 0) {
            val convincing = bothModelsRan && agreeSpecies && !openPlantsUncertainAny && strongQuality &&
                (leader?.fusedScore ?: 0.0) >= 0.42 && consistency >= 0.60
            val named = backgroundNames.joinToString(", ").ifBlank { "non-plant object" }
            if (convincing) {
                tier = ConfidenceTier.LOW
                uncertaintyReasons += "$named detected and no plant label was found. " +
                    "Take a closer photo of the plant before treating a name as an identification."
            } else {
                tier = ConfidenceTier.UNIDENTIFIED
                uncertaintyReasons += "The photo is ambiguous. A non-plant object was detected and the plant match is not clear. " +
                    "Take a closer photo of just the plant."
            }
        }

        val resolvedSpecies = if (tier == ConfidenceTier.HIGH || tier == ConfidenceTier.MEDIUM) {
            leader?.scientificName
        } else {
            null
        }
        val resolvedGenus = when (tier) {
            ConfidenceTier.HIGH, ConfidenceTier.MEDIUM, ConfidenceTier.GENUS_ONLY ->
                if (agreeGenus && opTopGenus.isNotBlank()) opTopGenus else leader?.genus
            else -> null
        }
        val resolvedFamily = when (tier) {
            ConfidenceTier.HIGH, ConfidenceTier.MEDIUM, ConfidenceTier.GENUS_ONLY, ConfidenceTier.FAMILY_ONLY ->
                if (agreeFamily) opTopFamily else leader?.family
            else -> null
        }

        return SessionFusionResult(
            tier = tier,
            topSpecies = resolvedSpecies,
            topGenus = resolvedGenus?.takeIf { it.isNotBlank() }?.replaceFirstChar { it.uppercase() },
            topFamily = resolvedFamily,
            candidates = fused.take(IdentifyConfig.BIOCLIP_TOP_K),
            modelsRan = modelsRan,
            modelsAgreeOnSpecies = agreeSpecies,
            modelsAgreeOnGenus = agreeGenus,
            modelsAgreeOnFamily = agreeFamily,
            crossPhotoConsistency = consistency,
            uncertaintyReasons = uncertaintyReasons,
            agreementNotes = agreementNotes,
            contributingPhotos = usableEvidence,
            qualityWarnings = qualityWarnings,
            openPlantsUncertainFlag = openPlantsUncertainAny,
            nonPlantVetoCount = hardOnlyCount,
        )
    }

    private class VisualAlt(
        val binomial: String,
        val key: String,
        val similarity: Double,
        val inClassifiers: Boolean,
    )

    /** Medicine or animal label, or a caller flag set only for that case. */
    private fun hardSubject(ev: PhotoEvidence): Boolean =
        ev.mlNonPlantVeto || LibraryIdentifySearch.hasNonPlantVetoLabel(ev.mlLabels)

    private fun plantLike(ev: PhotoEvidence): Boolean =
        ev.mlPlantLike || LibraryIdentifySearch.hasPlantLikeLabel(ev.mlLabels)

    /** Hard subject with no plant-like label. Background objects are not included. */
    private fun hardOnly(ev: PhotoEvidence): Boolean = hardSubject(ev) && !plantLike(ev)

    /**
     * Records a visual-index binomial that is not the classifier leader.
     * The note says whether a classifier also proposed it. Either way it is
     * the same BioCLIP encoder, not a second model.
     */
    private fun noteVisualDisagreement(
        alternatives: List<VisualAlt>,
        leader: FusedCandidate?,
        agreementNotes: MutableList<String>,
    ) {
        val best = alternatives.maxByOrNull { it.similarity } ?: return
        val leaderKey = leader?.let { normalizeKey(it.scientificName) }
        if (leaderKey != null && best.key == leaderKey) return
        agreementNotes += if (best.inClassifiers) {
            "Visual index also matched ${best.binomial}. This uses the same BioCLIP encoder, " +
                "not a second model, and does not raise confidence."
        } else {
            "Visual index suggested ${best.binomial}, which neither classifier proposed. " +
                "This is an alternative only, not independent confirmation."
        }
    }

    private fun emptyResult() = SessionFusionResult(
        tier = ConfidenceTier.UNIDENTIFIED,
        topSpecies = null,
        topGenus = null,
        topFamily = null,
        candidates = emptyList(),
        modelsRan = emptySet(),
        modelsAgreeOnSpecies = false,
        modelsAgreeOnGenus = false,
        modelsAgreeOnFamily = false,
        crossPhotoConsistency = 0.0,
        uncertaintyReasons = listOf("No photographs were provided for identification."),
        agreementNotes = emptyList(),
        contributingPhotos = emptyList(),
        qualityWarnings = emptyList(),
        openPlantsUncertainFlag = false,
        nonPlantVetoCount = 0,
    )

    private fun rankDecay(index: Int): Double = when (index) {
        0 -> 1.0
        1 -> 0.55
        2 -> 0.35
        3 -> 0.22
        else -> 0.15
    }

    fun normalizeKey(name: String): String =
        name.trim().lowercase().replace(Regex("\\s+"), " ")

    private fun extractBinomial(title: String): String {
        val clean = title.substringBefore("—").substringBefore(" - ").trim()
        val tokens = clean.split(Regex("\\s+")).filter { it.isNotEmpty() }
        return if (tokens.size >= 2) "${tokens[0]} ${tokens[1]}" else clean
    }
}
