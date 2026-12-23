package com.example.arkmobile.notepad

import org.json.JSONObject
import java.io.File
import java.io.InputStream

data class NoteFile(
    val name: String,
    val title: String,
    val modifiedMs: Long,
    val file: File,
)

/**
 * Plain-text note storage: one `.txt` file per note under the app's files
 * directory, with an explicit per-note title kept in `index.json`. When no
 * title was entered, the title defaults to the first five words of the
 * note. Writes are atomic (temp file + rename) so an interrupted save
 * never truncates a note.
 */
class NotepadStore(private val directory: File) {

    private val lock = Any()
    private val indexFile: File get() = File(directory, INDEX_NAME)

    fun list(): List<NoteFile> {
        if (!directory.isDirectory) return emptyList()
        val titles = synchronized(lock) { readTitles() }
        return directory.listFiles()
            .orEmpty()
            .filter { it.isFile && it.name.endsWith(".txt", ignoreCase = true) && !it.name.endsWith(".tmp") }
            .map { file ->
                NoteFile(
                    name = file.name,
                    title = titles[file.name]?.takeIf { it.isNotBlank() } ?: legacyDefaultTitle(file),
                    modifiedMs = file.lastModified(),
                    file = file,
                )
            }
            .sortedByDescending { it.modifiedMs }
    }

    fun read(name: String): String {
        val file = safeFile(name) ?: return ""
        if (!file.isFile) return ""
        return file.readText(Charsets.UTF_8)
    }

