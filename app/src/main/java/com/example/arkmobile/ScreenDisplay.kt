package com.example.arkmobile

import android.view.Window
import java.time.ZoneId

/**
 * Applies the Display & Visibility grade to one window.
 *
 * Screen brightness and red-filter brightness stay independent. The window
 * backlight is left to Android. A manual dim is drawn inside ARK only.
 */
object ScreenDisplay {

    const val DEFAULT_LEVEL = 1f

    fun apply(window: Window, settings: SettingsManager, redFilterActive: Boolean, barColorWhenOff: Int) {
        val fix = runCatching { DisplayLocation.lastFix(window.context) }.getOrNull()
        val decision = DisplaySchedule.decide(
            mode = settings.displayThemeMode,
            screen = settings.screenBrightness,
            dayLevel = settings.dayBrightness,
            nightLevel = settings.nightBrightness,
            manualHold = settings.brightnessManualHold,
            dayStart = settings.dayStartMinutes,
            nightStart = settings.nightStartMinutes,
            storedPeriod = settings.appliedDisplayPeriod,
            periodChangedAt = settings.displayPeriodChangedAt,
            latitude = fix?.latitude,
            longitude = fix?.longitude,
            epochMillis = System.currentTimeMillis(),
            zone = ZoneId.systemDefault(),
            honorDelay = true,
        )
        val matrix = DisplayGrade.matrix(
            redActive = redFilterActive,
            redLevel = settings.redFilterBrightness,
            dim = DisplayGrade.dimFactor(settings.automaticBrightness, decision.effectiveScreen),
            contrast = DisplayGrade.contrastAmount(settings.outdoorVisibility, settings.highContrast),
        )
        RedFilter.apply(window, redFilterActive, matrix, barColorWhenOff)
    }
}
