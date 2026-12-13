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
        val transform = exifTransform(orientationOf(path))
        if (transform.isIdentity) return sampled
        val matrix = Matrix().apply {
            postRotate(transform.rotateDegrees.toFloat())
            if (transform.flipHorizontal) postScale(-1f, 1f)
            if (transform.flipVertical) postScale(1f, -1f)
        }
        val oriented = Bitmap.createBitmap(sampled, 0, 0, sampled.width, sampled.height, matrix, true)
        if (oriented != sampled) sampled.recycle()
        return oriented
    }

    private fun orientationOf(path: String): Int = runCatching {
        ExifInterface(path).getAttributeInt(
            ExifInterface.TAG_ORIENTATION,
            ExifInterface.ORIENTATION_NORMAL,
        )
    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
}

/**
 * The transform needed to display a decoded JPEG upright. Rotation alone is
 * not enough: front cameras and some editors store a mirror/flip flag
 * (selfies otherwise come out mirrored), and transpose/transverse combine a
 * rotation with a horizontal flip. Kept platform-free so it is unit tested.
 */
internal data class ExifTransform(
    val rotateDegrees: Int = 0,
    val flipHorizontal: Boolean = false,
    val flipVertical: Boolean = false,
) {
    val isIdentity: Boolean
        get() = rotateDegrees == 0 && !flipHorizontal && !flipVertical
}

internal fun exifTransform(orientation: Int): ExifTransform = when (orientation) {
    ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> ExifTransform(flipHorizontal = true)
    ExifInterface.ORIENTATION_ROTATE_180 -> ExifTransform(rotateDegrees = 180)
    ExifInterface.ORIENTATION_FLIP_VERTICAL -> ExifTransform(flipVertical = true)
    ExifInterface.ORIENTATION_TRANSPOSE -> ExifTransform(rotateDegrees = 90, flipHorizontal = true)
    ExifInterface.ORIENTATION_ROTATE_90 -> ExifTransform(rotateDegrees = 90)
    ExifInterface.ORIENTATION_TRANSVERSE -> ExifTransform(rotateDegrees = 270, flipHorizontal = true)
    ExifInterface.ORIENTATION_ROTATE_270 -> ExifTransform(rotateDegrees = 270)
    else -> ExifTransform()
}

/**
 * On-device photo labels. The model is packaged with the app and does not use
 * the network.
 *
 * The ML Kit client is process-wide and never closed: creating it per call
 * cost seconds on mid-range phones, and the BioCLIP path labels the same
 * photo twice (corroboration + fallback). ML Kit clients are thread-safe.
 */
class PhotoLabeler {

    suspend fun label(path: String): List<LabelScore> {
        val bitmap = PhotoBitmaps.decodeUpright(path, 640) ?: return emptyList()
        val image = InputImage.fromBitmap(bitmap, 0)
        val labeler = sharedLabeler
        return try {
            labeler.process(image).await()
                .asSequence()
                .map { LabelScore(it.text, it.confidence) }
                .sortedByDescending { it.confidence }
                .take(6)
                .toList()
        } finally {
            bitmap.recycle()
        }
    }

    private companion object {
        val sharedLabeler by lazy {
            ImageLabeling.getClient(
                ImageLabelerOptions.Builder().setConfidenceThreshold(0.4f).build(),
            )
        }
    }

    private suspend fun <T> com.google.android.gms.tasks.Task<T>.await(): T {
        return suspendCancellableCoroutine { continuation ->
            addOnSuccessListener { result -> continuation.resume(result) }
            addOnFailureListener { error -> continuation.resumeWithException(error) }
        }
    }
}
