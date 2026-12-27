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

    /**
     * User consent for the shared vision companion. False hides the camera and
     * the image button. It does not delete the downloaded file.
     */
    var visionEnabled: Boolean
        get() = prefs.getBoolean(KEY_VISION_ENABLED, false)
        set(value) = prefs.edit { putBoolean(KEY_VISION_ENABLED, value) }

    /** False unloads the chat model when the user leaves ARK Chat. */
    var keepAiModelLoaded: Boolean
        get() = prefs.getBoolean(KEY_KEEP_AI_MODEL_LOADED, false)
        set(value) = prefs.edit { putBoolean(KEY_KEEP_AI_MODEL_LOADED, value) }

    /** How ARK Chat combines model answers with the local library search. */
    var aiLibrarySearchMode: AiLibrarySearchMode
        get() {
            val stored = prefs.getString(KEY_AI_LIBRARY_SEARCH_MODE, null)
            return AiLibrarySearchMode.entries.firstOrNull { it.name == stored }
                ?: AiLibrarySearchMode.MODEL_AND_LIBRARY
        }
        set(value) = prefs.edit { putString(KEY_AI_LIBRARY_SEARCH_MODE, value.name) }

    /** Append source quotes and the tappable Sources line under answers. */
    var aiShowSourceCitations: Boolean
        get() = prefs.getBoolean(KEY_AI_SHOW_SOURCE_CITATIONS, true)
        set(value) = prefs.edit { putBoolean(KEY_AI_SHOW_SOURCE_CITATIONS, value) }

    var aiAnswerLength: AiAnswerLength
        get() {
            val stored = prefs.getString(KEY_AI_ANSWER_LENGTH, null)
            return AiAnswerLength.entries.firstOrNull { it.name == stored }
                ?: AiAnswerLength.BALANCED
        }
        set(value) = prefs.edit { putString(KEY_AI_ANSWER_LENGTH, value.name) }

    var aiAnswerStyle: AiAnswerStyle
        get() {
            val stored = prefs.getString(KEY_AI_ANSWER_STYLE, null)
            return AiAnswerStyle.entries.firstOrNull { it.name == stored }
                ?: AiAnswerStyle.STRICT
        }
        set(value) = prefs.edit { putString(KEY_AI_ANSWER_STYLE, value.name) }

    /** Add a stronger medical and first-aid caution to model answers. */
    var aiSafetyCaution: Boolean
        get() = prefs.getBoolean(KEY_AI_SAFETY_CAUTION, true)
        set(value) = prefs.edit { putBoolean(KEY_AI_SAFETY_CAUTION, value) }

    /** Persist ARK Chat and Identify chat history between sessions. */
    var saveChatHistory: Boolean
        get() = prefs.getBoolean(KEY_SAVE_CHAT_HISTORY, true)
        set(value) = prefs.edit { putBoolean(KEY_SAVE_CHAT_HISTORY, value) }

    /** True after the user accepts or skips the first vision download offer. */
    var visionOfferAnswered: Boolean
        get() = prefs.getBoolean(KEY_VISION_OFFER_ANSWERED, false)
        set(value) = prefs.edit { putBoolean(KEY_VISION_OFFER_ANSWERED, value) }

    /**
     * The first primary download finished away from AI Chat (Identify).
     * Chat shows the offer once, then clears this flag.
     */
    var visionOfferPending: Boolean
        get() = prefs.getBoolean(KEY_VISION_OFFER_PENDING, false)
        set(value) = prefs.edit { putBoolean(KEY_VISION_OFFER_PENDING, value) }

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
        private const val KEY_VISION_ENABLED = "key_vision_enabled"
        private const val KEY_KEEP_AI_MODEL_LOADED = "key_keep_ai_model_loaded"
        private const val KEY_AI_LIBRARY_SEARCH_MODE = "key_ai_library_search_mode"
        private const val KEY_AI_SHOW_SOURCE_CITATIONS = "key_ai_show_source_citations"
        private const val KEY_AI_ANSWER_LENGTH = "key_ai_answer_length"
        private const val KEY_AI_ANSWER_STYLE = "key_ai_answer_style"
        private const val KEY_AI_SAFETY_CAUTION = "key_ai_safety_caution"
        private const val KEY_SAVE_CHAT_HISTORY = "key_save_chat_history"
        private const val KEY_VISION_OFFER_ANSWERED = "key_vision_offer_answered"
        private const val KEY_VISION_OFFER_PENDING = "key_vision_offer_pending"
        private const val KEY_IDENTIFY_TOOL_OPENED = "key_identify_tool_opened"
        private const val KEY_LIBRARY_VOLUME = "key_library_volume"
    }
}
