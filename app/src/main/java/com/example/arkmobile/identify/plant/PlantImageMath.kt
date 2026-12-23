package com.example.arkmobile.identify.plant

import kotlin.math.exp

/**
 * Pure preprocessing and ranking for the OpenPlants ViT contract:
 * NCHW float32, resize already applied, rescale by 1/255, then (x - 0.5) / 0.5.
 * Logits are raw. Probabilities are a softmax. The model card publishes no
 * confidence cutoff.
 */
internal object PlantImageMath {

    fun normalize(channel: Int): Float {
        val unit = (channel and 0xFF) / 255f
        return (unit - 0.5f) / 0.5f
    }

    /** [pixels] is ARGB, length size*size. Returns null when the shape is wrong. */
    fun tensor(pixels: IntArray, size: Int): FloatArray? {
        if (size <= 0 || pixels.size != size * size) return null
        val plane = size * size
        val out = FloatArray(3 * plane)
        for (index in pixels.indices) {
            val pixel = pixels[index]
            out[index] = normalize(pixel shr 16)
            out[plane + index] = normalize(pixel shr 8)
            out[2 * plane + index] = normalize(pixel)
        }
        return out
    }

    fun softmax(logits: FloatArray): FloatArray {
        if (logits.isEmpty()) return FloatArray(0)
        var max = logits[0]
        for (value in logits) if (value > max) max = value
        val raised = DoubleArray(logits.size)
        var sum = 0.0
        for (index in logits.indices) {
            val value = exp((logits[index] - max).toDouble())
            raised[index] = value
            sum += value
        }
        if (sum == 0.0) return FloatArray(logits.size)
        return FloatArray(logits.size) { index -> (raised[index] / sum).toFloat() }
    }

    fun topPredictions(logits: FloatArray, labels: List<String>, topK: Int): List<PlantPrediction> {
        if (topK <= 0 || logits.isEmpty() || logits.size != labels.size) return emptyList()
        val probabilities = softmax(logits)
        return probabilities.indices
            .sortedByDescending { probabilities[it] }
            .take(topK)
            .map { index -> PlantPrediction(labels[index], probabilities[index]) }
    }
}
