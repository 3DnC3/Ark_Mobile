package com.example.arkmobile

/**
 * One window grade for the red filter, the screen dim, and the contrast modes.
 *
 * The red row uses only the red-filter level. The screen dim is a separate
 * scale. Neither one writes the other preference.
 */
object DisplayGrade {

    /** Rec. 601 luma weights. The red filter keeps green and blue at zero. */
    const val RED_LUMA_R = 0.299f
    const val RED_LUMA_G = 0.587f
    const val RED_LUMA_B = 0.114f

    /**
     * Contrast stretch for the red filter, scaled by the user's red level.
     * Near-black stays near zero. Brighter text is lifted. This is not a
     * flat boost of every red value.
     */
    const val RED_CONTRAST_GAIN = 2.86f
    const val RED_CRUSH_PER_LEVEL = 46f

    fun matrix(
        redActive: Boolean,
        redLevel: Float,
        dim: Float?,
        contrast: Float,
    ): FloatArray? {
        val contrastMatrix = if (kotlin.math.abs(contrast - 1f) < 0.001f) null else contrastMatrix(contrast)
        val dimMatrix = dim?.let { scaleMatrix(it) }
        val redMatrix = if (redActive) redMatrix(redLevel) else null
        return combine(contrastMatrix, dimMatrix, redMatrix)
    }

    fun contrastAmount(outdoor: Boolean, highContrast: Boolean): Float {
        return when {
            outdoor && highContrast -> 1.48f
            highContrast -> 1.35f
            outdoor -> 1.18f
            else -> 1f
        }
    }

    /** Null when the screen should stay at the Android brightness, with no extra dim. */
    fun dimFactor(automaticBrightness: Boolean, level: Float): Float? {
        if (automaticBrightness) return null
        val clamped = level.coerceIn(RedFilter.MIN_BRIGHTNESS, RedFilter.MAX_BRIGHTNESS)
        if (clamped >= 0.999f) return null
        return clamped
    }

    private fun redMatrix(brightness: Float): FloatArray {
        val level = brightness.coerceIn(RedFilter.MIN_BRIGHTNESS, RedFilter.MAX_BRIGHTNESS)
        val gain = RED_CONTRAST_GAIN * level
        val crush = -RED_CRUSH_PER_LEVEL * level
        return floatArrayOf(
            RED_LUMA_R * gain, RED_LUMA_G * gain, RED_LUMA_B * gain, 0f, crush,
            0f, 0f, 0f, 0f, 0f,
            0f, 0f, 0f, 0f, 0f,
            0f, 0f, 0f, 1f, 0f,
        )
    }

    private fun scaleMatrix(scale: Float): FloatArray {
        return floatArrayOf(
            scale, 0f, 0f, 0f, 0f,
            0f, scale, 0f, 0f, 0f,
            0f, 0f, scale, 0f, 0f,
            0f, 0f, 0f, 1f, 0f,
        )
    }

    private fun contrastMatrix(amount: Float): FloatArray {
        val shift = 128f * (1f - amount)
        return floatArrayOf(
            amount, 0f, 0f, 0f, shift,
            0f, amount, 0f, 0f, shift,
            0f, 0f, amount, 0f, shift,
            0f, 0f, 0f, 1f, 0f,
        )
    }

    /** Applies [first], then [later]. A null entry is skipped. */
    private fun combine(vararg parts: FloatArray?): FloatArray? {
        var acc: FloatArray? = null
        for (part in parts) {
            if (part == null) continue
            acc = if (acc == null) part else concat(acc, part)
        }
        return acc
    }

    private fun concat(first: FloatArray, second: FloatArray): FloatArray {
        val out = FloatArray(20)
        for (row in 0..3) {
            for (col in 0..4) {
                var sum = if (col == 4) second[row * 5 + 4] else 0f
                for (channel in 0..3) {
                    sum += second[row * 5 + channel] * first[channel * 5 + col]
                }
                out[row * 5 + col] = sum
            }
        }
        return out
    }
}
