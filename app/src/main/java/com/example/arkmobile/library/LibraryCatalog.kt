package com.example.arkmobile.library

import java.io.File
import kotlin.math.round

data class CatalogEntry(
    val id: String,
    val filename: String,
    val relativePath: String,
    val extension: String,
    val sizeBytes: Long,
    val sizeGB: Double,
    val category: String,
    val downloadUrl: String?,
)

/**
 * Reads and writes library_catalog.json without dropping entries already in the file.
 * A file is added only after it is in its final location.
 */
object LibraryCatalog {

    internal val lock = Any()

    fun pathKey(path: String): String = path.replace('\\', '/').trim('/')

    fun sizeGb(bytes: Long): Double {
        val gb = bytes.toDouble() / (1024.0 * 1024.0 * 1024.0)
        return round(gb * 1000.0) / 1000.0
    }

    fun parse(json: String): List<CatalogEntry> {
        val array = JsonLite.parse(json) as? List<*>
            ?: throw IllegalArgumentException("The library catalog is not a list.")
        return array.map { raw ->
            val item = raw as? Map<*, *>
                ?: throw IllegalArgumentException("A catalog entry is not an object.")
            CatalogEntry(
                id = item.string("id"),
                filename = item.string("filename"),
                relativePath = item.string("relativePath"),
                extension = item.string("extension"),
                sizeBytes = item.long("sizeBytes"),
                sizeGB = item.double("sizeGB"),
                category = item.string("category"),
                downloadUrl = item["downloadUrl"] as? String,
            )
        }
    }

    fun toJson(entries: List<CatalogEntry>): String {
        val body = entries.joinToString(",\n") { entry ->
            """
            |  {
            |    "id": ${JsonLite.quote(entry.id)},
            |    "filename": ${JsonLite.quote(entry.filename)},
            |    "relativePath": ${JsonLite.quote(entry.relativePath)},
            |    "extension": ${JsonLite.quote(entry.extension)},
            |    "sizeBytes": ${entry.sizeBytes},
            |    "sizeGB": ${entry.sizeGB},
            |    "category": ${JsonLite.quote(entry.category)},
            |    "downloadUrl": ${entry.downloadUrl?.let(JsonLite::quote) ?: "null"}
            |  }
            """.trimMargin()
        }
        return if (body.isEmpty()) "[]" else "[\n$body\n]"
    }

    private fun Map<*, *>.string(key: String): String = this[key] as? String
        ?: throw IllegalArgumentException("Catalog field $key is missing.")

    private fun Map<*, *>.long(key: String): Long = when (val value = this[key]) {
        is Long -> value
        is Int -> value.toLong()
        is Double -> value.toLong()
        else -> throw IllegalArgumentException("Catalog field $key is missing.")
    }

    private fun Map<*, *>.double(key: String): Double = when (val value = this[key]) {
        is Double -> value
        is Long -> value.toDouble()
        is Int -> value.toDouble()
        else -> throw IllegalArgumentException("Catalog field $key is missing.")
    }

    fun read(catalogFile: File): List<CatalogEntry> {
        if (!catalogFile.isFile) return emptyList()
        return parse(catalogFile.readText())
    }

    /**
     * Moves a finished partial file into the library and records it.
     * Returns an error message, or null when the catalog was updated.
     */
    fun install(
        catalogFile: File,
        partial: File,
        destination: File,
        entry: CatalogEntry,
    ): String? = synchronized(lock) {
        val existing = try {
            read(catalogFile)
        } catch (e: Exception) {
            return@synchronized "The library catalog could not be read. The download was not added."
        }
        val listed = existing.indexOfFirst { it.relativePath == entry.relativePath }
        if (destination.exists()) {
            if (partial.canonicalFile != destination.canonicalFile) partial.delete()
            if (listed >= 0) return@synchronized "That file is already in the library."
            return@synchronized writeEntry(catalogFile, existing, -1, entry, destination.length())
        }
        if (!partial.isFile || partial.length() <= 0L) {
            return@synchronized "The download did not produce a file."
        }
        destination.parentFile?.mkdirs()
        if (!partial.renameTo(destination)) {
            partial.inputStream().use { input ->
                destination.outputStream().use { output -> input.copyTo(output, 8192) }
            }
            if (destination.length() != partial.length()) {
                destination.delete()
                return@synchronized "The file could not be moved into the library."
            }
            partial.delete()
        }
        return@synchronized writeEntry(catalogFile, existing, listed, entry, destination.length())
    }

