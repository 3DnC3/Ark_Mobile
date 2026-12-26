package com.example.arkmobile.shared.identify

import kotlin.math.sqrt

data class PlantCandidate(val label: String, val similarity: Float)

data class PhotoLabel(val name: String, val confidence: Float)

data class NpyLayout(val float32: Boolean, val rows: Int, val cols: Int, val offset: Int)

private const val MIN_SIMILARITY = 0.58f
private const val MIN_MARGIN = 0.01f
private const val LABEL_CONFIDENCE = 0.70f

private val plantLabels = setOf(
    "plant", "plants", "flower", "flowers", "petal", "petals",
    "leaf", "leaves", "tree", "trees", "grass", "sky", "cloud",
    "nature", "outdoor", "outdoors", "green", "vegetation", "flora",
    "garden", "soil", "ground", "field", "landscape", "sunlight",
    "close-up", "macro", "food", "vegetable", "vegetables", "fruit",
    "fruits", "forest", "branch", "twig", "jungle", "prairie", "swamp",
    "farm", "flowerpot", "trunk",
)

private val vetoLabels = setOf(
    "pill", "tablet", "capsule", "medicine", "medication", "drug",
    "person", "man", "woman", "dog", "cat", "bird", "fish", "car",
    "bottle", "phone", "computer",
)

fun rankPlants(
    embedding: FloatArray,
    taxaFlat: FloatArray,
    taxaNorms: FloatArray,
    labels: List<String>,
    dim: Int,
    topK: Int,
): List<PlantCandidate> {
    if (dim <= 0 || topK <= 0) return emptyList()
    if (embedding.size != dim || labels.isEmpty()) return emptyList()
    if (taxaFlat.size != labels.size * dim || taxaNorms.size != labels.size) return emptyList()
    var embeddingNorm = 0.0
    for (value in embedding) embeddingNorm += value.toDouble() * value
    embeddingNorm = sqrt(embeddingNorm)
    if (embeddingNorm <= 0.0) return emptyList()
    val scored = ArrayList<PlantCandidate>(labels.size)
    for (row in labels.indices) {
        val base = row * dim
        var dot = 0.0
        for (index in 0 until dim) {
            dot += embedding[index].toDouble() * taxaFlat[base + index].toDouble()
        }
        val norm = taxaNorms[row].toDouble()
        val similarity = if (norm > 0.0) (dot / (embeddingNorm * norm)).toFloat() else 0f
        scored += PlantCandidate(labels[row], similarity)
    }
    scored.sortByDescending { it.similarity }
    return scored.take(topK)
}

fun plantMargin(candidates: List<PlantCandidate>): Float {
    if (candidates.size < 2) return 0f
    return candidates[0].similarity - candidates[1].similarity
}

fun genusOf(title: String): String =
    title.lowercase().split(Regex("[^\\p{L}]+")).firstOrNull { it.isNotEmpty() }.orEmpty()

fun plantLike(labels: List<PhotoLabel>): Boolean =
    labels.any { it.confidence >= LABEL_CONFIDENCE && it.name.trim().lowercase() in plantLabels }

fun nonPlantVeto(labels: List<PhotoLabel>): Boolean =
    labels.any { it.confidence >= LABEL_CONFIDENCE && it.name.trim().lowercase() in vetoLabels }

fun plantAccepted(
    candidates: List<PlantCandidate>,
    visualTitles: List<String>,
    mlPlantLike: Boolean,
    mlNonPlantVeto: Boolean,
): Boolean {
    if (candidates.isEmpty() || mlNonPlantVeto) return false
    val genera = candidates.map { genusOf(it.label) }.filter { it.isNotEmpty() }.toSet()
    if (visualTitles.any { genusOf(it) in genera }) return true
    val top = candidates[0]
    return mlPlantLike && top.similarity >= MIN_SIMILARITY && plantMargin(candidates) >= MIN_MARGIN
}

fun plantReply(candidates: List<PlantCandidate>, accepted: Boolean): String {
    if (candidates.isEmpty()) return ""
    val lines = candidates.joinToString("\n") { "${it.label} ${similarityText(it.similarity)}" }
    val lead = if (accepted) {
        "Candidate: ${candidates[0].label}. This is a visual match, not an edibility or safety judgment."
    } else {
        "Not confirmed. The top visual candidates are below. This is not an identification."
    }
    return "$lead\n$lines"
}

fun similarityText(value: Float): String {
    val scaled = (value * 1000f).toInt().coerceIn(0, 1000)
    val whole = scaled / 1000
    val fraction = (scaled % 1000).toString().padStart(3, '0')
    return "$whole.$fraction"
}

fun scientificNames(json: String): List<String> =
    Regex("\"scientific\"\\s*:\\s*\"([^\"\\\\]*)\"")
        .findAll(json)
        .map { it.groupValues[1] }
        .toList()

fun npyLayout(prefix: ByteArray): NpyLayout? {
    if (prefix.size < 10 || prefix[0] != 0x93.toByte()) return null
    if (prefix.decodeToString(1, 6) != "NUMPY") return null
    val major = prefix[6].toInt() and 0xFF
    val headerStart: Int
    val headerLength: Int
    if (major == 1) {
        headerStart = 10
        headerLength = (prefix[8].toInt() and 0xFF) or ((prefix[9].toInt() and 0xFF) shl 8)
    } else if (major == 2 && prefix.size >= 12) {
        headerStart = 12
        headerLength = (prefix[8].toInt() and 0xFF) or
            ((prefix[9].toInt() and 0xFF) shl 8) or
            ((prefix[10].toInt() and 0xFF) shl 16) or
            ((prefix[11].toInt() and 0xFF) shl 24)
    } else {
        return null
    }
    val headerEnd = headerStart + headerLength
    if (headerLength <= 0 || prefix.size < headerEnd) return null
    val header = prefix.decodeToString(headerStart, headerEnd)
    val descr = Regex("'descr': '([^']+)'").find(header)?.groupValues?.get(1) ?: return null
    val shape = Regex("'shape': \\((\\d+), (\\d+)\\)").find(header) ?: return null
    val rows = shape.groupValues[1].toIntOrNull() ?: return null
    val cols = shape.groupValues[2].toIntOrNull() ?: return null
    if (rows <= 0 || cols <= 0) return null
    return NpyLayout(descr == "<f4" || descr == "|f4", rows, cols, headerEnd)
}
