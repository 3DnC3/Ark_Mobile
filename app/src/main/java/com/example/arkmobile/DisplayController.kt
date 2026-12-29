package com.example.arkmobile

import android.app.Activity
import android.content.Context
import android.view.Window
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import java.time.ZoneId

/**
 * Applies the saved day and night choice. The same night mode is not set again,
 * so a resume does not recreate the screen.
 */
object DisplayController {

    fun applyNightMode(context: Context) {
        apply(context, window = null, userEdited = false)
    }

    fun apply(activity: Activity, userEdited: Boolean = false) {
        apply(activity, activity.window, userEdited)
    }

    private fun apply(context: Context, window: Window?, userEdited: Boolean) {
        val settings = SettingsManager(context)
        val fix = runCatching { DisplayLocation.lastFix(context) }.getOrNull()
        val now = System.currentTimeMillis()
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
            epochMillis = now,
            zone = ZoneId.systemDefault(),
            honorDelay = !userEdited,
        )
        if (decision.commit && decision.period != null) {
            settings.noteDisplayPeriod(decision.period.name, now, decision.clearHold)
        }
        val mode = when (decision.night) {
            DisplaySchedule.NightAction.LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
            DisplaySchedule.NightAction.DARK -> AppCompatDelegate.MODE_NIGHT_YES
            DisplaySchedule.NightAction.SYSTEM -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
        }
        if (AppCompatDelegate.getDefaultNightMode() != mode) {
            AppCompatDelegate.setDefaultNightMode(mode)
        }
        if (window != null) {
            ScreenDisplay.apply(
                window,
                settings,
                settings.isRedFilterActive,
                ContextCompat.getColor(context, R.color.bg_dark),
            )
        }
    }
}