    /**
     * Installs [partial] as [destination], replacing any catalog rows and
     * files in [replacedRelativePaths]/[replacedFiles] (e.g. a lower Wikipedia
     * tier). The replaced files are deleted only after the new file is in
     * place and the catalog has been updated; if the catalog write fails the
     * new file is moved back to [partial] and the replaced files are left
     * untouched, so a working archive is never lost to a failed install.
     * Returns an error message, or null on success.
     */
    fun installReplacing(
        catalogFile: File,
        partial: File,
        destination: File,
        entry: CatalogEntry,
        replacedRelativePaths: Set<String>,
        replacedFiles: List<File>,
        replaceDestination: Boolean = false,
    ): String? = synchronized(lock) {
        val existing = try {
            read(catalogFile)
        } catch (e: Exception) {
            return@synchronized "The library catalog could not be read. The download was not added."
        }
        val replacedKeys = replacedRelativePaths.map { pathKey(it) }.toSet()
        if (destination.exists() && !replaceDestination) {
            if (partial.canonicalFile != destination.canonicalFile) partial.delete()
            if (entry.sizeBytes > 0L && destination.length() != entry.sizeBytes) {
                return@synchronized "That file is already in the library with a different size."
            }
            val updated = buildUpdated(existing, entry, destination.length(), replacedKeys)
            val error = try {
                writeAtomically(catalogFile, updated)
                null
            } catch (e: Exception) {
                "The file is on the device, but the library catalog could not be updated."
            }
            if (error != null) return@synchronized error
            replacedFiles.forEach { it.delete() }
            return@synchronized null
        }
        if (!partial.isFile || partial.length() <= 0L) {
            return@synchronized "The download did not produce a file."
        }
        destination.parentFile?.mkdirs()
        var backup: File? = null
        if (destination.exists()) {
            // Updated edition: set the working file aside until the new
            // file is in place and the catalog has been updated.
            val aside = File(destination.parentFile, destination.name + ".previous")
            aside.delete()
            if (!destination.renameTo(aside)) {
                return@synchronized "The existing file could not be set aside for replacement."
            }
            backup = aside
        }
        fun restoreBackup() {
            val aside = backup ?: return
            if (aside.isFile && !destination.exists()) aside.renameTo(destination)
        }
        val moved = partial.renameTo(destination) || run {
            val staging = File(destination.parentFile, destination.name + ".installing")
            staging.delete()
            val copied = runCatching {
                partial.inputStream().use { input ->
                    staging.outputStream().use { output -> input.copyTo(output, 8192) }
                }
            }.isSuccess
            if (copied && staging.length() == partial.length() && staging.renameTo(destination)) {
                partial.delete()
                true
            } else {
                staging.delete()
                false
            }
        }
        if (!moved) {
            restoreBackup()
            return@synchronized "The file could not be moved into the library."
        }
        val updated = buildUpdated(existing, entry, destination.length(), replacedKeys)
        try {
            writeAtomically(catalogFile, updated)
        } catch (e: Exception) {
            if (!destination.renameTo(partial)) {
                runCatching {
                    destination.inputStream().use { input ->
                        partial.outputStream().use { output -> input.copyTo(output, 8192) }
                    }
                    if (partial.length() == destination.length()) destination.delete()
                }
            }
            if (backup != null && destination.exists()) destination.delete()
            restoreBackup()
            return@synchronized "The file is on the device, but the library catalog could not be updated."
        }
        backup?.delete()
        replacedFiles.forEach { it.delete() }
        null
    }

