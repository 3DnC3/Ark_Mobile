package com.example.arkmobile.identify.plant

import java.io.File

/** Validates that the installed plant model files and weights exist. */
internal object PlantOnnxProbe : PlantSessionProbe {
    override fun probe(modelFile: File): String? {
        val weights = File(modelFile.parentFile, PlantModelManifest.WEIGHTS_FILE)
        if (!modelFile.isFile || !weights.isFile) return "The plant model files are incomplete."
        return null
    }
}
