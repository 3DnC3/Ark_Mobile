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

    /** A searched passage plus everything needed to open its article. */
    data class ZimPassage(
        val source: String,
        val text: String,
        val archiveFile: File,
        val articlePath: String,
        /** First displayable article images, saved to cache files. */
        val imageFiles: List<File> = emptyList(),
    )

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
    ): List<ZimPassage> {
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
        val found = mutableListOf<ZimPassage>()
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
                    val images = articleImageFiles(context, archive, hit.path, item.bytes)
                    found += ZimPassage("${file.name} · $title", plain, file, hit.path, images)
                }
            } finally {
                archive.close()
            }
        }
        return found
    }

    /**
     * Extracts the first displayable raster image referenced by an article
     * (already-open archive), writing it to the app cache for display.
     * Best-effort: any failure simply yields no image.
     */
    private fun articleImageFiles(
        context: Context,
        archive: ZimArchive,
        articlePath: String,
        articleBytes: ByteArray,
        maxImages: Int = 1,
    ): List<File> {
        val out = mutableListOf<File>()
        val seen = mutableSetOf<String>()
        val sources = ZimImageParsing.extractImageSources(articleBytes)
        com.example.arkmobile.identify.IdentifyLog.write(
            context,
            "articleImages path=$articlePath htmlBytes=${articleBytes.size} sources=${sources.size} " +
                sources.take(8).map { it.take(90) },
        )
        for (src in sources) {
            if (out.size >= maxImages) break
            val resolved = ZimImageParsing.resolveImagePath(articlePath, src) ?: continue
            if (!seen.add(resolved)) continue
            val image = runCatching { archive.get(resolved) }.getOrNull() ?: continue
            com.example.arkmobile.identify.IdentifyLog.write(
                context,
                "candidate $resolved mime=${image.mime} size=${image.bytes.size} tooLarge=${image.tooLarge}",
            )
            if (image.tooLarge || image.bytes.isEmpty() || image.bytes.size > MAX_IMAGE_BYTES) continue
            if (!ZimImageParsing.isDisplayableImageMime(image.mime)) continue
            val dir = File(context.applicationContext.cacheDir, "chat-images").apply { mkdirs() }
            val name = "zim_${resolved.hashCode() and 0x7fffffff}.${ZimImageParsing.extensionForMime(image.mime)}"
            val target = File(dir, name)
            runCatching {
                if (!target.isFile || target.length() != image.bytes.size.toLong()) {
                    target.writeBytes(image.bytes)
                }
            }.onSuccess { if (target.isFile && target.length() > 0L) out += target }
        }
        return out
    }

    private const val MAX_IMAGE_BYTES = 2_000_000
}
