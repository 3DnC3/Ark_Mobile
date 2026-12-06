package com.example.arkmobile.library

import android.content.Context
import kotlinx.coroutines.CancellationException
import java.io.File

/**
 * Finds a short article excerpt in the library for the local chat model.
 * Uses the same [ZimArchive] the reader uses.
 */
object ZimReference {
    data class Excerpt(val source: String, val text: String)

    fun excerpt(context: Context, libraryDir: File, question: String): Excerpt? {
        val query = question.trim()
        if (query.length < 3 || !libraryDir.isDirectory) return null
        val files = libraryDir.walkTopDown()
            .onEnter { dir -> dir.name != "databases" && dir.name != "extracted" }
            .filter { it.isFile && it.extension.equals("zim", ignoreCase = true) }
            .toList()
            .sortedByDescending { it.lastModified() }
            .take(8)
        if (files.isEmpty()) return null
        ZimArchive.ensureLoaded(context.applicationContext)
        for (file in files) {
            val archive = try {
                ZimArchive.open(context, file)
            } catch (_: Exception) {
                continue
            }
            try {
                val hit = archive.search(query, 1)?.firstOrNull() ?: continue
                val item = archive.get(hit.path) ?: continue
                if (item.tooLarge) continue
                val plain = ZimText.plain(item.mime, item.bytes).take(700)
                if (plain.isBlank()) continue
                val title = hit.title.ifBlank { item.title }.ifBlank { file.nameWithoutExtension }
                return Excerpt("${file.name} · $title", plain)
            } finally {
                archive.close()
            }
        }
        return null
    }

    /**
     * One short plain-text passage per matching archive entry.
     * An empty list means nothing matched or the archive library could not be opened.
     */
    fun passages(
        context: Context,
        libraryDir: File,
        terms: List<String>,
        limit: Int = 3,
    ): List<Pair<String, String>> {
        val queries = terms.map { it.trim() }.filter { it.length >= 3 }.distinct().take(5)
        if (queries.isEmpty() || !libraryDir.isDirectory || limit <= 0) return emptyList()
        val files = libraryDir.walkTopDown()
            .onEnter { dir -> dir.name != "databases" && dir.name != "extracted" }
            .filter { it.isFile && it.extension.equals("zim", ignoreCase = true) }
            .toList()
            .sortedByDescending { it.lastModified() }
            .take(8)
        if (files.isEmpty()) return emptyList()
        try {
            ZimArchive.ensureLoaded(context.applicationContext)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return emptyList()
        } catch (_: LinkageError) {
            return emptyList()
        }
        val found = mutableListOf<Pair<String, String>>()
        for (file in files) {
            if (found.size >= limit) break
            val archive = try {
                ZimArchive.open(context, file)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                continue
            } catch (_: LinkageError) {
                return found
            }
            try {
                for (query in queries) {
                    if (found.size >= limit) break
                    val hit = try {
                        archive.search(query, 1)?.firstOrNull()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    } ?: continue
                    val item = archive.get(hit.path) ?: continue
                    if (item.tooLarge) continue
                    val plain = ZimText.plain(item.mime, item.bytes).take(8_000)
                    if (plain.isBlank()) continue
                    val title = hit.title.ifBlank { item.title }.ifBlank { file.nameWithoutExtension }
                    found += "${file.name} · $title" to plain
                }
            } finally {
                archive.close()
            }
        }
        return found
    }
}
