package com.example.arkmobile.identify

import com.example.arkmobile.PhotoBitmaps
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.sqrt

/**
 * Pure image quality heuristics over a grayscale luminance buffer (0..255).
 * Kept free of Android types so blur/exposure/framing checks can be unit-tested.
 *
 * Heuristics are intentionally conservative: they warn the user when a photo
 * is likely too blurry, dark, overexposed, flat, or distant to reveal key
 * diagnostic features, while never rejecting an entire identification session.
 */
object ImageQualityMath {

    /** Below this Laplacian variance a photo is likely soft or motion-blurred. */
    const val BLUR_THRESHOLD = 45.0

    /** Mean brightness bounds (0..255). */
    const val DARK_MEAN_THRESHOLD = 52.0
    const val DARK_FRACTION_THRESHOLD = 0.55
    const val BRIGHT_MEAN_THRESHOLD = 212.0
    const val BRIGHT_FRACTION_THRESHOLD = 0.45

    /** Very low global standard deviation suggests haze, obstruction, or a blank frame. */
    const val LOW_CONTRAST_STD_THRESHOLD = 24.0

    /**
     * When the border is significantly busier/sharper than the center AND overall
     * edge density in the center is weak, the subject is often far away or small.
     */
    const val MIN_CENTER_EDGE_ENERGY = 28.0
    const val MAX_BORDER_TO_CENTER_RATIO = 0.65

    fun analyze(
        luma: FloatArray,
        width: Int,
        height: Int,
        viewType: PlantViewType,
    ): PhotoQualityReport {
        if (width < 12 || height < 12 || luma.size != width * height) {
            return PhotoQualityReport(
                viewType = viewType,
                issues = listOf(QualityIssue.UNREADABLE),
                blurScore = 0.0,
                meanBrightness = 0.0,
                darkFraction = 0.0,
                brightFraction = 0.0,
                contrastStdDev = 0.0,
                centerFocusRatio = 0.0,
                overallScore = 0.0,
                guidance = guidanceFor(viewType, listOf(QualityIssue.UNREADABLE)),
            )
        }

        // Global luminance & exposure statistics.
        var sum = 0.0
        var darkCount = 0
        var brightCount = 0
        for (value in luma) {
            sum += value
            if (value < 25f) darkCount++
            if (value > 240f) brightCount++
        }
        val total = luma.size.toDouble()
        val mean = sum / total
        var varianceSum = 0.0
        for (value in luma) {
            val d = value - mean
            varianceSum += d * d
        }
        val stdDev = sqrt(varianceSum / total)
        val darkFraction = darkCount / total
        val brightFraction = brightCount / total

        // Discrete 4-neighbor Laplacian variance split between center box and border.
        val cx0 = width / 4
        val cx1 = width - cx0
        val cy0 = height / 4
        val cy1 = height - cy0

        var centerSum = 0.0
        var centerSqSum = 0.0
        var centerCount = 0L
        var borderSum = 0.0
        var borderSqSum = 0.0
        var borderCount = 0L

        for (y in 1 until height - 1) {
            val row = y * width
            for (x in 1 until width - 1) {
                val idx = row + x
                val lap = (-4.0 * luma[idx]) +
                    luma[idx - 1] + luma[idx + 1] +
                    luma[idx - width] + luma[idx + width]
                if (x in cx0 until cx1 && y in cy0 until cy1) {
                    centerSum += lap
                    centerSqSum += lap * lap
                    centerCount++
                } else {
                    borderSum += lap
                    borderSqSum += lap * lap
                    borderCount++
                }
            }
        }

        val centerVar = if (centerCount > 0) {
            val m = centerSum / centerCount
            (centerSqSum / centerCount - m * m).coerceAtLeast(0.0)
        } else {
            0.0
        }
        val borderVar = if (borderCount > 0) {
            val m = borderSum / borderCount
            (borderSqSum / borderCount - m * m).coerceAtLeast(0.0)
        } else {
            0.0
        }
        val focusRatio = if (borderVar > 1.0) centerVar / borderVar else 1.0
        val issues = mutableListOf<QualityIssue>()

        if (mean < DARK_MEAN_THRESHOLD || darkFraction > DARK_FRACTION_THRESHOLD) {
            issues += QualityIssue.TOO_DARK
        }
        if (mean > BRIGHT_MEAN_THRESHOLD || brightFraction > BRIGHT_FRACTION_THRESHOLD) {
            issues += QualityIssue.OVEREXPOSED
        }
        if (stdDev < LOW_CONTRAST_STD_THRESHOLD &&
            QualityIssue.TOO_DARK !in issues &&
            QualityIssue.OVEREXPOSED !in issues
        ) {
            issues += QualityIssue.LOW_CONTRAST
        }
        // Only flag blur when lighting isn't completely collapsed (a pitch-black
        // frame has zero Laplacian variance because of darkness, not focus).
        val collapsedExposure = mean < 22.0 || mean > 245.0
        if (!collapsedExposure && centerVar < BLUR_THRESHOLD) {
            issues += QualityIssue.BLURRY
        }
        // Flag subject-too-far when the center lacks detail relative to background
        // (except Whole Plant where wide framing is expected).
        if (!collapsedExposure &&
            viewType != PlantViewType.WHOLE_PLANT &&
            QualityIssue.BLURRY !in issues &&
            focusRatio < MAX_BORDER_TO_CENTER_RATIO &&
            centerVar < (BLUR_THRESHOLD * 2.5)
        ) {
            issues += QualityIssue.TOO_FAR
        } else if (!collapsedExposure &&
            viewType != PlantViewType.WHOLE_PLANT &&
            QualityIssue.BLURRY !in issues &&
            centerVar < MIN_CENTER_EDGE_ENERGY
        ) {
            issues += QualityIssue.TOO_FAR
        }

        // Compute normalized quality score (0..1) for relative evidence weighting.
        val sharpnessScore = (centerVar / 180.0).coerceIn(0.0, 1.0)
        val exposureScore = when {
            mean in 75.0..185.0 -> 1.0
            mean < 75.0 -> ((mean - 15.0) / 60.0).coerceIn(0.05, 1.0)
            else -> ((250.0 - mean) / 65.0).coerceIn(0.05, 1.0)
        }
        val contrastScore = (stdDev / 55.0).coerceIn(0.05, 1.0)
        val framingPenalty = if (QualityIssue.TOO_FAR in issues) 0.72 else 1.0
        val overall = (0.45 * sharpnessScore + 0.30 * exposureScore + 0.25 * contrastScore) * framingPenalty

        val orderedIssues = issues.distinct()
        return PhotoQualityReport(
            viewType = viewType,
            issues = orderedIssues,
            blurScore = centerVar,
            meanBrightness = mean,
            darkFraction = darkFraction,
            brightFraction = brightFraction,
            contrastStdDev = stdDev,
            centerFocusRatio = focusRatio,
            overallScore = overall.coerceIn(0.05, 1.0),
            guidance = if (orderedIssues.isEmpty()) null else guidanceFor(viewType, orderedIssues),
        )
    }

