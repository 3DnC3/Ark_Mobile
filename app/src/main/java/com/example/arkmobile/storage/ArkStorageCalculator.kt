package com.example.arkmobile.storage

import android.content.Context
import android.os.Environment
import android.os.StatFs
import com.example.arkmobile.LibraryStorageManager
import com.example.arkmobile.LibraryVolume
import com.example.arkmobile.SettingsManager
import com.example.arkmobile.ai.LiteRtChatCatalog
import com.example.arkmobile.identify.plant.PlantModelStore
import com.example.arkmobile.library.DocumentIndexRepository
import com.example.arkmobile.library.LibraryPaths
import com.example.arkmobile.map.ElevationFiles
import com.example.arkmobile.pack.EmbedderFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Date
import java.util.Locale

enum class StorageCategory(val displayName: String) {
    OFFLINE_MAPS("Offline Maps"),
    ELEVATION_DATA("Elevation & Terrain Data"),
    AI_MODELS("AI Models"),
    SURVIVAL_ARCHIVES("Survival Archives & Databases"),
    IMPORTED_DOCUMENTS("Imported Documents"),
    KNOWLEDGE_INDEXES("Knowledge Indexes & Generated Data"),
    TEMPORARY_CACHE("Temporary Files & Cache"),
    OTHER_DATA("Other Application Data");

    companion object {
        fun fromId(id: String): StorageCategory = entries.firstOrNull { it.name == id } ?: OTHER_DATA
    }
}

data class StorageCategorySummary(
    val category: StorageCategory,
    val totalBytes: Long,
    val itemCount: Int,
)

data class StorageItemDetail(
    val id: String,
    val name: String,
    val category: StorageCategory,
    val file: File?,
    val sizeBytes: Long,
    val lastModifiedMs: Long,
    val statusText: String,
    val storageLocationText: String,
    val isInUse: Boolean,
    val inUseReason: String?,
    val extraInfo: String? = null,
)

data class ArkStorageOverview(
    val totalArkBytes: Long,
    val deviceAvailableBytes: Long,
    val deviceTotalBytes: Long,
    val summaries: List<StorageCategorySummary>,
)

object ArkStorageCalculator {

    suspend fun getOverview(context: Context): ArkStorageOverview = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val itemsMap = collectCategoryItems(appCtx)

        val summaries = StorageCategory.entries.map { cat ->
            val items = itemsMap[cat].orEmpty()
            StorageCategorySummary(
                category = cat,
                totalBytes = items.sumOf { it.sizeBytes },
                itemCount = items.size,
            )
        }

        val totalArkBytes = summaries.sumOf { it.totalBytes }
        val rootDir = appCtx.getExternalFilesDir(null) ?: appCtx.filesDir
        val stat = runCatching { StatFs(rootDir.absolutePath) }.getOrNull()
        val deviceAvailable = stat?.availableBytes ?: 0L
        val deviceTotal = stat?.totalBytes ?: 0L

