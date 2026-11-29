package com.example.arkmobile

import android.content.Context
import android.content.SharedPreferences
import com.example.arkmobile.library.LibraryFileQuery
import com.example.arkmobile.library.LibraryPaths
import com.example.arkmobile.storage.StorageBrowser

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

    /** Empty keeps imports in the documents and maps folders. Otherwise a library category id. */
    var importCategoryId: String
        get() {
            val stored = prefs.getString(KEY_IMPORT_CATEGORY, "").orEmpty()
            return stored.takeIf { it.isEmpty() || it in LibraryPaths.categories }.orEmpty()
        }
        set(value) = prefs.edit().putString(KEY_IMPORT_CATEGORY, value).apply()

    var importAskCategory: Boolean
        get() = prefs.getBoolean(KEY_IMPORT_ASK_CATEGORY, false)
        set(value) = prefs.edit().putBoolean(KEY_IMPORT_ASK_CATEGORY, value).apply()

    var importSkipDuplicates: Boolean
        get() = prefs.getBoolean(KEY_IMPORT_SKIP_DUPLICATES, false)
        set(value) = prefs.edit().putBoolean(KEY_IMPORT_SKIP_DUPLICATES, value).apply()

    var importOpenSingle: Boolean
        get() = prefs.getBoolean(KEY_IMPORT_OPEN_SINGLE, false)
        set(value) = prefs.edit().putBoolean(KEY_IMPORT_OPEN_SINGLE, value).apply()

    /** Empty shows every downloaded file. Otherwise a branch filter or a category folder id. */
    var libraryListFilter: String
        get() {
            val stored = prefs.getString(KEY_LIBRARY_FILTER, "").orEmpty()
            val known = stored.isEmpty() ||
                stored == LibraryFileQuery.FILTER_DOCUMENTS ||
                stored == LibraryFileQuery.FILTER_ZIM ||
                stored == LibraryFileQuery.FILTER_MAPS ||
                stored in LibraryPaths.categoryLabels.map { it.first }
            return if (known) stored else ""
        }
        set(value) = prefs.edit().putString(KEY_LIBRARY_FILTER, value).apply()

    var libraryListSort: LibraryFileQuery.Sort
        get() {
            val stored = prefs.getString(KEY_LIBRARY_SORT, LibraryFileQuery.Sort.NAME_ASC.name)
            return runCatching { LibraryFileQuery.Sort.valueOf(stored.orEmpty()) }
                .getOrDefault(LibraryFileQuery.Sort.NAME_ASC)
        }
        set(value) = prefs.edit().putString(KEY_LIBRARY_SORT, value.name).apply()

    var storageBrowserKind: StorageBrowser.Kind
        get() {
            val stored = prefs.getString(KEY_STORAGE_KIND, StorageBrowser.Kind.ALL.name)
            return runCatching { StorageBrowser.Kind.valueOf(stored.orEmpty()) }
                .getOrDefault(StorageBrowser.Kind.ALL)
        }
        set(value) = prefs.edit().putString(KEY_STORAGE_KIND, value.name).apply()

    var storageBrowserSort: StorageBrowser.Sort
        get() {
            val stored = prefs.getString(KEY_STORAGE_SORT, StorageBrowser.Sort.NAME_ASC.name)
            return runCatching { StorageBrowser.Sort.valueOf(stored.orEmpty()) }
                .getOrDefault(StorageBrowser.Sort.NAME_ASC)
        }
        set(value) = prefs.edit().putString(KEY_STORAGE_SORT, value.name).apply()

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
        private const val KEY_IMPORT_CATEGORY = "key_import_category"
        private const val KEY_IMPORT_ASK_CATEGORY = "key_import_ask_category"
        private const val KEY_IMPORT_SKIP_DUPLICATES = "key_import_skip_duplicates"
        private const val KEY_IMPORT_OPEN_SINGLE = "key_import_open_single"
        private const val KEY_LIBRARY_FILTER = "key_library_filter"
        private const val KEY_LIBRARY_SORT = "key_library_sort"
        private const val KEY_STORAGE_KIND = "key_storage_kind"
        private const val KEY_STORAGE_SORT = "key_storage_sort"
        private const val KEY_SCREEN_BRIGHTNESS = "key_screen_brightness"
        private const val KEY_GITHUB_URL = "key_github_url"
    }
}
