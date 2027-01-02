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

    /**
     * One species article per scientific name, read from this archive alone.
     *
     * Photo identification calls this with the installed plant ZIM. The
     * archive does not have to appear in the library analysis sample first.
     * A hit counts only when its article title contains the full scientific
     * name. The species epithet is searched only as a fallback, and the
     * title must still contain the whole name.
     */
    fun candidateArticles(
        context: Context,
        libraryDir: File,
        archiveFile: File,
        scientificNames: List<String>,
    ): List<CandidateArticle> {
        val names = scientificNames
            .map { it.trim() }
            .filter { PlantArticleMatch.binomialTokens(it).size >= 2 }
            .distinctBy { it.lowercase() }
        if (names.isEmpty() || !archiveFile.isFile) return emptyList()
        try {
            ZimArchive.ensureLoaded(context.applicationContext)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return emptyList()
        } catch (_: LinkageError) {
            return emptyList()
        }
        return synchronized(archiveLock) {
            val archive = openCached(context, archiveFile) ?: return@synchronized emptyList()
            val relative = runCatching { LibraryFileAccess.relativePath(libraryDir, archiveFile) }
                .getOrDefault(archiveFile.name)
            names.mapNotNull { name ->
                readCandidate(context, archive, archiveFile, relative, name)
            }
        }
    }

    /**
     * One family article, such as Pontederiaceae, from this archive alone.
     * A species page that only mentions the family is not selected.
     */
    fun familyArticle(
        context: Context,
        libraryDir: File,
        archiveFile: File,
        familyName: String,
    ): CandidateArticle? {
        val family = familyName.trim()
        if (!PlantArticleMatch.isFamilyName(family) || !archiveFile.isFile) return null
        try {
            ZimArchive.ensureLoaded(context.applicationContext)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return null
        } catch (_: LinkageError) {
            return null
        }
        return synchronized(archiveLock) {
            val archive = openCached(context, archiveFile) ?: return@synchronized null
            val relative = runCatching { LibraryFileAccess.relativePath(libraryDir, archiveFile) }
                .getOrDefault(archiveFile.name)
            val hit = findFamilyHit(archive, family) ?: return@synchronized null
            articleFromHit(context, archive, archiveFile, relative, family, hit)
        }
    }

    /** Caller must hold [archiveLock]. */
    private fun readCandidate(
        context: Context,
        archive: ZimArchive,
        archiveFile: File,
        relativePath: String,
        scientificName: String,
    ): CandidateArticle? {
        val hit = findCandidateHit(archive, scientificName) ?: return null
        return articleFromHit(context, archive, archiveFile, relativePath, scientificName, hit)
    }

    /** Caller must hold [archiveLock]. */
    private fun articleFromHit(
        context: Context,
        archive: ZimArchive,
        archiveFile: File,
        relativePath: String,
        scientificName: String,
        hit: ZimHit,
    ): CandidateArticle? {
        val item = runCatching { archive.get(hit.path) }.getOrNull() ?: return null
        val bytes = articleBytes(archive, item) ?: return null
        val title = when {
            PlantArticleMatch.titleContainsName(item.title, scientificName) -> item.title.trim()
            PlantArticleMatch.titleContainsName(hit.title, scientificName) -> hit.title.trim()
            else -> return null
        }
        val plain = ZimText.plain(item.mime, bytes).take(CANDIDATE_ARTICLE_CHARS)
        if (plain.isBlank()) return null
        val aliases = PlantArticleMatch.aliases(title, plain, scientificName)
        val images = articleImageFiles(context, archive, hit.path, bytes)
        return CandidateArticle(
            candidate = scientificName,
            passage = ZimPassage(
                source = "${archiveFile.name} · $title",
                text = plain,
                archiveFile = archiveFile,
                articlePath = hit.path,
                imageFiles = images,
            ),
            aliases = aliases,
            relativePath = relativePath,
        )
    }

    /**
     * Full article when it fits in the heap cap. A larger article contributes
     * only its leading prefix. An empty result stays unavailable.
     * Caller must hold [archiveLock].
     */
    private fun articleBytes(archive: ZimArchive, item: ZimItem): ByteArray? {
        if (!item.tooLarge && item.bytes.isNotEmpty()) return item.bytes
        if (!item.tooLarge) return null
        val prefix = runCatching {
            archive.readPrefix(item.path, ZimArticleBudget.PREFIX_BYTES)
        }.getOrNull() ?: return null
        return prefix.bytes.takeIf { it.isNotEmpty() }
    }

    /** Caller must hold [archiveLock]. */
    private fun findCandidateHit(archive: ZimArchive, scientificName: String): ZimHit? {
        // Title-index prefixes first, including a few case and diacritic
        // forms. Full-text search stays the fallback for a title that does
        // not start with the scientific name, and it keeps the shared
        // 20-hit cap used by chat. An ambiguous full-text set matches nothing.
        val titled = resolveTitledHit(archive, titleHits(archive, scientificName), scientificName)
        if (titled != null) return titled
        val primary = resolveTitledHit(archive, searchHits(archive, scientificName), scientificName)
        if (primary != null) return primary
        val epithet = PlantArticleMatch.binomialTokens(scientificName).getOrNull(1)
            ?.takeIf { it.length >= 4 }
            ?: return null
        return resolveTitledHit(archive, searchHits(archive, epithet), scientificName)
    }

    /** Caller must hold [archiveLock]. */
    private fun findFamilyHit(archive: ZimArchive, family: String): ZimHit? {
        val titled = resolveTitledHit(archive, titleHits(archive, PlantArticleMatch.familyLookupPrefixes(family)), family)
        if (titled != null) return titled
        return resolveTitledHit(archive, searchHits(archive, family), family)
    }

    /**
     * Prefers a search hit whose own title matches. When libzim leaves the
     * title blank, the article item title is checked for a few of those hits.
     * The chosen hit keeps that title.
     */
    private fun resolveTitledHit(archive: ZimArchive, hits: List<ZimHit>, scientificName: String): ZimHit? {
        val enriched = ArrayList<ZimHit>(hits.size)
        var blankLookups = 0
        for (hit in hits) {
            if (hit.title.isNotBlank()) {
                enriched += hit
                continue
            }
            if (blankLookups >= BLANK_TITLE_LOOKUPS) continue
            blankLookups++
            val item = runCatching { archive.get(hit.path) }.getOrNull() ?: continue
            val title = item.title.trim()
            if (title.isNotEmpty()) enriched += hit.copy(title = title)
        }
        return PlantArticleMatch.bestHit(enriched, scientificName)
    }

    private fun titleHits(archive: ZimArchive, scientificName: String): List<ZimHit> =
        titleHits(archive, PlantArticleMatch.titleLookupPrefixes(scientificName))

    private fun titleHits(archive: ZimArchive, prefixes: List<String>): List<ZimHit> {
        val seen = HashSet<String>()
        val hits = ArrayList<ZimHit>()
        for (prefix in prefixes) {
            val found = try {
                archive.findByTitle(prefix, TITLE_LOOKUP_LIMIT)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
            for (hit in found) {
                if (seen.add(hit.path)) hits += hit
            }
        }
        return hits
    }

    private fun searchHits(archive: ZimArchive, query: String): List<ZimHit> =
        try {
            // nativeSearch keeps at most 20 hits.
            archive.search(query, CANDIDATE_SEARCH_LIMIT).orEmpty()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }

    /** A plant-archive article kept with the scientific name that selected it. */
    data class CandidateArticle(
        val candidate: String,
        val passage: ZimPassage,
        val aliases: List<String>,
        val relativePath: String,
    )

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
    private const val CANDIDATE_ARTICLE_CHARS = 8_000
    private const val CANDIDATE_SEARCH_LIMIT = 20
    private const val TITLE_LOOKUP_LIMIT = 8
    private const val BLANK_TITLE_LOOKUPS = 8
}
