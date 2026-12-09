package com.example.arkmobile

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Decodes a camera JPEG upright and small enough to label. */
object PhotoBitmaps {

    fun decodeUpright(path: String, maxSide: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if ((bounds.outWidth <= 0) || (bounds.outHeight <= 0)) return null
        var sample = 1
        while (((bounds.outWidth / sample) > maxSide) || ((bounds.outHeight / sample) > maxSide)) {
            sample *= 2
        }
        val sampled = BitmapFactory.decodeFile(
            path,
            BitmapFactory.Options().apply { inSampleSize = sample },
        ) ?: return null
        val degrees = rotationDegrees(path)
        if (degrees == 0) return sampled
        val matrix = Matrix().apply { postRotate(degrees.toFloat()) }
        val rotated = Bitmap.createBitmap(sampled, 0, 0, sampled.width, sampled.height, matrix, true)
        if (rotated != sampled) sampled.recycle()
        return rotated
    }

    private fun rotationDegrees(path: String): Int {
        val orientation = ExifInterface(path).getAttributeInt(
            ExifInterface.TAG_ORIENTATION,
            ExifInterface.ORIENTATION_NORMAL,
        )
        return when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90
            ExifInterface.ORIENTATION_ROTATE_180 -> 180
            ExifInterface.ORIENTATION_ROTATE_270 -> 270
            else -> 0
        }
    }
}

/** On-device photo labels. The model is packaged with the app and does not use the network. */
class PhotoLabeler {

    suspend fun label(path: String): List<LabelScore> {
        val bitmap = PhotoBitmaps.decodeUpright(path, 640) ?: return emptyList()
        val image = InputImage.fromBitmap(bitmap, 0)
        val labeler = ImageLabeling.getClient(
            ImageLabelerOptions.Builder().setConfidenceThreshold(0.4f).build(),
        )
        return try {
            labeler.process(image).await()
                .asSequence()
                .map { LabelScore(it.text, it.confidence) }
                .sortedByDescending { it.confidence }
                .take(6)
                .toList()
        } finally {
            labeler.close()
            bitmap.recycle()
        }
    }

    private suspend fun <T> com.google.android.gms.tasks.Task<T>.await(): T {
        return suspendCancellableCoroutine { continuation ->
            addOnSuccessListener { result -> continuation.resume(result) }
            addOnFailureListener { error -> continuation.resumeWithException(error) }
        }
    }
}
