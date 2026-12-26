package com.example.arkmobile

import android.content.Context
import com.example.arkmobile.ai.LiteRtChatCatalog
import com.example.arkmobile.ai.LiteRtModelRegistry
import java.io.File
import java.util.Locale

/** Storage accounting and cleanup for on-device AI files. */
object AiStorage {

    data class Breakdown(
        val chatModelBytes: Long,
        val visionModelBytes: Long,
        val partialBytes: Long,
        val cacheBytes: Long,
        val unusedModelBytes: Long,
    ) {
        val totalBytes: Long
            get() = chatModelBytes + visionModelBytes + partialBytes + cacheBytes
    }

    private fun modelFiles(context: Context): Pair<File, File> {
        val modelsDir = LibraryStorageManager(context.applicationContext).modelsDir
        return modelsDir to File(context.applicationContext.cacheDir, "litert-lm")
    }

    private fun directoryBytes(file: File): Long {
        if (!file.exists()) return 0L
        if (file.isFile) return file.length()
        return file.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    private fun cacheFiles(context: Context): List<File> {
        val app = context.applicationContext
        val files = mutableListOf(File(app.cacheDir, "litert-lm"))
        files += File(app.cacheDir, "chat-images")
        files += File(app.cacheDir, "chat-attach.jpg")
        files += File(app.cacheDir, "chat-attach-source.jpg")
        return files
    }

    fun breakdown(context: Context, activeModelFileName: String? = null): Breakdown {
        val app = context.applicationContext
        val (modelsDir, _) = modelFiles(app)
        val vision = LiteRtChatCatalog.visionModel()
        val active = activeModelFileName?.takeIf { it.isNotBlank() }
            ?: resolveActiveChatFile(app, modelsDir)?.name

        var chatBytes = 0L
        var visionBytes = 0L
        var partialBytes = 0L
        var unusedBytes = 0L
        for (model in LiteRtChatCatalog.models) {
            val file = File(modelsDir, model.fileName)
            val bytes = if (file.isFile) file.length() else 0L
            if (model.specialist) {
                visionBytes += bytes
            } else {
                chatBytes += bytes
                if (bytes > 0L && model.fileName != active) unusedBytes += bytes
            }
            val partial = File(modelsDir, "${model.fileName}.partial")
            if (partial.isFile) {
                val partialSize = partial.length()
                partialBytes += partialSize
                if (!model.specialist && model.fileName != active) unusedBytes += partialSize
            }
        }
        val cacheBytes = cacheFiles(app).sumOf { directoryBytes(it) }
        return Breakdown(
            chatModelBytes = chatBytes,
            visionModelBytes = visionBytes,
            partialBytes = partialBytes,
            cacheBytes = cacheBytes,
            unusedModelBytes = unusedBytes,
        )
    }

    private fun resolveActiveChatFile(context: Context, modelsDir: File): File? {
        val selected = SettingsManager(context).selectedAiModelFilename
        if (selected.isNotBlank()) {
            val file = File(modelsDir, selected)
            if (file.isFile && file.length() > 0L &&
                LiteRtChatCatalog.byFileName(selected)?.specialist != true
            ) {
                return file
            }
        }
        val defaultFile = File(modelsDir, AppConstants.AI_MODEL_FILENAME)
        if (defaultFile.isFile && defaultFile.length() > 0L) return defaultFile
        return modelsDir.listFiles()?.firstOrNull { file ->
            file.isFile && file.length() > 0L &&
                file.extension.equals("litertlm", ignoreCase = true) &&
                LiteRtChatCatalog.byFileName(file.name)?.specialist != true
        }
    }

    /**
     * Deletes installed chat models other than [keepModelFileName] plus
     * unfinished downloads that are not the active transfer. Returns bytes freed.
     */
    fun cleanupUnusedModels(
        context: Context,
        keepModelFileName: String?,
        activeDownloadFileName: String?,
    ): Long {
        val app = context.applicationContext
        val (modelsDir, cacheDir) = modelFiles(app)
        val keep = keepModelFileName?.takeIf { it.isNotBlank() }
            ?: resolveActiveChatFile(app, modelsDir)?.name
        val downloading = activeDownloadFileName?.takeIf { it.isNotBlank() }
        var freed = 0L
        for (model in LiteRtChatCatalog.primaryModels()) {
            if (model.fileName == keep) continue
            val file = File(modelsDir, model.fileName)
            if (file.isFile) {
                val size = file.length()
                if (file.delete()) {
                    freed += size
                    LiteRtModelRegistry.remove(modelsDir, model.fileName)
                    File(cacheDir, model.fileName).deleteRecursively()
                }
            }
            if (model.fileName != downloading) {
                val partial = File(modelsDir, "${model.fileName}.partial")
                if (partial.isFile) {
                    val size = partial.length()
                    if (partial.delete()) freed += size
                }
            }
        }
        return freed
    }

    fun clearCaches(context: Context): Long {
        val app = context.applicationContext
        var freed = 0L
        for (file in cacheFiles(app)) {
            if (!file.exists()) continue
            val bytes = directoryBytes(file)
            val deleted = runCatching {
                if (file.isDirectory) file.deleteRecursively() else file.delete()
            }.getOrDefault(false)
            if (deleted) freed += bytes
        }
        return freed
    }

    /** Deletes saved ARK Chat and Identify transcripts. Returns true if any file was removed. */
    fun clearChatHistory(context: Context): Boolean {
        val dir = File(context.applicationContext.filesDir, "chat")
        val files = dir.listFiles() ?: return false
        var removed = false
        for (file in files) {
            val deleted = runCatching { file.deleteRecursively() }.getOrDefault(false)
            if (deleted) removed = true
        }
        return removed
    }

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        if (bytes >= 1_000_000_000L) {
            return String.format(Locale.US, "%.2f GB", bytes / 1_000_000_000.0)
        }
        if (bytes >= 1_000_000L) {
            return String.format(Locale.US, "%.1f MB", bytes / 1_000_000.0)
        }
        if (bytes >= 1_000L) {
            return String.format(Locale.US, "%.1f KB", bytes / 1_000.0)
        }
        return "$bytes B"
    }
}
