package com.example.arkmobile.ai

import java.io.File

/**
 * Local record of chat models that finished downloading into the models directory.
 * Switching models does not remove these files or this record.
 */
data class LiteRtRegistryEntry(
    val fileName: String,
    val bytes: Long,
    val sha256: String,
)

object LiteRtModelRegistry {

    private const val FILE_NAME = "litert-model-registry.txt"

    fun read(modelsDir: File): Map<String, LiteRtRegistryEntry> {
        val file = File(modelsDir, FILE_NAME)
        if (!file.isFile) return emptyMap()
        return file.readLines().mapNotNull { line ->
            val parts = line.split('\t')
            if (parts.size < 2) return@mapNotNull null
            val bytes = parts[1].toLongOrNull() ?: return@mapNotNull null
            if (parts[0].isBlank() || bytes <= 0L) return@mapNotNull null
            LiteRtRegistryEntry(parts[0], bytes, parts.getOrElse(2) { "" })
        }.associateBy { it.fileName }
    }

    fun record(modelsDir: File, entry: LiteRtRegistryEntry) {
        val all = read(modelsDir).toMutableMap()
        all[entry.fileName] = entry
        write(modelsDir, all)
    }

    /** Drops one row. Other downloaded models stay recorded. */
    fun remove(modelsDir: File, fileName: String) {
        val all = read(modelsDir).toMutableMap()
        if (all.remove(fileName) == null) return
        write(modelsDir, all)
    }

    /**
     * True when the file is the pinned object. A registry row written after a
     * checksum match wins. A file already on the phone at the pinned length is
     * accepted so the installed Qwen3 0.6B is not downloaded again. New
     * downloads still checksum before they are recorded.
     */
    fun isVerified(modelsDir: File, model: LiteRtChatCatalog.Model): Boolean {
        val file = File(modelsDir, model.fileName)
        if (!file.isFile || file.length() <= 0L) return false
        val recorded = read(modelsDir)[model.fileName]
        if (recorded != null && recorded.bytes == file.length()) {
            if (recorded.sha256.isBlank() || model.sha256.isBlank()) return true
            return recorded.sha256.equals(model.sha256, ignoreCase = true)
        }
        return model.exactBytes > 0L && file.length() == model.exactBytes
    }

    private fun write(modelsDir: File, entries: Map<String, LiteRtRegistryEntry>) {
        if (!modelsDir.exists()) modelsDir.mkdirs()
        val text = entries.values.joinToString(separator = "\n") { entry ->
            "${entry.fileName}\t${entry.bytes}\t${entry.sha256}"
        }
        val file = File(modelsDir, FILE_NAME)
        val temporary = File(modelsDir, "$FILE_NAME.tmp")
        temporary.writeText(text)
        if (file.exists() && !file.delete()) {
            temporary.delete()
            return
        }
        if (!temporary.renameTo(file)) {
            temporary.copyTo(file, overwrite = true)
            temporary.delete()
        }
    }
}
