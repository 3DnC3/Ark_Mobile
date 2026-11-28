package com.example.arkmobile

import android.content.Context
import java.io.File
import java.io.InputStreamReader

/**
 * Labels a captured photo on device and compares those labels with extracted library text.
 */
class OfflineIdentify(context: Context) {

    private val storage = LibraryStorageManager(context)
    private val labeler = PhotoLabeler()

    suspend fun identify(photoPath: String): String {
        val photo = File(photoPath)
        if (!photo.isFile || photo.length() == 0L) {
            return "The photo could not be read. Take another picture."
        }
        val labels = try {
            labeler.label(photoPath)
        } catch (_: Exception) {
            emptyList()
        }
        val passages = loadPassages()
        val terms = LibraryIdentifySearch.usefulLabels(labels)
        val hits = LibraryIdentifySearch.search(passages, terms)
        return LibraryIdentifySearch.report(
            labels = labels,
            hits = hits,
            libraryHasText = passages.any { it.text.isNotBlank() },
            labelingFailed = labels.isEmpty(),
        )
    }

    private fun loadPassages(): List<LibraryPassage> {
        val files = mutableListOf<File>()
        storage.extractedDir.listFiles()?.filter { it.isFile && it.name.endsWith(".extracted.txt") }?.let {
            files += it
        }
        storage.documentsDir.listFiles()?.filter { file ->
            file.isFile && (file.extension.equals("txt", true) || file.extension.equals("md", true))
        }?.let { files += it }
        return files.take(MAX_FILES).map { file ->
            LibraryPassage(file.name, readLimited(file))
        }
    }

    private fun readLimited(file: File): String {
        return file.inputStream().use { input ->
            val reader = InputStreamReader(input, Charsets.UTF_8)
            val buffer = CharArray(8_192)
            val text = StringBuilder()
            while (text.length < MAX_CHARS) {
                val count = reader.read(buffer)
                if (count < 0) break
                val room = MAX_CHARS - text.length
                text.append(buffer, 0, minOf(count, room))
            }
            text.toString()
        }
    }

    private companion object {
        const val MAX_FILES = 20
        const val MAX_CHARS = 400_000
    }
}