        ArkStorageOverview(
            totalArkBytes = totalArkBytes,
            deviceAvailableBytes = deviceAvailable,
            deviceTotalBytes = deviceTotal,
            summaries = summaries,
        )
    }

    suspend fun getCategoryDetails(
        context: Context,
        category: StorageCategory,
    ): List<StorageItemDetail> = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        collectCategoryItems(appCtx)[category].orEmpty()
    }

    private fun collectCategoryItems(context: Context): Map<StorageCategory, List<StorageItemDetail>> {
        val storage = LibraryStorageManager(context)
        val libraryDir = storage.libraryDir
        val modelsDir = storage.modelsDir
        val mapsDir = storage.mapsDir
        val docsDir = storage.documentsDir
        val elevationDir = ElevationFiles.directory(context)
        val cacheDir = context.cacheDir
        val appFilesDir = context.filesDir
        val settings = SettingsManager(context)

        val mapItems = mutableListOf<StorageItemDetail>()
        val elevationItems = mutableListOf<StorageItemDetail>()
        val aiItems = mutableListOf<StorageItemDetail>()
        val archiveItems = mutableListOf<StorageItemDetail>()
        val docItems = mutableListOf<StorageItemDetail>()
        val indexItems = mutableListOf<StorageItemDetail>()
        val tempItems = mutableListOf<StorageItemDetail>()
        val otherItems = mutableListOf<StorageItemDetail>()

        val activeChatModel = settings.selectedAiModelFilename
        val activeVolumeId = settings.libraryVolumeId

        // 1. Offline Maps
        if (mapsDir.exists()) {
            mapsDir.walkTopDown().filter { it.isFile }.forEach { file ->
                val isTemp = file.name.endsWith(".partial") || file.name.endsWith(".new") || file.name.endsWith(".previous")
                if (isTemp) {
                    tempItems += makeItem(file, StorageCategory.TEMPORARY_CACHE, "Temporary Map Build File", activeVolumeId)
                } else {
                    mapItems += makeItem(
                        file = file,
                        category = StorageCategory.OFFLINE_MAPS,
                        statusText = if (file.name.endsWith(".pmtiles")) "PMTiles Map" else "Map Data",
                        volumeId = activeVolumeId,
                        inUse = false,
                        inUseReason = null,
                    )
                }
            }
        }

        // 2. Elevation & Terrain Data
        if (elevationDir.exists()) {
            elevationDir.walkTopDown().filter { it.isFile }.forEach { file ->
                if (file.name.endsWith(".partial") || file.name.endsWith(".new")) {
                    tempItems += makeItem(file, StorageCategory.TEMPORARY_CACHE, "Temporary Elevation Build File", activeVolumeId)
                } else {
                    elevationItems += makeItem(
                        file = file,
                        category = StorageCategory.ELEVATION_DATA,
                        statusText = "Elevation Height Tile",
                        volumeId = activeVolumeId,
                        inUse = false,
                        inUseReason = null,
                    )
                }
            }
        }

        // 3. AI Models
        if (modelsDir.exists()) {
            modelsDir.walkTopDown().filter { it.isFile }.forEach { file ->
                if (file.name.endsWith(".partial")) {
                    tempItems += makeItem(file, StorageCategory.TEMPORARY_CACHE, "Partial AI Model Download", activeVolumeId)
                } else {
                    val isSelected = file.name == activeChatModel
                    aiItems += makeItem(
                        file = file,
                        category = StorageCategory.AI_MODELS,
                        statusText = if (isSelected) "Active AI Model" else "Installed Model",
                        volumeId = activeVolumeId,
                        inUse = isSelected,
                        inUseReason = if (isSelected) "Currently selected as active ARK chat model" else null,
                    )
                }
            }
        }
        // Embedder files in app files root
        val rootDir = context.getExternalFilesDir(null) ?: context.filesDir
        val embedderVocab = EmbedderFiles.finalFile(rootDir, EmbedderFiles.vocab)
        val embedderModel = EmbedderFiles.finalFile(rootDir, EmbedderFiles.model)
        if (embedderVocab.isFile) aiItems += makeItem(embedderVocab, StorageCategory.AI_MODELS, "Text Embedder Vocab", activeVolumeId)
        if (embedderModel.isFile) aiItems += makeItem(embedderModel, StorageCategory.AI_MODELS, "Text Embedder Weights", activeVolumeId)

        // 4. Survival Archives & Reference Databases
        if (libraryDir.exists()) {
            val catalogDir = File(libraryDir, "04_CATALOG")
            if (catalogDir.exists()) {
                catalogDir.walkTopDown().filter { it.isFile }.forEach { file ->
                    archiveItems += makeItem(file, StorageCategory.SURVIVAL_ARCHIVES, "Survival Catalog Data", activeVolumeId)
                }
            }
            libraryDir.listFiles()?.forEach { file ->
                if (file.isFile && file.extension.equals("zim", ignoreCase = true)) {
                    archiveItems += makeItem(file, StorageCategory.SURVIVAL_ARCHIVES, "Kiwix ZIM Archive", activeVolumeId)
                }
            }
        }

        // 5. Imported Documents
        if (docsDir.exists()) {
            docsDir.walkTopDown().filter { it.isFile }.forEach { file ->
                val path = file.absolutePath
                if (path.contains("/extracted/by-id/")) {
                    // Handled under Knowledge Indexes
                } else if (file.name.endsWith(".partial")) {
                    tempItems += makeItem(file, StorageCategory.TEMPORARY_CACHE, "Partial Document Download", activeVolumeId)
                } else {
                    docItems += makeItem(
                        file = file,
                        category = StorageCategory.IMPORTED_DOCUMENTS,
                        statusText = "${file.extension.uppercase(Locale.US)} Document",
                        volumeId = activeVolumeId,
                        inUse = false,
                        inUseReason = null,
                    )
                }
            }
        }

        // 6. Knowledge Indexes & Generated Data
        val dbDir = File(libraryDir, "databases")
        if (dbDir.exists()) {
            dbDir.walkTopDown().filter { it.isFile }.forEach { file ->
                indexItems += makeItem(
                    file = file,
                    category = StorageCategory.KNOWLEDGE_INDEXES,
                    statusText = "Search & Knowledge Database",
                    volumeId = activeVolumeId,
                    inUse = false,
                    inUseReason = null,
                )
            }
        }
        val extractedDir = File(docsDir, "extracted")
        if (extractedDir.exists()) {
            extractedDir.walkTopDown().filter { it.isFile }.forEach { file ->
                indexItems += makeItem(
                    file = file,
                    category = StorageCategory.KNOWLEDGE_INDEXES,
                    statusText = "Extracted Text Sidecar",
                    volumeId = activeVolumeId,
                    inUse = false,
                    inUseReason = null,
                )
            }
        }

        // 7. Temporary Files & Cache
        if (cacheDir.exists()) {
            cacheDir.walkTopDown().filter { it.isFile }.forEach { file ->
                tempItems += makeItem(file, StorageCategory.TEMPORARY_CACHE, "Application Cache", activeVolumeId)
            }
        }

        // 8. Other Application Data
        if (appFilesDir.exists()) {
            appFilesDir.listFiles()?.forEach { file ->
                if (file.isFile && !file.name.startsWith(".")) {
                    otherItems += makeItem(file, StorageCategory.OTHER_DATA, "Application File", activeVolumeId)
                }
            }
        }

        return mapOf(
            StorageCategory.OFFLINE_MAPS to mapItems,
            StorageCategory.ELEVATION_DATA to elevationItems,
            StorageCategory.AI_MODELS to aiItems,
            StorageCategory.SURVIVAL_ARCHIVES to archiveItems,
            StorageCategory.IMPORTED_DOCUMENTS to docItems,
            StorageCategory.KNOWLEDGE_INDEXES to indexItems,
            StorageCategory.TEMPORARY_CACHE to tempItems,
            StorageCategory.OTHER_DATA to otherItems,
        )
    }

    private fun makeItem(
        file: File,
        category: StorageCategory,
        statusText: String,
        volumeId: String,
        inUse: Boolean = false,
        inUseReason: String? = null,
    ): StorageItemDetail {
        val location = if (volumeId == LibraryVolume.PRIMARY_ID) "Internal Storage" else "External SD / USB ($volumeId)"
        return StorageItemDetail(
            id = file.absolutePath,
            name = file.name,
            category = category,
            file = file,
            sizeBytes = file.length(),
            lastModifiedMs = file.lastModified(),
            statusText = statusText,
            storageLocationText = location,
            isInUse = inUse,
            inUseReason = inUseReason,
        )
    }

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        if (bytes >= 1_073_741_824L) {
            return String.format(Locale.US, "%.2f GB", bytes / 1_073_741_824.0)
        }
        if (bytes >= 1_048_576L) {
            return String.format(Locale.US, "%.1f MB", bytes / 1_048_576.0)
        }
        if (bytes >= 1024L) {
            return String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        }
        return "$bytes B"
    }
}
