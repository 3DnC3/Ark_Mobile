package com.example.arkmobile

import android.view.Window

/**
 * Applies the Display settings: red filter and screen brightness.
 *
 * The red-filter slider is used while the filter is on. Otherwise the regular slider is used.
 */
object ScreenDisplay {

    const val DEFAULT_LEVEL = 1f

    fun apply(window: Window, settings: SettingsManager, redFilterActive: Boolean, barColorWhenOff: Int) {
        RedFilter.apply(
            window,
            redFilterActive,
            settings.windowBrightness(redFilterActive),
            barColorWhenOff,
        )
    }
}
