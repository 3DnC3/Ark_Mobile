package com.example.arkmobile

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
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
        set(value) = prefs.edit { putBoolean(KEY_RED_FILTER, value) }

    /** Window brightness while the red filter is on, from 0.02 to 1. */
    var redFilterBrightness: Float
        get() = prefs.getFloat(KEY_RED_FILTER_BRIGHTNESS, RedFilter.DEFAULT_BRIGHTNESS)
            .coerceIn(RedFilter.MIN_BRIGHTNESS, RedFilter.MAX_BRIGHTNESS)
        set(value) = prefs.edit {
            putFloat(
                KEY_RED_FILTER_BRIGHTNESS,
                value.coerceIn(RedFilter.MIN_BRIGHTNESS, RedFilter.MAX_BRIGHTNESS),
            )
        }

    /**
     * Empty keeps imports in the documents and maps folders.
     * [LibraryPaths.AUTO_CATEGORY] files them from analyzed content.
     * Otherwise a library category id.
     */
    var importCategoryId: String
        get() {
            val stored = prefs.getString(KEY_IMPORT_CATEGORY, LibraryPaths.AUTO_CATEGORY).orEmpty()
            return stored.takeIf {
                it == LibraryPaths.AUTO_CATEGORY || it.isEmpty() || it in LibraryPaths.categories
            }.orEmpty()
        }
        set(value) = prefs.edit { putString(KEY_IMPORT_CATEGORY, value) }

    var importAskCategory: Boolean
        get() = prefs.getBoolean(KEY_IMPORT_ASK_CATEGORY, false)
        set(value) = prefs.edit { putBoolean(KEY_IMPORT_ASK_CATEGORY, value) }

    var importSkipDuplicates: Boolean
        get() = prefs.getBoolean(KEY_IMPORT_SKIP_DUPLICATES, false)
        set(value) = prefs.edit { putBoolean(KEY_IMPORT_SKIP_DUPLICATES, value) }

    var importOpenSingle: Boolean
        get() = prefs.getBoolean(KEY_IMPORT_OPEN_SINGLE, false)
        set(value) = prefs.edit { putBoolean(KEY_IMPORT_OPEN_SINGLE, value) }

    /** Empty shows every downloaded file. Otherwise a shared library filter id. */
    var libraryListFilter: String
        get() {
            val stored = prefs.getString(KEY_LIBRARY_FILTER, "").orEmpty()
            return stored.takeIf { it in LibraryFileQuery.filterChoices() }.orEmpty()
        }
        set(value) = prefs.edit { putString(KEY_LIBRARY_FILTER, value) }

    var libraryListSort: LibraryFileQuery.Sort
        get() {
            val stored = prefs.getString(KEY_LIBRARY_SORT, LibraryFileQuery.Sort.NAME_ASC.name)
            return runCatching { LibraryFileQuery.Sort.valueOf(stored.orEmpty()) }
                .getOrDefault(LibraryFileQuery.Sort.NAME_ASC)
        }
        set(value) = prefs.edit { putString(KEY_LIBRARY_SORT, value.name) }

    var storageBrowserKind: StorageBrowser.Kind
        get() {
            val stored = prefs.getString(KEY_STORAGE_KIND, StorageBrowser.Kind.ALL.name)
            return runCatching { StorageBrowser.Kind.valueOf(stored.orEmpty()) }
                .getOrDefault(StorageBrowser.Kind.ALL)
        }
        set(value) = prefs.edit { putString(KEY_STORAGE_KIND, value.name) }

    var storageBrowserSort: StorageBrowser.Sort
        get() {
            val stored = prefs.getString(KEY_STORAGE_SORT, StorageBrowser.Sort.NAME_ASC.name)
            return runCatching { StorageBrowser.Sort.valueOf(stored.orEmpty()) }
                .getOrDefault(StorageBrowser.Sort.NAME_ASC)
        }
        set(value) = prefs.edit { putString(KEY_STORAGE_SORT, value.name) }

    /** Window brightness while the red filter is off. */
    var screenBrightness: Float
        get() = prefs.getFloat(KEY_SCREEN_BRIGHTNESS, ScreenDisplay.DEFAULT_LEVEL)
            .coerceIn(RedFilter.MIN_BRIGHTNESS, RedFilter.MAX_BRIGHTNESS)
        set(value) = prefs.edit {
            putFloat(KEY_SCREEN_BRIGHTNESS, value.coerceIn(RedFilter.MIN_BRIGHTNESS, RedFilter.MAX_BRIGHTNESS))
        }

    var selectedAiModelFilename: String
        get() = prefs.getString(KEY_SELECTED_AI_MODEL, "").orEmpty()
        set(value) = prefs.edit { putString(KEY_SELECTED_AI_MODEL, value) }

    /** True after Identify has been opened once. The next open starts on the camera. */
    var identifyToolOpened: Boolean
        get() = prefs.getBoolean(KEY_IDENTIFY_TOOL_OPENED, false)
        set(value) = prefs.edit { putBoolean(KEY_IDENTIFY_TOOL_OPENED, value) }

    /**
     * [LibraryVolume.PRIMARY_ID] keeps new library and model files on the phone.
     * Any other value is a removable volume id. Missing volumes fall back to the phone.
     */
    var libraryVolumeId: String
        get() = prefs.getString(KEY_LIBRARY_VOLUME, LibraryVolume.PRIMARY_ID)
            ?.takeIf { it.isNotBlank() }
            ?: LibraryVolume.PRIMARY_ID
        set(value) = prefs.edit {
            putString(KEY_LIBRARY_VOLUME, value.ifBlank { LibraryVolume.PRIMARY_ID })
        }

    fun windowBrightness(redFilterActive: Boolean): Float {
        return if (redFilterActive) redFilterBrightness else screenBrightness
    }

    companion object {
        private const val KEY_RED_FILTER = "key_red_filter"
        private const val KEY_RED_FILTER_BRIGHTNESS = "key_red_filter_brightness"
        private const val KEY_IMPORT_CATEGORY = "key_import_category"
        private const val KEY_IMPORT_ASK_CATEGORY = "key_import_ask_category"
        private const val KEY_IMPORT_SKIP_DUPLICATES = "key_import_skip_duplicates"
        private const val KEY_IMPORT_OPEN_SINGLE = "key_import_open_single"
        private const val KEY_LIBRARY_FILTER = "key_library_filter"
        private const val KEY_LIBRARY_SORT = "key_library_sort"
        private const val KEY_STORAGE_KIND = "key_storage_kind"
        private const val KEY_STORAGE_SORT = "key_storage_sort"
        private const val KEY_SCREEN_BRIGHTNESS = "key_screen_brightness"
        private const val KEY_SELECTED_AI_MODEL = "key_selected_ai_model"
        private const val KEY_IDENTIFY_TOOL_OPENED = "key_identify_tool_opened"
        private const val KEY_LIBRARY_VOLUME = "key_library_volume"
    }
}
