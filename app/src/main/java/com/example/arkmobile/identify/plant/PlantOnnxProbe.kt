package com.example.arkmobile.identify.plant

import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.File

/** Opens the installed graph on CPU and closes it. The weights file must sit beside the graph. */
internal object PlantOnnxProbe : PlantSessionProbe {
    override fun probe(modelFile: File): String? {
        val weights = File(modelFile.parentFile, PlantModelManifest.WEIGHTS_FILE)
        if (!modelFile.isFile || !weights.isFile) return "The plant model files are incomplete."
        return try {
            val environment = OrtEnvironment.getEnvironment()
            OrtSession.SessionOptions().use { options ->
                options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                environment.createSession(modelFile.absolutePath, options).use { }
            }
            null
        } catch (error: Throwable) {
            error.message ?: "The plant model did not load."
        }
    }
}
