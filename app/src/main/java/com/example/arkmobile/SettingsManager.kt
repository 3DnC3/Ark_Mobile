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

    var isHighContrastTextEnabled: Boolean
        get() = prefs.getBoolean(KEY_HIGH_CONTRAST, false)
        set(value) = prefs.edit().putBoolean(KEY_HIGH_CONTRAST, value).apply()

    var githubUrl: String
        get() = prefs.getString(KEY_GITHUB_URL, AppConstants.GITHUB_REPOSITORY_DATABASE_URL)
            ?: AppConstants.GITHUB_REPOSITORY_DATABASE_URL
        set(value) = prefs.edit().putString(KEY_GITHUB_URL, value).apply()

    companion object {
        private const val KEY_RED_FILTER = "key_red_filter"
        private const val KEY_HARDWARE_ACCEL = "key_hardware_accel"
        private const val KEY_LOW_POWER_MODE = "key_low_power_mode"
        private const val KEY_AUTO_INDEX = "key_auto_index"
        private const val KEY_OFFLINE_MODE = "key_offline_mode"
        private const val KEY_HIGH_CONTRAST = "key_high_contrast"
        private const val KEY_GITHUB_URL = "key_github_url"
    }
}