    private fun buildUpdated(
        existing: List<CatalogEntry>,
        entry: CatalogEntry,
        destinationBytes: Long,
        replacedKeys: Set<String>,
    ): List<CatalogEntry> {
        val recorded = entry.copy(sizeBytes = destinationBytes, sizeGB = sizeGb(destinationBytes))
        val kept = existing.filter {
            pathKey(it.relativePath) !in replacedKeys && it.relativePath != entry.relativePath
        }
        return kept + recorded
    }

    private fun writeEntry(
        catalogFile: File,
        existing: List<CatalogEntry>,
        listed: Int,
        entry: CatalogEntry,
        bytes: Long,
    ): String? {
        val recorded = entry.copy(
            filename = entry.filename,
            sizeBytes = bytes,
            sizeGB = sizeGb(bytes),
        )
        val updated = if (listed >= 0) {
            existing.toMutableList().also { it[listed] = recorded }
        } else {
            existing + recorded
        }
        return try {
            writeAtomically(catalogFile, updated)
            null
        } catch (e: Exception) {
            "The file is on the device, but the library catalog could not be updated."
        }
    }

    /**
     * Drops catalog rows whose path matches [pathKeys].
     * Returns an error message, or null when the catalog was left consistent.
     * A missing catalog is left alone.
     */
    fun remove(catalogFile: File, pathKeys: Set<String>): String? = synchronized(lock) {
        if (!catalogFile.isFile || pathKeys.isEmpty()) return@synchronized null
        val existing = try {
            read(catalogFile)
        } catch (e: Exception) {
            return@synchronized "The library catalog could not be read. Nothing was deleted."
        }
        val kept = existing.filter { pathKey(it.relativePath) !in pathKeys }
        if (kept.size == existing.size) return@synchronized null
        return@synchronized try {
            writeAtomically(catalogFile, kept)
            null
        } catch (e: Exception) {
            "The library catalog could not be updated. Nothing was deleted."
        }
    }

    /**
     * Points catalog rows that lived under [from] at [to] after a move or rename.
     * Rows that land outside [libraryDir] are dropped. A missing catalog is left alone.
     */
    fun rewriteMoved(catalogFile: File, libraryDir: File, from: File, to: File): String? = synchronized(lock) {
        if (!catalogFile.isFile) return@synchronized null
        val root = libraryDir.canonicalFile
        val source = from.canonicalFile
        val destination = to.canonicalFile
        val existing = try {
            read(catalogFile)
        } catch (e: Exception) {
            return@synchronized "The item moved, but the library catalog could not be read."
        }
        var changed = false
        val updated = existing.mapNotNull { entry ->
            val located = resolve(root, entry.relativePath).canonicalFile
            if (located != source && !LibraryPaths.isInside(source, located)) return@mapNotNull entry
            changed = true
            val relocated = if (located == source) {
                destination
            } else {
                File(destination, located.relativeTo(source).path)
            }
            if (relocated != root && !LibraryPaths.isInside(root, relocated)) return@mapNotNull null
            val relative = relocated.relativeTo(root).path.replace('/', '\\')
            entry.copy(
                filename = relocated.name,
                relativePath = relative,
                category = LibraryPaths.categoryId(relative) ?: entry.category,
            )
        }
        if (!changed) return@synchronized null
        return@synchronized try {
            writeAtomically(catalogFile, updated)
            null
        } catch (e: Exception) {
            "The item moved, but the library catalog could not be updated."
        }
    }

    private fun resolve(libraryDir: File, relativePath: String): File {
        val parts = relativePath.split('\\', '/').filter { it.isNotBlank() }
        return parts.fold(libraryDir) { parent, name -> File(parent, name) }
    }

    fun writeAtomically(catalogFile: File, entries: List<CatalogEntry>) {
        catalogFile.parentFile?.mkdirs()
        val tmp = File(catalogFile.parentFile, catalogFile.name + ".tmp")
        tmp.writeText(toJson(entries))
        if (catalogFile.exists() && !catalogFile.delete()) {
            throw IllegalStateException("The library catalog could not be replaced.")
        }
        if (!tmp.renameTo(catalogFile)) {
            tmp.copyTo(catalogFile, overwrite = true)
            tmp.delete()
        }
    }
}
