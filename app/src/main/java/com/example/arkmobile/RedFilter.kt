package com.example.arkmobile

import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.view.View
import android.view.Window
import android.view.WindowManager

/**
 * Draws a prepared grade on the window.
 *
 * The red filter stays pure red: green and blue stay zero. The panel backlight
 * is left to Android, because forcing it does not move on some devices and a
 * value of 1 pins the panel at full output.
 */
object RedFilter {

    const val MIN_BRIGHTNESS = 0.02f
    const val MAX_BRIGHTNESS = 1f
    const val DEFAULT_BRIGHTNESS = 0.20f

    /** System bars while the filter is on. Matches the graded near-black field. */
    private const val BAR_COLOR = 0xFF0A0202.toInt()

    fun apply(window: Window, active: Boolean, matrix: FloatArray?, barColorWhenOff: Int) {
        val decor = window.decorView
        val grade = matrix?.let { paintOf(it) }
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

    private fun paintOf(values: FloatArray): Paint {
        return Paint().apply {
            colorFilter = ColorMatrixColorFilter(ColorMatrix(values))
        }
    }
}
