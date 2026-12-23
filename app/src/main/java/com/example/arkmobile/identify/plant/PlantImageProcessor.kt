package com.example.arkmobile.identify.plant

import android.graphics.Bitmap
import androidx.core.graphics.scale

/** Resizes one photo to the ViT input and applies the published normalization. */
internal object PlantImageProcessor {

    fun tensor(source: Bitmap): FloatArray? {
        val size = PlantModelManifest.INPUT_SIZE
        val scaled = if (source.width == size && source.height == size) {
            source
        } else {
            source.scale(size, size, true)
        }
        return try {
            val pixels = IntArray(size * size)
            scaled.getPixels(pixels, 0, size, 0, 0, size, size)
            PlantImageMath.tensor(pixels, size)
        } finally {
            if (scaled !== source) scaled.recycle()
        }
    }
}
