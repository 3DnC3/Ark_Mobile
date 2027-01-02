package com.example.arkmobile

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.example.arkmobile.ai.resource.PowerProfile
import com.example.arkmobile.ai.resource.PowerSettings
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

    /**
     * The user asked for Wireless Shutdown. This is not the verified radio state.
     * The screen recomputes OFF, PARTIALLY ACTIVE, or ACTIVE from the phone.
     */
    var wirelessShutdownRequested: Boolean
        get() = prefs.getBoolean(KEY_WIRELESS_SHUTDOWN, false)
        set(value) = prefs.edit { putBoolean(KEY_WIRELESS_SHUTDOWN, value) }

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

    /** Screen brightness inside ARK. Independent of [redFilterBrightness]. */
    var screenBrightness: Float
        get() = prefs.getFloat(KEY_SCREEN_BRIGHTNESS, ScreenDisplay.DEFAULT_LEVEL)
            .coerceIn(RedFilter.MIN_BRIGHTNESS, RedFilter.MAX_BRIGHTNESS)
        set(value) = prefs.edit {
            putFloat(KEY_SCREEN_BRIGHTNESS, value.coerceIn(RedFilter.MIN_BRIGHTNESS, RedFilter.MAX_BRIGHTNESS))
        }

    /** When true, ARK leaves the window brightness to Android and does not dim it. */
    var automaticBrightness: Boolean
        get() = prefs.getBoolean(KEY_DISPLAY_AUTO_BRIGHTNESS, false)
        set(value) = prefs.edit { putBoolean(KEY_DISPLAY_AUTO_BRIGHTNESS, value) }

    var dayBrightness: Float
        get() = level(KEY_DISPLAY_DAY_BRIGHTNESS, ScreenDisplay.DEFAULT_LEVEL)
        set(value) = prefs.edit { putFloat(KEY_DISPLAY_DAY_BRIGHTNESS, clampLevel(value)) }

    var nightBrightness: Float
        get() = level(KEY_DISPLAY_NIGHT_BRIGHTNESS, DisplaySchedule.DEFAULT_NIGHT_BRIGHTNESS)
        set(value) = prefs.edit { putFloat(KEY_DISPLAY_NIGHT_BRIGHTNESS, clampLevel(value)) }

    var displayThemeMode: DisplaySchedule.ThemeMode
        get() {
            val stored = prefs.getString(KEY_DISPLAY_THEME, null)
            return runCatching { DisplaySchedule.ThemeMode.valueOf(stored.orEmpty()) }
                .getOrDefault(DisplaySchedule.ThemeMode.ALWAYS_DARK)
        }
        set(value) = prefs.edit { putString(KEY_DISPLAY_THEME, value.name) }

    var dayStartMinutes: Int
        get() = prefs.getInt(KEY_DISPLAY_DAY_START, DisplaySchedule.DEFAULT_DAY_MINUTES)
        set(value) = prefs.edit { putInt(KEY_DISPLAY_DAY_START, value) }

    var nightStartMinutes: Int
        get() = prefs.getInt(KEY_DISPLAY_NIGHT_START, DisplaySchedule.DEFAULT_NIGHT_MINUTES)
        set(value) = prefs.edit { putInt(KEY_DISPLAY_NIGHT_START, value) }

    var outdoorVisibility: Boolean
        get() = prefs.getBoolean(KEY_DISPLAY_OUTDOOR, false)
        set(value) = prefs.edit { putBoolean(KEY_DISPLAY_OUTDOOR, value) }

    var highContrast: Boolean
        get() = prefs.getBoolean(KEY_DISPLAY_HIGH_CONTRAST, false)
        set(value) = prefs.edit { putBoolean(KEY_DISPLAY_HIGH_CONTRAST, value) }

    var reduceVisualEffects: Boolean
        get() = prefs.getBoolean(KEY_DISPLAY_REDUCE_EFFECTS, false)
        set(value) = prefs.edit { putBoolean(KEY_DISPLAY_REDUCE_EFFECTS, value) }

    var textScale: Float
        get() = prefs.getFloat(KEY_DISPLAY_TEXT_SCALE, 1f)
            .coerceIn(DisplaySchedule.MIN_TEXT_SCALE, DisplaySchedule.MAX_TEXT_SCALE)
        set(value) = prefs.edit {
            putFloat(
                KEY_DISPLAY_TEXT_SCALE,
                value.coerceIn(DisplaySchedule.MIN_TEXT_SCALE, DisplaySchedule.MAX_TEXT_SCALE),
            )
        }

    var largerHeadings: Boolean
        get() = prefs.getBoolean(KEY_DISPLAY_LARGE_HEADINGS, false)
        set(value) = prefs.edit { putBoolean(KEY_DISPLAY_LARGE_HEADINGS, value) }

    var boldText: Boolean
        get() = prefs.getBoolean(KEY_DISPLAY_BOLD, false)
        set(value) = prefs.edit { putBoolean(KEY_DISPLAY_BOLD, value) }

    var increasedTextContrast: Boolean
        get() = prefs.getBoolean(KEY_DISPLAY_TEXT_CONTRAST, false)
        set(value) = prefs.edit { putBoolean(KEY_DISPLAY_TEXT_CONTRAST, value) }

    /** True after the user moves the screen slider or picks a low, medium, or high preset. */
    var brightnessManualHold: Boolean
        get() = prefs.getBoolean(KEY_DISPLAY_BRIGHTNESS_HOLD, false)
        set(value) = prefs.edit { putBoolean(KEY_DISPLAY_BRIGHTNESS_HOLD, value) }

    val appliedDisplayPeriod: String?
        get() = prefs.getString(KEY_DISPLAY_APPLIED_PERIOD, null)

    val displayPeriodChangedAt: Long
        get() = prefs.getLong(KEY_DISPLAY_PERIOD_AT, 0L)

    fun noteDisplayPeriod(name: String, now: Long, clearHold: Boolean) {
        prefs.edit {
            putString(KEY_DISPLAY_APPLIED_PERIOD, name)
            putLong(KEY_DISPLAY_PERIOD_AT, now)
            if (clearHold) putBoolean(KEY_DISPLAY_BRIGHTNESS_HOLD, false)
        }
    }

    /** Resets Display & Visibility only. Other settings stay as they are. */
    fun restoreDisplayDefaults() {
        prefs.edit {
            remove(KEY_RED_FILTER)
            remove(KEY_RED_FILTER_BRIGHTNESS)
            remove(KEY_SCREEN_BRIGHTNESS)
            remove(KEY_DISPLAY_AUTO_BRIGHTNESS)
            remove(KEY_DISPLAY_DAY_BRIGHTNESS)
            remove(KEY_DISPLAY_NIGHT_BRIGHTNESS)
            remove(KEY_DISPLAY_THEME)
            remove(KEY_DISPLAY_DAY_START)
            remove(KEY_DISPLAY_NIGHT_START)
            remove(KEY_DISPLAY_OUTDOOR)
            remove(KEY_DISPLAY_HIGH_CONTRAST)
            remove(KEY_DISPLAY_REDUCE_EFFECTS)
            remove(KEY_DISPLAY_TEXT_SCALE)
            remove(KEY_DISPLAY_LARGE_HEADINGS)
            remove(KEY_DISPLAY_BOLD)
            remove(KEY_DISPLAY_TEXT_CONTRAST)
            remove(KEY_DISPLAY_BRIGHTNESS_HOLD)
            remove(KEY_DISPLAY_APPLIED_PERIOD)
            remove(KEY_DISPLAY_PERIOD_AT)
        }
    }

    private fun level(key: String, fallback: Float): Float {
        return prefs.getFloat(key, fallback).coerceIn(RedFilter.MIN_BRIGHTNESS, RedFilter.MAX_BRIGHTNESS)
    }

    private fun clampLevel(value: Float): Float {
        return value.coerceIn(RedFilter.MIN_BRIGHTNESS, RedFilter.MAX_BRIGHTNESS)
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

    var acceptedAgreementVersion: Int
        get() = prefs.getInt(KEY_AGREEMENT_VERSION, 0)
        set(value) = prefs.edit { putInt(KEY_AGREEMENT_VERSION, value) }

    var agreementAcceptedTimestamp: Long
        get() = prefs.getLong(KEY_AGREEMENT_TIMESTAMP, 0L)
        set(value) = prefs.edit { putLong(KEY_AGREEMENT_TIMESTAMP, value) }

    fun isAgreementAccepted(): Boolean = acceptedAgreementVersion >= CURRENT_AGREEMENT_VERSION

    // Download & Storage Preferences
    var downloadWifiOnly: Boolean
        get() = prefs.getBoolean(KEY_DOWNLOAD_WIFI_ONLY, true)
        set(value) = prefs.edit { putBoolean(KEY_DOWNLOAD_WIFI_ONLY, value) }

    var downloadOnlyWhileCharging: Boolean
        get() = prefs.getBoolean(KEY_DOWNLOAD_CHARGING_ONLY, false)
        set(value) = prefs.edit { putBoolean(KEY_DOWNLOAD_CHARGING_ONLY, value) }

    var downloadNotifyFinished: Boolean
        get() = prefs.getBoolean(KEY_DOWNLOAD_NOTIFY_FINISHED, true)
        set(value) = prefs.edit { putBoolean(KEY_DOWNLOAD_NOTIFY_FINISHED, value) }

    var downloadNotifyFailed: Boolean
        get() = prefs.getBoolean(KEY_DOWNLOAD_NOTIFY_FAILED, true)
        set(value) = prefs.edit { putBoolean(KEY_DOWNLOAD_NOTIFY_FAILED, value) }

    var downloadAutoResume: Boolean
        get() = prefs.getBoolean(KEY_DOWNLOAD_AUTO_RESUME, true)
        set(value) = prefs.edit { putBoolean(KEY_DOWNLOAD_AUTO_RESUME, value) }

    var downloadAutoRetry: Boolean
        get() = prefs.getBoolean(KEY_DOWNLOAD_AUTO_RETRY, true)
        set(value) = prefs.edit { putBoolean(KEY_DOWNLOAD_AUTO_RETRY, value) }

    var maxSimultaneousDownloads: Int
        get() = prefs.getInt(KEY_MAX_SIMULTANEOUS_DOWNLOADS, 2).coerceIn(1, 3)
        set(value) = prefs.edit { putInt(KEY_MAX_SIMULTANEOUS_DOWNLOADS, value.coerceIn(1, 3)) }

    var minFreeStorageMb: Long
        get() = prefs.getLong(KEY_MIN_FREE_STORAGE_MB, 1000L).coerceAtLeast(100L)
        set(value) = prefs.edit { putLong(KEY_MIN_FREE_STORAGE_MB, value.coerceAtLeast(100L)) }

    // Expanded Library Preferences
    var libraryViewMode: LibraryViewMode
        get() {
            val name = prefs.getString(KEY_LIBRARY_VIEW_MODE, LibraryViewMode.LIST.name)
            return runCatching { LibraryViewMode.valueOf(name.orEmpty()) }.getOrDefault(LibraryViewMode.LIST)
        }
        set(value) = prefs.edit { putString(KEY_LIBRARY_VIEW_MODE, value.name) }

    var libraryShowFileSize: Boolean
        get() = prefs.getBoolean(KEY_LIBRARY_SHOW_FILE_SIZE, true)
        set(value) = prefs.edit { putBoolean(KEY_LIBRARY_SHOW_FILE_SIZE, value) }

    var libraryShowFileType: Boolean
        get() = prefs.getBoolean(KEY_LIBRARY_SHOW_FILE_TYPE, true)
        set(value) = prefs.edit { putBoolean(KEY_LIBRARY_SHOW_FILE_TYPE, value) }

    var libraryAutoCategoryAssignment: Boolean
        get() = prefs.getBoolean(KEY_LIBRARY_AUTO_CATEGORY, true)
        set(value) = prefs.edit { putBoolean(KEY_LIBRARY_AUTO_CATEGORY, value) }

    var librarySearchResultLimit: Int
        get() = prefs.getInt(KEY_LIBRARY_SEARCH_LIMIT, 50).coerceIn(10, 100)
        set(value) = prefs.edit { putInt(KEY_LIBRARY_SEARCH_LIMIT, value.coerceIn(10, 100)) }

    var disabledAiCategories: Set<String>
        get() = prefs.getStringSet(KEY_DISABLED_AI_CATEGORIES, emptySet()) ?: emptySet()
        set(value) = prefs.edit { putStringSet(KEY_DISABLED_AI_CATEGORIES, value) }

    var customCategories: Set<String>
        get() = prefs.getStringSet(KEY_CUSTOM_CATEGORIES, emptySet()) ?: emptySet()
        set(value) = prefs.edit { putStringSet(KEY_CUSTOM_CATEGORIES, value) }

    // Expanded Import Preferences
    var importIncludeSubfolders: Boolean
        get() = prefs.getBoolean(KEY_IMPORT_INCLUDE_SUBFOLDERS, true)
        set(value) = prefs.edit { putBoolean(KEY_IMPORT_INCLUDE_SUBFOLDERS, value) }

    var importDuplicateAction: ImportDuplicateAction
        get() {
            val name = prefs.getString(KEY_IMPORT_DUPLICATE_ACTION, ImportDuplicateAction.SKIP.name)
            return runCatching { ImportDuplicateAction.valueOf(name.orEmpty()) }.getOrDefault(ImportDuplicateAction.SKIP)
        }
        set(value) = prefs.edit { putString(KEY_IMPORT_DUPLICATE_ACTION, value.name) }

    var importWarnLargeFiles: Boolean
        get() = prefs.getBoolean(KEY_IMPORT_WARN_LARGE_FILES, true)
        set(value) = prefs.edit { putBoolean(KEY_IMPORT_WARN_LARGE_FILES, value) }

    var importAutoDetectFormat: Boolean
        get() = prefs.getBoolean(KEY_IMPORT_AUTO_DETECT_FORMAT, true)
        set(value) = prefs.edit { putBoolean(KEY_IMPORT_AUTO_DETECT_FORMAT, value) }

    var importExtractSearchableText: Boolean
        get() = prefs.getBoolean(KEY_IMPORT_EXTRACT_SEARCHABLE_TEXT, true)
        set(value) = prefs.edit { putBoolean(KEY_IMPORT_EXTRACT_SEARCHABLE_TEXT, value) }

    var importOcrMode: ImportOcrMode
        get() {
            val name = prefs.getString(KEY_IMPORT_OCR_MODE, ImportOcrMode.AUTO.name)
            return runCatching { ImportOcrMode.valueOf(name.orEmpty()) }.getOrDefault(ImportOcrMode.AUTO)
        }
        set(value) = prefs.edit { putString(KEY_IMPORT_OCR_MODE, value.name) }

    var importPdfToEpubConversion: Boolean
        get() = prefs.getBoolean(KEY_IMPORT_PDF_TO_EPUB, false)
        set(value) = prefs.edit { putBoolean(KEY_IMPORT_PDF_TO_EPUB, value) }

    var importAutoIndexMode: ImportAutoIndexMode
        get() {
            val name = prefs.getString(KEY_IMPORT_AUTO_INDEX_MODE, ImportAutoIndexMode.AUTO_INDEX_IMMEDIATELY.name)
            return runCatching { ImportAutoIndexMode.valueOf(name.orEmpty()) }.getOrDefault(ImportAutoIndexMode.AUTO_INDEX_IMMEDIATELY)
        }
        set(value) = prefs.edit { putString(KEY_IMPORT_AUTO_INDEX_MODE, value.name) }

    var importReindexOnContentChange: Boolean
        get() = prefs.getBoolean(KEY_IMPORT_REINDEX_ON_CHANGE, true)
        set(value) = prefs.edit { putBoolean(KEY_IMPORT_REINDEX_ON_CHANGE, value) }

    var importNotifyComplete: Boolean
        get() = prefs.getBoolean(KEY_IMPORT_NOTIFY_COMPLETE, true)
        set(value) = prefs.edit { putBoolean(KEY_IMPORT_NOTIFY_COMPLETE, value) }

    var importNotifyFail: Boolean
        get() = prefs.getBoolean(KEY_IMPORT_NOTIFY_FAIL, true)
        set(value) = prefs.edit { putBoolean(KEY_IMPORT_NOTIFY_FAIL, value) }

    /** All Power Options in one read/write so the UI and policy stay atomic. */
    fun powerSettings(): PowerSettings {
        val storedProfile = prefs.getString(KEY_POWER_PROFILE, null)
        val profile = runCatching { PowerProfile.valueOf(storedProfile.orEmpty()) }
            .getOrDefault(PowerProfile.BALANCED)
        return PowerSettings(
            profile = profile,
            preferIntensiveWhileCharging = prefs.getBoolean(KEY_POWER_PREFER_CHARGING, true),
            reduceBelowThreshold = prefs.getBoolean(KEY_POWER_REDUCE_THRESHOLD, true),
            batteryThresholdPercent = prefs.getInt(
                KEY_POWER_THRESHOLD_PERCENT,
                PowerSettings.DEFAULT_THRESHOLD,
            ),
            restrictBackgroundWhenNotCharging = prefs.getBoolean(
                KEY_POWER_RESTRICT_NOT_CHARGING,
                false,
            ),
        ).normalized()
    }

    fun savePowerSettings(value: PowerSettings) {
        val choices = value.normalized()
        prefs.edit {
            putString(KEY_POWER_PROFILE, choices.profile.name)
            putBoolean(KEY_POWER_PREFER_CHARGING, choices.preferIntensiveWhileCharging)
            putBoolean(KEY_POWER_REDUCE_THRESHOLD, choices.reduceBelowThreshold)
            putInt(KEY_POWER_THRESHOLD_PERCENT, choices.batteryThresholdPercent)
            putBoolean(KEY_POWER_RESTRICT_NOT_CHARGING, choices.restrictBackgroundWhenNotCharging)
        }
    }

    companion object {
        private const val KEY_RED_FILTER = "key_red_filter"
        private const val KEY_WIRELESS_SHUTDOWN = "key_wireless_shutdown_requested"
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
        private const val KEY_DISPLAY_AUTO_BRIGHTNESS = "key_display_auto_brightness"
        private const val KEY_DISPLAY_DAY_BRIGHTNESS = "key_display_day_brightness"
        private const val KEY_DISPLAY_NIGHT_BRIGHTNESS = "key_display_night_brightness"
        private const val KEY_DISPLAY_THEME = "key_display_theme_mode"
        private const val KEY_DISPLAY_DAY_START = "key_display_day_start_min"
        private const val KEY_DISPLAY_NIGHT_START = "key_display_night_start_min"
        private const val KEY_DISPLAY_OUTDOOR = "key_display_outdoor"
        private const val KEY_DISPLAY_HIGH_CONTRAST = "key_display_high_contrast"
        private const val KEY_DISPLAY_REDUCE_EFFECTS = "key_display_reduce_effects"
        private const val KEY_DISPLAY_TEXT_SCALE = "key_display_text_scale"
        private const val KEY_DISPLAY_LARGE_HEADINGS = "key_display_large_headings"
        private const val KEY_DISPLAY_BOLD = "key_display_bold"
        private const val KEY_DISPLAY_TEXT_CONTRAST = "key_display_text_contrast"
        private const val KEY_DISPLAY_BRIGHTNESS_HOLD = "key_display_brightness_hold"
        private const val KEY_DISPLAY_APPLIED_PERIOD = "key_display_applied_period"
        private const val KEY_DISPLAY_PERIOD_AT = "key_display_period_changed_at"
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

        const val CURRENT_AGREEMENT_VERSION = 1
        private const val KEY_AGREEMENT_VERSION = "key_agreement_version"
        private const val KEY_AGREEMENT_TIMESTAMP = "key_agreement_timestamp"

        private const val KEY_DOWNLOAD_WIFI_ONLY = "key_download_wifi_only"
        private const val KEY_DOWNLOAD_CHARGING_ONLY = "key_download_charging_only"
        private const val KEY_DOWNLOAD_NOTIFY_FINISHED = "key_download_notify_finished"
        private const val KEY_DOWNLOAD_NOTIFY_FAILED = "key_download_notify_failed"
        private const val KEY_DOWNLOAD_AUTO_RESUME = "key_download_auto_resume"
        private const val KEY_DOWNLOAD_AUTO_RETRY = "key_download_auto_retry"
        private const val KEY_MAX_SIMULTANEOUS_DOWNLOADS = "key_max_simultaneous_downloads"
        private const val KEY_MIN_FREE_STORAGE_MB = "key_min_free_storage_mb"

        private const val KEY_LIBRARY_VIEW_MODE = "key_library_view_mode"
        private const val KEY_LIBRARY_SHOW_FILE_SIZE = "key_library_show_file_size"
        private const val KEY_LIBRARY_SHOW_FILE_TYPE = "key_library_show_file_type"
        private const val KEY_LIBRARY_AUTO_CATEGORY = "key_library_auto_category"
        private const val KEY_LIBRARY_SEARCH_LIMIT = "key_library_search_limit"
        private const val KEY_DISABLED_AI_CATEGORIES = "key_disabled_ai_categories"
        private const val KEY_CUSTOM_CATEGORIES = "key_custom_categories"

        private const val KEY_IMPORT_INCLUDE_SUBFOLDERS = "key_import_include_subfolders"
        private const val KEY_IMPORT_DUPLICATE_ACTION = "key_import_duplicate_action"
        private const val KEY_IMPORT_WARN_LARGE_FILES = "key_import_warn_large_files"
        private const val KEY_IMPORT_AUTO_DETECT_FORMAT = "key_import_auto_detect_format"
        private const val KEY_IMPORT_EXTRACT_SEARCHABLE_TEXT = "key_import_extract_searchable_text"
        private const val KEY_IMPORT_OCR_MODE = "key_import_ocr_mode"
        private const val KEY_IMPORT_PDF_TO_EPUB = "key_import_pdf_to_epub"
        private const val KEY_IMPORT_AUTO_INDEX_MODE = "key_import_auto_index_mode"
        private const val KEY_IMPORT_REINDEX_ON_CHANGE = "key_import_reindex_on_change"
        private const val KEY_IMPORT_NOTIFY_COMPLETE = "key_import_notify_complete"
        private const val KEY_IMPORT_NOTIFY_FAIL = "key_import_notify_fail"

        private const val KEY_POWER_PROFILE = "key_power_profile"
        private const val KEY_POWER_PREFER_CHARGING = "key_power_prefer_charging"
        private const val KEY_POWER_REDUCE_THRESHOLD = "key_power_reduce_threshold"
        private const val KEY_POWER_THRESHOLD_PERCENT = "key_power_threshold_percent"
        private const val KEY_POWER_RESTRICT_NOT_CHARGING = "key_power_restrict_not_charging"
    }
}

enum class LibraryViewMode { LIST, GRID }
enum class ImportDuplicateAction { SKIP, ASK, UPDATE_IF_CHANGED }
enum class ImportOcrMode { AUTO, ALWAYS, NEVER }
enum class ImportAutoIndexMode { AUTO_INDEX_IMMEDIATELY, INDEX_LATER }
