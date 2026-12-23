package com.example.arkmobile.identify.plant

/** One species candidate from the OpenPlants classifier. [probability] is a softmax score in 0..1. */
data class PlantPrediction(
    val name: String,
    val probability: Float,
)