    /**
     * Saves [text] under [title]; creates a new note file when [name] is
     * null. A blank [title] falls back to the first five words of [text].
     */
    fun save(name: String?, text: String, title: String = ""): NoteFile {
        directory.mkdirs()
        val effectiveTitle = title.trim().ifBlank { NotepadText.defaultTitle(text) }
        return synchronized(lock) {
            val target = name?.let { safeFile(it) }
                ?: File(directory, "note-${System.currentTimeMillis()}.txt")
            val temp = File(directory, target.name + ".tmp")
            temp.writeText(text, Charsets.UTF_8)
            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = true)
                temp.delete()
            }
            val titles = readTitles()
            titles[target.name] = effectiveTitle
            writeTitles(titles)
            NoteFile(
                name = target.name,
                title = effectiveTitle,
                modifiedMs = target.lastModified().takeIf { it > 0L } ?: System.currentTimeMillis(),
                file = target,
            )
        }
    }

    fun delete(name: String): Boolean = synchronized(lock) {
        val file = safeFile(name) ?: return@synchronized false
        val deleted = !file.exists() || file.delete()
        if (deleted) {
            attachmentsDirectory(name)?.deleteRecursively()
            val titles = readTitles()
            if (titles.remove(file.name) != null) writeTitles(titles)
        }
        deleted
    }

    /** Image files saved beside this note. The note text file stays plain text. */
    fun listAttachments(name: String): List<File> = synchronized(lock) {
        val dir = attachmentsDirectory(name) ?: return emptyList()
        if (!dir.isDirectory) return emptyList()
        dir.listFiles()
            .orEmpty()
            .filter { it.isFile && isImageFile(it) }
            .sortedBy { it.name }
    }

    fun addAttachment(name: String, source: File): File? {
        if (!source.isFile) return null
        return source.inputStream().use { input ->
            addAttachment(name, input, source.extension.ifBlank { "jpg" })
        }
    }

    fun addAttachment(name: String, input: InputStream, extension: String): File? = synchronized(lock) {
        val note = safeFile(name) ?: return null
        if (!note.isFile) return null
        val dir = attachmentsDirectory(name) ?: return null
        dir.mkdirs()
        val dest = File(
            dir,
            "photo-${System.currentTimeMillis()}-${dir.list()?.size ?: 0}.${cleanExtension(extension)}",
        )
        try {
            dest.outputStream().use { output -> input.copyTo(output) }
            if (dest.length() <= 0L) {
                dest.delete()
                null
            } else {
                dest
            }
        } catch (_: Exception) {
            dest.delete()
            null
        }
    }

    private fun readTitles(): MutableMap<String, String> {
        if (!indexFile.isFile) return mutableMapOf()
        return runCatching {
            val root = JSONObject(indexFile.readText(Charsets.UTF_8))
            val map = mutableMapOf<String, String>()
            for (key in root.keys()) {
                map[key] = root.optString(key)
            }
            map
        }.getOrDefault(mutableMapOf())
    }

    private fun writeTitles(titles: Map<String, String>) {
        directory.mkdirs()
        val temp = File(directory, "$INDEX_NAME.tmp")
        val root = JSONObject()
        for ((name, title) in titles) root.put(name, title)
        temp.writeText(root.toString(), Charsets.UTF_8)
        if (!temp.renameTo(indexFile)) {
            temp.copyTo(indexFile, overwrite = true)
            temp.delete()
        }
    }

    /** Default title for notes saved before titles existed: first five words. */
    private fun legacyDefaultTitle(file: File): String = runCatching {
        file.bufferedReader(Charsets.UTF_8).use { reader ->
            val collected = StringBuilder()
            var line = reader.readLine()
            while (line != null && NotepadText.wordCount(collected.toString()) < 5) {
                collected.append(line).append('\n')
                line = reader.readLine()
            }
            NotepadText.defaultTitle(collected.toString())
        }
    }.getOrDefault("Untitled note")

    private fun safeFile(name: String): File? {
        val base = name.substringAfterLast('/').substringAfterLast('\\')
        if (base.isBlank() || base == "." || base == "..") return null
        return File(directory, base)
    }

    private fun attachmentsDirectory(name: String): File? {
        val note = safeFile(name) ?: return null
        if (!note.name.lowercase().endsWith(".txt")) return null
        val key = note.name.dropLast(4)
        if (key.isBlank()) return null
        return File(directory, "attachments/$key")
    }

    private fun isImageFile(file: File): Boolean {
        val lower = file.name.lowercase()
        return lower.endsWith(".jpg") ||
            lower.endsWith(".jpeg") ||
            lower.endsWith(".png") ||
            lower.endsWith(".webp") ||
            lower.endsWith(".gif") ||
            lower.endsWith(".heic") ||
            lower.endsWith(".heif")
    }

    private fun cleanExtension(extension: String): String {
        val raw = extension.lowercase().substringAfterLast('.').filter { it.isLetterOrDigit() }
        return if (raw.length in 1..5) raw else "jpg"
    }

    companion object {
        const val INDEX_NAME = "index.json"
    }
}

/** Pure text helpers behind the notepad tools (word count, find, replace). */
object NotepadText {

    /** Default note title when none was entered: the first five words. */
    fun defaultTitle(text: String): String =
        text.split(Regex("\\s+")).filter { it.isNotBlank() }.take(5).joinToString(" ")
            .ifBlank { "Untitled note" }

    fun wordCount(text: String): Int =
        text.split(Regex("\\s+")).count { it.isNotBlank() }

    /** Start/end ranges of every non-overlapping match of [query]. */
    fun findMatches(text: String, query: String, ignoreCase: Boolean = true): List<IntRange> {
        if (query.isBlank()) return emptyList()
        val matches = mutableListOf<IntRange>()
        var from = 0
        while (from < text.length) {
            val index = text.indexOf(query, from, ignoreCase)
            if (index < 0) break
            matches += index until (index + query.length)
            from = index + query.length
        }
        return matches
    }

    fun replaceAll(text: String, query: String, replacement: String, ignoreCase: Boolean = true): String {
        if (query.isBlank()) return text
        val matches = findMatches(text, query, ignoreCase)
        if (matches.isEmpty()) return text
        val out = StringBuilder(text.length)
        var cursor = 0
        for (match in matches) {
            out.append(text, cursor, match.first)
            out.append(replacement)
            cursor = match.last + 1
        }
        out.append(text, cursor, text.length)
        return out.toString()
    }
}
