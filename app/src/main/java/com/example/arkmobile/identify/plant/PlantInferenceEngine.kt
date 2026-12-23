package com.example.arkmobile.identify.plant

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.graphics.Bitmap
import java.io.File
import java.nio.FloatBuffer

/**
 * One CPU classification. The session is created for the call and closed
 * before this returns, including when inference fails.
 */
internal class PlantInferenceEngine {

    fun predict(bitmap: Bitmap, labels: List<String>, modelFile: File): List<PlantPrediction> {
        if (labels.size != PlantModelManifest.LABEL_COUNT) return emptyList()
        val tensor = PlantImageProcessor.tensor(bitmap) ?: return emptyList()
        val environment = OrtEnvironment.getEnvironment()
        OrtSession.SessionOptions().use { options ->
            options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            environment.createSession(modelFile.absolutePath, options).use { session ->
                OnnxTensor.createTensor(
                    environment,
                    FloatBuffer.wrap(tensor),
                    longArrayOf(1, 3, PlantModelManifest.INPUT_SIZE.toLong(), PlantModelManifest.INPUT_SIZE.toLong()),
                ).use { input ->
                    session.run(mapOf(PlantModelManifest.INPUT_NAME to input)).use { result ->
                        val output = result[0] as? OnnxTensor ?: return emptyList()
                        val buffer = output.floatBuffer
                        if (buffer.remaining() < labels.size) return emptyList()
                        val logits = FloatArray(labels.size)
                        buffer.get(logits)
                        return PlantImageMath.topPredictions(logits, labels, PlantModelManifest.TOP_K)
                    }
                }
            }
        }
    }
}
