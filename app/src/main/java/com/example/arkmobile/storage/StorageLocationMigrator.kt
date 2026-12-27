package com.example.arkmobile.storage

import android.content.Context
import android.os.StatFs
import com.example.arkmobile.LibraryStorageManager
import com.example.arkmobile.LibraryVolume
import com.example.arkmobile.SettingsManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

data class TransferPreflight(
    val sourceVolumeLabel: String,
    val destinationVolumeLabel: String,
    val totalBytesToTransfer: Long,
    val destinationAvailableBytes: Long,
    val fileCount: Int,
    val canProceed: Boolean,
    val errorMessage: String? = null,
)

object StorageLocationMigrator {

    suspend fun preflightMove(
        context: Context,
        targetVolumeId: String,
    ): TransferPreflight = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val settings = SettingsManager(appCtx)
        val currentVolumeId = settings.libraryVolumeId

        val availableVolumes = LibraryStorageManager.removableVolumes(appCtx)
        val targetVolume = if (targetVolumeId == LibraryVolume.PRIMARY_ID) {
            null
        } else {
            availableVolumes.firstOrNull { it.id == targetVolumeId }
        }

        if (targetVolumeId != LibraryVolume.PRIMARY_ID && targetVolume == null) {
            return@withContext TransferPreflight(
                sourceVolumeLabel = currentVolumeId,
                destinationVolumeLabel = targetVolumeId,
                totalBytesToTransfer = 0L,
                destinationAvailableBytes = 0L,
                fileCount = 0,
                canProceed = false,
                errorMessage = "The selected destination volume is not currently connected or mounted.",
            )
        }

        val storageManager = LibraryStorageManager(appCtx)
        val sourceLibraryDir = storageManager.libraryDir
        val sourceModelsDir = storageManager.modelsDir

        val filesToMove = mutableListOf<File>()
        if (sourceLibraryDir.exists()) {
            filesToMove.addAll(sourceLibraryDir.walkTopDown().filter { it.isFile }.toList())
        }
        if (sourceModelsDir.exists()) {
            filesToMove.addAll(sourceModelsDir.walkTopDown().filter { it.isFile }.toList())
        }

        val totalBytes = filesToMove.sumOf { it.length() }

        val destDir = if (targetVolume != null) {
            targetVolume.directory
        } else {
            appCtx.getExternalFilesDir(null) ?: appCtx.filesDir
        }

        val stat = runCatching { StatFs(destDir.absolutePath) }.getOrNull()
        val destAvailable = stat?.availableBytes ?: 0L
        val requiredWithReserve = StorageCapacity.reserveFor(totalBytes + (stat?.totalBytes ?: 0L)) + totalBytes

        val canProceed = destAvailable >= (totalBytes + 100_000_000L) // 100MB buffer

        TransferPreflight(
            sourceVolumeLabel = if (currentVolumeId == LibraryVolume.PRIMARY_ID) "Internal Storage" else "External Storage ($currentVolumeId)",
            destinationVolumeLabel = targetVolume?.label ?: "Internal Storage",
            totalBytesToTransfer = totalBytes,
            destinationAvailableBytes = destAvailable,
            fileCount = filesToMove.size,
            canProceed = canProceed,
            errorMessage = if (!canProceed) "Insufficient free space on destination storage volume." else null,
        )
    }

    suspend fun executeMove(
        context: Context,
        targetVolumeId: String,
        onProgress: (percent: Int, message: String) -> Unit,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val settings = SettingsManager(appCtx)
        val storageManager = LibraryStorageManager(appCtx)

        val sourceLibraryDir = storageManager.libraryDir
        val sourceModelsDir = storageManager.modelsDir

        val filesToMove = mutableListOf<File>()
        if (sourceLibraryDir.exists()) {
            filesToMove.addAll(sourceLibraryDir.walkTopDown().filter { it.isFile }.toList())
        }
        if (sourceModelsDir.exists()) {
            filesToMove.addAll(sourceModelsDir.walkTopDown().filter { it.isFile }.toList())
        }

        val totalBytes = filesToMove.sumOf { it.length() }.coerceAtLeast(1L)
        var transferredBytes = 0L

        val availableVolumes = LibraryStorageManager.removableVolumes(appCtx)
        val targetVolume = if (targetVolumeId == LibraryVolume.PRIMARY_ID) {
            null
        } else {
            availableVolumes.firstOrNull { it.id == targetVolumeId }
        }

        val destRoot = targetVolume?.directory
            ?: appCtx.getExternalFilesDir(null)
            ?: appCtx.filesDir

        val copiedFiles = mutableListOf<Pair<File, File>>() // source to dest

        try {
            onProgress(0, "Starting transfer of ${filesToMove.size} files...")

            for ((index, srcFile) in filesToMove.withIndex()) {
                val relPath = when {
                    srcFile.absolutePath.startsWith(sourceLibraryDir.absolutePath) -> {
                        "library/" + srcFile.absolutePath.substringAfter(sourceLibraryDir.absolutePath).trimStart('/', '\\')
                    }
                    srcFile.absolutePath.startsWith(sourceModelsDir.absolutePath) -> {
                        "models/" + srcFile.absolutePath.substringAfter(sourceModelsDir.absolutePath).trimStart('/', '\\')
                    }
                    else -> srcFile.name
                }

                val dstFile = File(destRoot, relPath)
                dstFile.parentFile?.mkdirs()

                copyFileWithVerification(srcFile, dstFile)
                copiedFiles.add(srcFile to dstFile)

                transferredBytes += srcFile.length()
                val percent = ((transferredBytes * 100L) / totalBytes).toInt().coerceIn(0, 95)
                onProgress(percent, "Moved file ${index + 1} of ${filesToMove.size}: ${srcFile.name}")
            }

            // Verify all copied files
            onProgress(96, "Verifying transferred files...")
            for ((src, dst) in copiedFiles) {
                if (!dst.exists() || dst.length() != src.length()) {
                    error("Verification failed for file: ${dst.name}")
                }
            }

            // Update ARK internal setting
            settings.libraryVolumeId = targetVolumeId

            // Delete originals safely after verification succeeds
            onProgress(98, "Cleaning up source files...")
            for ((src, _) in copiedFiles) {
                src.delete()
            }

            onProgress(100, "Transfer complete!")
            Result.success(Unit)
        } catch (e: Exception) {
            // Clean up copied files on target if failed
            copiedFiles.forEach { (_, dst) -> dst.delete() }
            Result.failure(e)
        }
    }

    private fun copyFileWithVerification(src: File, dst: File) {
        FileInputStream(src).use { input ->
            FileOutputStream(dst).use { output ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    output.write(buffer, 0, read)
                }
                output.flush()
            }
        }
    }
}
