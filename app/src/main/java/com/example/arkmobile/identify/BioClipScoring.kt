package com.example.arkmobile.identify

/** One BioCLIP zero-shot species candidate: a taxa-table label and its
 *  image/text cosine similarity (BioCLIP 2.5 values cluster ~0.52–0.67). */
data class BioClipCandidate(
    val label: String,
    val similarity: Float,
)

/**
 * Pure ranking + acceptance logic for BioCLIP 2.5 Mobile candidates.
 * Kept free of Android/ONNX types so the gate can be unit-tested; the
 * Android side ([BioClipPlantDescriber]) only supplies the embedding,
 * the dequantized taxa table, and the labels.
 */
object BioClipScoring {

    /**
     * Cosine-rank [labels] against [embedding] over the flat taxa table
     * ([taxaFlat] is row-major [dim]-float rows; [taxaNorms] their L2
     * norms, precomputed at load). Returns the top [topK] candidates in
     * descending similarity, or an empty list on any shape mismatch.
     */
    fun rank(
        embedding: FloatArray,
        taxaFlat: FloatArray,
        taxaNorms: FloatArray,
        labels: List<String>,
        dim: Int,
        topK: Int,
    ): List<BioClipCandidate> {
        if (dim <= 0 || topK <= 0) return emptyList()
        if (embedding.size != dim) return emptyList()
        if (labels.isEmpty()) return emptyList()
        if (taxaFlat.size != labels.size * dim) return emptyList()
        if (taxaNorms.size != labels.size) return emptyList()
        var embeddingNorm = 0.0
        for (value in embedding) embeddingNorm += value.toDouble() * value
        embeddingNorm = kotlin.math.sqrt(embeddingNorm)
        if (embeddingNorm <= 0.0) return emptyList()

        val scored = ArrayList<BioClipCandidate>(labels.size)
        for (row in labels.indices) {
            val base = row * dim
            var dot = 0.0
            for (i in 0 until dim) {
                dot += embedding[i].toDouble() * taxaFlat[base + i].toDouble()
            }
            val norm = taxaNorms[row].toDouble()
            val similarity = if (norm > 0.0) (dot / (embeddingNorm * norm)).toFloat() else 0f
            scored += BioClipCandidate(labels[row], similarity)
        }
        scored.sortByDescending { it.similarity }
        return scored.take(topK)
    }

    /** Top-1 minus top-2 similarity (0 when fewer than two candidates). */
    fun margin(candidates: List<BioClipCandidate>): Float {
        if (candidates.size < 2) return 0f
        return candidates[0].similarity - candidates[1].similarity
    }

    /** First alphabetic token of a species/article title, lowercased —
     *  the genus for binomials ("Taraxacum officinale — Dandelion"). */
    fun genusOf(title: String): String =
        title.lowercase().split(Regex("[^\\p{L}]+")).firstOrNull { it.isNotEmpty() }.orEmpty()

    /**
     * Whether BioCLIP's candidates may name the photo.
     *
     * BioCLIP zero-shot over plants only has no "not a plant" answer:
     * screenshots and pill photos still score ~0.6 against some species.
     * So a high similarity alone never accepts. Acceptance requires an
     * independent corroboration:
     *  - an *independent* visual candidate ([visualIsIndependent] == true)
     *    from the same genus as any BioCLIP top candidate (NOTE: the current
     *    [PlantVisualSearch] index shares the BioCLIP encoder and is NOT
     *    independent, so callers must pass `visualIsIndependent = false`), or
     *  - a plant-like ML Kit label together with a clear BioCLIP winner
     *    (similarity and margin above the caller's thresholds).
     * A confident medicine or animal label, with no plant-like label, vetoes
     * both. A person, hand, bottle, or phone in the frame does not.
     */
    fun accepted(
        candidates: List<BioClipCandidate>,
        visualTitles: List<String>,
        mlPlantLike: Boolean,
        mlNonPlantVeto: Boolean,
        minSimilarityForMl: Float,
        minMarginForMl: Float,
        visualIsIndependent: Boolean = true,
    ): Boolean {
        if (candidates.isEmpty() || mlNonPlantVeto) return false
        if (visualIsIndependent) {
            val bioGenera = candidates.map { genusOf(it.label) }.filter { it.isNotEmpty() }.toSet()
            val corroborated = visualTitles.any { genusOf(it) in bioGenera }
            if (corroborated) return true
        }
        val top = candidates[0]
        return mlPlantLike &&
            top.similarity >= minSimilarityForMl &&
            margin(candidates) >= minMarginForMl
    }
}
