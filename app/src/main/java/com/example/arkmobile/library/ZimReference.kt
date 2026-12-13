package com.example.arkmobile.library

import android.content.Context
import kotlinx.coroutines.CancellationException
import java.io.File

/**
 * Finds a short article excerpt in the library for the local chat model.
 * Uses the same [ZimArchive] the reader uses.
 *
 * Opening a ZIM archive is expensive (libzim maps the whole file), and chat
 * retrieval asks several questions in a row. A small LRU keeps the most
 * recently used handles open so a follow-up question does not reopen the
 * same archives; a cached handle is discarded when the file changes.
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
        val files = archiveFiles(libraryDir)
        if (files.isEmpty()) return null
        return synchronized(archiveLock) {
            ZimArchive.ensureLoaded(context.applicationContext)
            for (file in files) {
                val archive = openCached(context, file) ?: continue
                try {
                    val hit = archive.search(query, 1)?.firstOrNull() ?: continue
                    val item = archive.get(hit.path) ?: continue
                    if (item.tooLarge) continue
                    val plain = ZimText.plain(item.mime, item.bytes).take(700)
                    if (plain.isBlank()) continue
                    val title = hit.title.ifBlank { item.title }.ifBlank { file.nameWithoutExtension }
                    return@synchronized Excerpt("${file.name} · $title", plain)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    continue
                }
            }
            null
        }
    }

    /** Newest ZIM archives, bounded so a single question never fans out over the whole library. */
    fun archiveFiles(libraryDir: File, limit: Int = MAX_SEARCH_ARCHIVES): List<File> {
        if (!libraryDir.isDirectory || limit <= 0) return emptyList()
        return libraryDir.walkTopDown()
            .onEnter { dir -> dir.name != "databases" && dir.name != "extracted" }
            .filter { it.isFile && it.extension.equals("zim", ignoreCase = true) }
            .sortedByDescending { it.lastModified() }
            .take(limit)
            .toList()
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
    ): List<ZimPassage> = passages(context, archiveFiles(libraryDir), terms, limit)

    /** Same as [passages], but with archives already discovered by the caller. */
    fun passages(
        context: Context,
        archives: List<File>,
        terms: List<String>,
        limit: Int = 3,
    ): List<ZimPassage> {
        val queries = terms.map { it.trim() }.filter { it.length >= 3 }.distinct().take(5)
        if (queries.isEmpty() || archives.isEmpty() || limit <= 0) return emptyList()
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
        var searches = 0
        synchronized(archiveLock) {
            for (file in archives) {
                if (found.size >= limit) break
                val archive = openCached(context, file) ?: continue
                // Stop after the first useful article per archive: additional
                // queries mostly re-rank the same index and widen fan-out.
                for (query in queries) {
                    if (found.size >= limit || searches >= MAX_SEARCHES) break
                    searches += 1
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
                    break
                }
            }
        }
        return found
    }

    /**
     * Articles whose *title* contains one of [terms], found by searching each
     * term on its own. libzim's BM25 ranks long articles that merely mention a
     * term above the article actually named after it, so a general question
     * like "how do I purify water" used to quote a plant article instead of
     * "Purified water". Title hits are the strongest signal available.
     */
    fun titlePassages(
        context: Context,
        archives: List<File>,
        terms: List<String>,
        limit: Int = 2,
    ): List<ZimPassage> {
        val queries = terms.map { it.trim() }.filter { it.length >= 3 }.distinct().take(4)
        if (queries.isEmpty() || archives.isEmpty() || limit <= 0) return emptyList()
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
        val seen = mutableSetOf<String>()
        var searches = 0
        synchronized(archiveLock) {
            for (file in archives) {
                if (found.size >= limit) break
                val archive = openCached(context, file) ?: continue
                for (query in queries) {
                    if (found.size >= limit || searches >= MAX_SEARCHES) break
                    searches += 1
                    val hits = try {
                        archive.search(query, 32)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    } ?: continue
                    for (hit in hits) {
                        if (!hit.title.lowercase().contains(query.lowercase())) continue
                        if (!seen.add("${file.absolutePath}|${hit.path}")) continue
                        val item = archive.get(hit.path) ?: break
                        if (item.tooLarge) continue
                        val plain = ZimText.plain(item.mime, item.bytes).take(8_000)
                        if (plain.isBlank()) continue
                        val images = articleImageFiles(context, archive, hit.path, item.bytes)
                        found += ZimPassage(
                            "${file.name} · ${hit.title.ifBlank { item.title }}",
                            plain,
                            file,
                            hit.path,
                            images,
                        )
                        break
                    }
                }
            }
        }
        return found
    }

    // ------------------------------------------------------------------
    // Open-handle LRU. All access is serialized: the archive methods are
    // synchronized individually, but eviction must not close an archive
    // while another thread is searching it.
    // ------------------------------------------------------------------

    private data class CachedArchive(
        val archive: ZimArchive,
        val length: Long,
        val lastModified: Long,
    )

    private val archiveLock = Any()

    private val archiveCache = object : LinkedHashMap<String, CachedArchive>(
        MAX_OPEN_ARCHIVES + 1,
        0.75f,
        true,
    ) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedArchive>): Boolean {
            if (size <= MAX_OPEN_ARCHIVES) return false
            runCatching { eldest.value.archive.close() }
            return true
        }
    }

    /** Caller must hold [archiveLock]. Returns null when the file cannot be opened. */
    private fun openCached(context: Context, file: File): ZimArchive? {
        val key = runCatching { file.canonicalPath }.getOrDefault(file.absolutePath)
        val length = file.length()
        val lastModified = file.lastModified()
        val cached = archiveCache[key]
        if (cached != null && cached.length == length && cached.lastModified == lastModified) {
            return cached.archive
        }
        if (cached != null) {
            runCatching { cached.archive.close() }
            archiveCache.remove(key)
        }
        val opened = try {
            ZimArchive.open(context, file)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return null
        } catch (_: LinkageError) {
            return null
        }
        archiveCache[key] = CachedArchive(opened, length, lastModified)
        return opened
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
    private const val MAX_OPEN_ARCHIVES = 3
    private const val MAX_SEARCH_ARCHIVES = 4
    private const val MAX_SEARCHES = 16
}