    /** Produces clear, view-specific feedback so the user can fix just the weak photo. */
    fun guidanceFor(viewType: PlantViewType, issues: List<QualityIssue>): String {
        val part = when (viewType) {
            PlantViewType.WHOLE_PLANT -> "whole plant"
            PlantViewType.LEAVES -> "leaf"
            PlantViewType.FLOWERS -> "flower"
            PlantViewType.FRUIT_SEEDS -> "fruit or seed"
            PlantViewType.STEM_BARK -> "stem or bark"
        }
        val featureDetail = when (viewType) {
            PlantViewType.WHOLE_PLANT -> "the overall growth pattern"
            PlantViewType.LEAVES -> "the leaf edges and veins"
            PlantViewType.FLOWERS -> "the flower structure"
            PlantViewType.FRUIT_SEEDS -> "the fruit or seed shape"
            PlantViewType.STEM_BARK -> "the bark or stem texture"
        }
        val primary = issues.firstOrNull() ?: return ""
        return when (primary) {
            QualityIssue.UNREADABLE ->
                "Your $part photograph could not be read. Please retake it."
            QualityIssue.BLURRY ->
                "Your $part photograph is too blurry to identify $featureDetail. Please take another photograph closer and hold the camera steady."
            QualityIssue.TOO_DARK ->
                "Your $part photograph is too dark to see $featureDetail clearly. Please move into brighter, even light and retake it."
            QualityIssue.OVEREXPOSED ->
                "Your $part photograph is overexposed (washed out). Please shade the subject from direct glare and retake it."
            QualityIssue.TOO_FAR ->
                "Your $part subject appears too far away or occupies too little of the frame. Please move closer so $featureDetail fills more of the photo."
            QualityIssue.LOW_CONTRAST ->
                "Your $part photograph has low contrast or obscured details. Please separate the subject from the background and retake it."
        }
    }
}

/** Android entry point that decodes a downscaled upright bitmap and evaluates quality. */
object PhotoQualityEvaluator {

    private const val ANALYSIS_MAX_SIDE = 320

    suspend fun evaluate(photoPath: String, viewType: PlantViewType): PhotoQualityReport =
        withContext(Dispatchers.IO) {
            val bitmap = PhotoBitmaps.decodeUpright(photoPath, ANALYSIS_MAX_SIDE)
                ?: return@withContext ImageQualityMath.analyze(FloatArray(0), 0, 0, viewType)
            try {
                val w = bitmap.width
                val h = bitmap.height
                val pixels = IntArray(w * h)
                bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
                val luma = FloatArray(pixels.size) { i ->
                    val px = pixels[i]
                    val r = (px shr 16) and 0xFF
                    val g = (px shr 8) and 0xFF
                    val b = px and 0xFF
                    0.299f * r + 0.587f * g + 0.114f * b
                }
                ImageQualityMath.analyze(luma, w, h, viewType)
            } finally {
                bitmap.recycle()
            }
        }
}
