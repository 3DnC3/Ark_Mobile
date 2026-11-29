package com.example.arkmobile.storage

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.example.arkmobile.R
import com.example.arkmobile.library.LibraryDownloadService
import java.io.File

data class StoragePlace(
    val label: String,
    val directory: File?,
    val locked: Boolean,
    val detail: String,
)

object StorageLocations {

    fun canReadShared(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= 30) {
            Environment.isExternalStorageManager()
        } else {
            ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.READ_EXTERNAL_STORAGE,
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(
                    context,
                    android.Manifest.permission.WRITE_EXTERNAL_STORAGE,
                ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        }
    }

    fun accessIntent(context: Context): Intent {
        val specific = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
            data = Uri.parse("package:${context.packageName}")
        }
        return specific
    }

    fun places(context: Context): List<StoragePlace> {
        val granted = canReadShared(context)
        val places = mutableListOf<StoragePlace>()
        sharedVolumes(context).forEach { volume ->
            val directory = volume.directory
            val locked = !granted && directory != null
            val detail = when {
                directory == null -> context.getString(R.string.storage_not_mounted)
                locked -> context.getString(R.string.storage_locked_detail)
                else -> spaceLabel(context, directory)
            }
            places += StoragePlace(volume.label, directory, locked, detail)
        }
        appPlace(context, context.getString(R.string.storage_app_files), context.filesDir)?.let { places += it }
        context.getExternalFilesDir(null)?.let { dir ->
            appPlace(context, context.getString(R.string.storage_app_storage), dir)?.let { places += it }
        }
        appPlace(context, context.getString(R.string.storage_cache), context.cacheDir)?.let { places += it }
        return places
    }

    fun roots(context: Context): List<File> {
        return places(context).filter { !it.locked }.mapNotNull { it.directory }
    }

    private fun appPlace(context: Context, label: String, directory: File): StoragePlace? {
        if (!directory.exists() && !directory.mkdirs()) return null
        return StoragePlace(label, directory, locked = false, detail = spaceLabel(context, directory))
    }

    private fun spaceLabel(context: Context, directory: File): String {
        return try {
            val stat = StatFs(directory.absolutePath)
            context.getString(
                R.string.storage_free,
                LibraryDownloadService.formatBytes(stat.availableBytes),
                LibraryDownloadService.formatBytes(stat.totalBytes),
            )
        } catch (e: Exception) {
            ""
        }
    }

    private data class Volume(val label: String, val directory: File?)

    private fun sharedVolumes(context: Context): List<Volume> {
        if (Build.VERSION.SDK_INT >= 30) {
            val manager = context.getSystemService(StorageManager::class.java) ?: return emptyList()
            return manager.storageVolumes.map { volume ->
                Volume(
                    label = volume.getDescription(context),
                    directory = volume.directory,
                )
            }
        }
        @Suppress("DEPRECATION")
        val primary = Environment.getExternalStorageDirectory()
        return listOf(Volume(context.getString(R.string.storage_internal), primary))
    }
}
