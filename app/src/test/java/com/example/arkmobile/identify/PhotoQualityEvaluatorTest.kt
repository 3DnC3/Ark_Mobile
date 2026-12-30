package com.example.arkmobile.identify

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoQualityEvaluatorTest {

    private fun checkerboard(width: Int, height: Int, low: Float = 50f, high: Float = 200f): FloatArray =
        FloatArray(width * height) { idx ->
            val x = idx % width
            val y = idx / width
            if (((x / 2) + (y / 2)) % 2 == 0) low else high
        }

    private fun uniform(value: Float): FloatArray =
        FloatArray(64 * 64) { value }

    @Test
    fun sharpWellLitPhotoPassesWithNoWarnings() {
        val report = ImageQualityMath.analyze(checkerboard(64, 64), 64, 64, PlantViewType.LEAVES)
        assertTrue(report.isUsable)
        assertFalse(report.needsRetake)
        assertTrue(report.issues.isEmpty())
        assertNull(report.guidance)
        assertTrue(report.overallScore > 0.6)
    }

    @Test
    fun blurryLeafPhotoGivesSpecificLeafGuidance() {
        // Gentle gradient has high contrast stdDev (> 24) but near-zero Laplacian variance.
        val w = 64
        val h = 64
        val smooth = FloatArray(w * h) { idx ->
            val x = idx % w
            60f + (x.toFloat() / w) * 140f
        }
        val report = ImageQualityMath.analyze(smooth, w, h, PlantViewType.LEAVES)
        assertTrue(QualityIssue.BLURRY in report.issues)
        assertTrue(report.guidance!!.contains("leaf photograph is too blurry", ignoreCase = true))
        assertTrue(report.guidance.contains("leaf edges", ignoreCase = true))
    }

    @Test
    fun darkPhotoFlagsTooDarkWithoutFalseBlur() {
        val report = ImageQualityMath.analyze(uniform(10f), 64, 64, PlantViewType.FLOWERS)
        assertTrue(QualityIssue.TOO_DARK in report.issues)
        assertFalse(QualityIssue.BLURRY in report.issues)
        assertTrue(report.guidance!!.contains("too dark", ignoreCase = true))
    }

    @Test
    fun overexposedPhotoFlagsOverexposed() {
        val report = ImageQualityMath.analyze(uniform(248f), 64, 64, PlantViewType.FRUIT_SEEDS)
        assertTrue(QualityIssue.OVEREXPOSED in report.issues)
        assertTrue(report.guidance!!.contains("overexposed", ignoreCase = true))
    }

    @Test
    fun flatMidGrayPhotoFlagsLowContrast() {
        val report = ImageQualityMath.analyze(uniform(128f), 64, 64, PlantViewType.STEM_BARK)
        assertTrue(QualityIssue.LOW_CONTRAST in report.issues)
        assertTrue(report.guidance!!.contains("low contrast", ignoreCase = true))
    }

    @Test
    fun unreadableBufferIsFlaggedUnusable() {
        val report = ImageQualityMath.analyze(FloatArray(0), 0, 0, PlantViewType.WHOLE_PLANT)
        assertEquals(listOf(QualityIssue.UNREADABLE), report.issues)
        assertFalse(report.isUsable)
    }

    @Test
    fun busyBorderWithSoftCenterFlagsTooFarForCloseUpViews() {
        val w = 64
        val h = 64
        val pixels = FloatArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            // Leave a 2px transition ring outside the center box so no synthetic step
            // edge sits directly on the center boundary.
            val inSoftRegion = x in (w / 4 - 2) until (w - w / 4 + 2) &&
                y in (h / 4 - 2) until (h - h / 4 + 2)
            if (inSoftRegion) {
                // Amplitude 2 => Laplacian ±8 => variance 64.0 (sharp enough to not be BLURRY,
                // softer than the busy border so TOO_FAR triggers for close-up views).
                if ((x + y) % 2 == 0) 124f else 126f
            } else {
                if ((x + y) % 2 == 0) 30f else 220f
            }
        }
        val leafReport = ImageQualityMath.analyze(pixels, w, h, PlantViewType.LEAVES)
        assertTrue("Expected TOO_FAR for $leafReport", QualityIssue.TOO_FAR in leafReport.issues)

        // Whole plant allows wide framing so it should not warn TOO_FAR.
        val wholeReport = ImageQualityMath.analyze(pixels, w, h, PlantViewType.WHOLE_PLANT)
        assertFalse(QualityIssue.TOO_FAR in wholeReport.issues)
    }
}
