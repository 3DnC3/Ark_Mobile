package com.example.arkmobile.identify.plant

import android.content.Context
import com.example.arkmobile.LibraryStorageManager
import com.example.arkmobile.PhotoBitmaps
import com.example.arkmobile.storage.StorageCapacity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.isActive

/**
 * Download and one-shot classification for the OpenPlants model.
 * This does not load the chat model and does not use the BioCLIP session.
 */
class PlantIdentificationManager(context: Context) {

    private val appContext = context.applicationContext

    private val directory
        get() = PlantModelStore.directory(LibraryStorageManager(appContext).modelsDir)

    fun isInstalled(): Boolean = PlantModelStore.isInstalled(directory)

    suspend fun install(onProgress: (PlantInstallProgress) -> Unit = {}): String? =
        withContext(Dispatchers.IO) {
            val folder = directory
            folder.mkdirs()
            val capacity = StorageCapacity.forDirectory(folder)
                ?: return@withContext "Free space could not be read."
            PlantModelInstaller.install(
                directory = folder,
                usableBytes = capacity.usableBytes,
                packageSpec = PlantModelManifest.pack,
                fetch = PlantHttpsFetch,
                probe = PlantOnnxProbe,
                cancelled = { !coroutineContext.isActive },
                onProgress = onProgress,
            )
        }

    suspend fun classify(photoPath: String): List<PlantPrediction> = withContext(Dispatchers.IO) {
        if (!isInstalled()) return@withContext emptyList()
        val labels = PlantLabelTable.read(
            PlantModelStore.labelsFile(directory),
            PlantModelManifest.LABEL_COUNT,
        ) ?: return@withContext emptyList()
        val bitmap = PhotoBitmaps.decodeUpright(photoPath, 512) ?: return@withContext emptyList()
        try {
            PlantInferenceEngine().predict(bitmap, labels, PlantModelStore.modelFile(directory))
        } finally {
            bitmap.recycle()
        }
    }
}
