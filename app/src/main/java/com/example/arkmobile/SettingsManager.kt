package com.example.arkmobile

import android.content.Context
import android.content.SharedPreferences

/**
 * Persists user settings for Ark Mobile across app sessions.
 */
class SettingsManager(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences("ark_mobile_prefs", Context.MODE_PRIVATE)

    var isRedFilterActive: Boolean
        get() = prefs.getBoolean(KEY_RED_FILTER, false)
        set(value) = prefs.edit().putBoolean(KEY_RED_FILTER, value).apply()

    /** Window brightness while the red filter is on, from 0.02 to 1. */
    var redFilterBrightness: Float
        get() = prefs.getFloat(KEY_RED_FILTER_BRIGHTNESS, RedFilter.DEFAULT_BRIGHTNESS)
            .coerceIn(RedFilter.MIN_BRIGHTNESS, RedFilter.MAX_BRIGHTNESS)
        set(value) = prefs.edit()
            .putFloat(
                KEY_RED_FILTER_BRIGHTNESS,
                value.coerceIn(RedFilter.MIN_BRIGHTNESS, RedFilter.MAX_BRIGHTNESS),
            )
            .apply()

    var isHardwareAccelEnabled: Boolean
        get() = prefs.getBoolean(KEY_HARDWARE_ACCEL, true)
        set(value) = prefs.edit().putBoolean(KEY_HARDWARE_ACCEL, value).apply()

    var isLowPowerModeEnabled: Boolean
        get() = prefs.getBoolean(KEY_LOW_POWER_MODE, false)
        set(value) = prefs.edit().putBoolean(KEY_LOW_POWER_MODE, value).apply()

    var isAutoIndexEnabled: Boolean
        get() = prefs.getBoolean(KEY_AUTO_INDEX, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_INDEX, value).apply()

    var isStrictOfflineModeEnabled: Boolean
        get() = prefs.getBoolean(KEY_OFFLINE_MODE, true)
        set(value) = prefs.edit().putBoolean(KEY_OFFLINE_MODE, value).apply()

    /** Window brightness while the red filter is off. */
    var screenBrightness: Float
        get() = storedLevel(KEY_SCREEN_BRIGHTNESS, ScreenDisplay.DEFAULT_LEVEL)
        set(value) = storeLevel(KEY_SCREEN_BRIGHTNESS, value)

    fun windowBrightness(redFilterActive: Boolean): Float {
        return if (redFilterActive) redFilterBrightness else screenBrightness
    }

    private fun storedLevel(key: String, default: Float): Float {
        return prefs.getFloat(key, default).coerceIn(RedFilter.MIN_BRIGHTNESS, RedFilter.MAX_BRIGHTNESS)
    }

    private fun storeLevel(key: String, value: Float) {
        prefs.edit()
            .putFloat(key, value.coerceIn(RedFilter.MIN_BRIGHTNESS, RedFilter.MAX_BRIGHTNESS))
            .apply()
    }

    var githubUrl: String
        get() = prefs.getString(KEY_GITHUB_URL, AppConstants.GITHUB_REPOSITORY_DATABASE_URL)
            ?: AppConstants.GITHUB_REPOSITORY_DATABASE_URL
        set(value) = prefs.edit().putString(KEY_GITHUB_URL, value).apply()

    companion object {
        private const val KEY_RED_FILTER = "key_red_filter"
        private const val KEY_RED_FILTER_BRIGHTNESS = "key_red_filter_brightness"
        private const val KEY_HARDWARE_ACCEL = "key_hardware_accel"
        private const val KEY_LOW_POWER_MODE = "key_low_power_mode"
        private const val KEY_AUTO_INDEX = "key_auto_index"
        private const val KEY_OFFLINE_MODE = "key_offline_mode"
        private const val KEY_SCREEN_BRIGHTNESS = "key_screen_brightness"
        private const val KEY_GITHUB_URL = "key_github_url"
    }
}
