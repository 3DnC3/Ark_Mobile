package com.example.arkmobile.identify.plant

import java.util.Locale

/**
 * App policy for showing an OpenPlants result. The published model has no
 * confidence threshold and no edibility label. A photo score never means
 * the plant is safe to eat.
 */
internal object PlantSafetyValidator {

    /** Below this top softmax score the name stays an uncertain candidate. */
    const val MIN_TOP_PROBABILITY = 0.20f

    /** Below this gap to the next species the name stays an uncertain candidate. */
    const val MIN_MARGIN = 0.05f

    const val PHOTO_IS_NOT_PROOF =
        "A photo match does not show that this plant is safe to eat. " +
            "Do not eat or use it unless you have verified the species yourself."

    fun uncertain(predictions: List<PlantPrediction>): Boolean {
        val top = predictions.firstOrNull() ?: return true
        if (top.name.isBlank() || top.probability < MIN_TOP_PROBABILITY) return true
        val second = predictions.getOrNull(1)?.probability ?: 0f
        return top.probability - second < MIN_MARGIN
    }

    fun uncertainNote(predictions: List<PlantPrediction>): String {
        val listed = predictions.joinToString(", ") { prediction ->
            prediction.name + " (" + String.format(Locale.US, "%.0f", prediction.probability * 100f) + "%)"
        }
        val names = if (listed.isBlank()) "." else ": $listed."
        return "The plant model is not confident$names Do not eat or use the plant based on this photo."
    }
}
