package com.example.arkmobile

import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.view.View
import android.view.Window
import android.view.WindowManager

/**
 * Grades the window to a deep spectral red inside 630–650 nm, or dims it.
 *
 * 645 nm is pure red on a display: green and blue stay zero, so the brightness
 * slider does not shift the hue. The grade is drawn into the window. Forcing
 * the panel backlight does not move on some devices, and a value of 1 pins the
 * panel at full output.
 */
object RedFilter {

    const val MIN_BRIGHTNESS = 0.02f
    const val MAX_BRIGHTNESS = 1f
    const val DEFAULT_BRIGHTNESS = 0.20f

    /** System bars while the filter is on. Matches the graded near-black field. */
    private const val BAR_COLOR = 0xFF0A0202.toInt()

    fun apply(window: Window, active: Boolean, brightness: Float, barColorWhenOff: Int) {
        val decor = window.decorView
        val level = brightness.coerceIn(MIN_BRIGHTNESS, MAX_BRIGHTNESS)
        val grade = when {
            active -> redPaint(level)
            level < 0.999f -> dimPaint(level)
            else -> null
        }
        if (grade == null) {
            if (decor.layerType != View.LAYER_TYPE_NONE) {
                decor.setLayerType(View.LAYER_TYPE_NONE, null)
            }
        } else if (decor.layerType != View.LAYER_TYPE_HARDWARE) {
            decor.setLayerType(View.LAYER_TYPE_HARDWARE, grade)
        } else {
            decor.setLayerPaint(grade)
        }

        val bar = if (active) BAR_COLOR else barColorWhenOff
        @Suppress("DEPRECATION")
        window.statusBarColor = bar
        @Suppress("DEPRECATION")
        window.navigationBarColor = bar

        val params = window.attributes
        params.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        window.attributes = params
    }

    /** Pure red at 645 nm, scaled by [brightness]. The offset crush scales with it. */
    private fun redPaint(brightness: Float): Paint {
        val gain = 1.08f * brightness
        val crush = -16f * brightness
        return paintOf(
            floatArrayOf(
                0.299f * gain, 0.587f * gain, 0.114f * gain, 0f, crush,
                0f, 0f, 0f, 0f, 0f,
                0f, 0f, 0f, 0f, 0f,
                0f, 0f, 0f, 1f, 0f,
            ),
        )
    }

    /** Neutral dim. Brightness 1 is left unfiltered by the caller. */
    private fun dimPaint(brightness: Float): Paint {
        return paintOf(
            floatArrayOf(
                brightness, 0f, 0f, 0f, 0f,
                0f, brightness, 0f, 0f, 0f,
                0f, 0f, brightness, 0f, 0f,
                0f, 0f, 0f, 1f, 0f,
            ),
        )
    }

    private fun paintOf(values: FloatArray): Paint {
        return Paint().apply {
            colorFilter = ColorMatrixColorFilter(ColorMatrix(values))
        }
    }
}
