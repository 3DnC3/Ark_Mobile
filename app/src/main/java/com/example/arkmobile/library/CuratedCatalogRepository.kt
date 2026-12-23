package com.example.arkmobile.library

import kotlinx.coroutines.*
import java.io.File

/**
 * Repository for managing, caching, and persisting curated ZIM catalog results.
 * Caches resolved entries in JSON under `04_CATALOG/curated_catalog.json` to survive
 * activity recreation, app restarts, and device reboots without repeating HEAD checks.
 */
object CuratedCatalogRepository {

    private const val CATALOG_FILENAME = "04_CATALOG/curated_catalog.json"
    private const val CACHE_TTL_MS = 24 * 60 * 60 * 1000L // 24 hours

    private val repositoryScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var activeRefreshJob: Deferred<List<ResolvedCurated>>? = null

    fun getCacheFile(libraryDir: File): File = File(libraryDir, CATALOG_FILENAME)

    /**
     * Loads persisted curated entries if present and valid.
     */
    fun loadCached(libraryDir: File): List<ResolvedCurated>? {
        val file = getCacheFile(libraryDir)
        if (!file.isFile) return null
        return try {
            val json = file.readText(Charsets.UTF_8)
            val parsed = JsonLite.parse(json) as? Map<*, *> ?: return null
            val rawEntries = parsed["entries"] as? List<*> ?: return null

            val entries = rawEntries.mapNotNull { raw ->
                val map = raw as? Map<*, *> ?: return@mapNotNull null
                val entryMap = map["entry"] as? Map<*, *> ?: return@mapNotNull null
                val zim = CuratedZim(
                    title = entryMap["title"] as? String ?: return@mapNotNull null,
                    url = entryMap["url"] as? String ?: return@mapNotNull null,
                    category = entryMap["category"] as? String ?: "",
                    sizeLabel = entryMap["sizeLabel"] as? String ?: ""
                )
                ResolvedCurated(
                    entry = zim,
                    resolvedFileName = map["resolvedFileName"] as? String ?: zim.fileName,
                    resolvedUrl = map["resolvedUrl"] as? String ?: zim.url,
                    sizeBytes = (map["sizeBytes"] as? Number)?.toLong() ?: 0L,
                    sha256Url = map["sha256Url"] as? String ?: ""
                )
            }
            if (entries.isEmpty()) null else entries
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Saves curated entries and timestamp to persistent storage.
     */
    fun saveCache(libraryDir: File, entries: List<ResolvedCurated>) {
        val file = getCacheFile(libraryDir)
        try {
            file.parentFile?.mkdirs()
            val json = buildString {
                append("{\n")
                append("  \"timestamp\": ${System.currentTimeMillis()},\n")
                append("  \"entries\": [\n")
                entries.forEachIndexed { index, r ->
                    append("    {\n")
                    append("      \"entry\": {\n")
                    append("        \"title\": ${JsonLite.quote(r.entry.title)},\n")
                    append("        \"url\": ${JsonLite.quote(r.entry.url)},\n")
                    append("        \"category\": ${JsonLite.quote(r.entry.category)},\n")
                    append("        \"sizeLabel\": ${JsonLite.quote(r.entry.sizeLabel)}\n")
                    append("      },\n")
                    append("      \"resolvedFileName\": ${JsonLite.quote(r.resolvedFileName)},\n")
                    append("      \"resolvedUrl\": ${JsonLite.quote(r.resolvedUrl)},\n")
                    append("      \"sizeBytes\": ${r.sizeBytes},\n")
                    append("      \"sha256Url\": ${JsonLite.quote(r.sha256Url)}\n")
                    append("    }")
                    if (index < entries.lastIndex) append(",")
                    append("\n")
                }
                append("  ]\n")
                append("}")
            }
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(json, Charsets.UTF_8)
            if (file.exists()) file.delete()
            tmp.renameTo(file)
        } catch (_: Exception) {
        }
    }

    /**
     * Checks if the persistent cache is expired (> 24 hours old).
     */
    fun isCacheExpired(libraryDir: File): Boolean {
        val file = getCacheFile(libraryDir)
        if (!file.isFile) return true
        return (System.currentTimeMillis() - file.lastModified()) >= CACHE_TTL_MS
    }

    /**
     * Ensures curated entries are loaded. If cached entries exist and are fresh (unless forceRefresh), returns them.
     * Otherwise performs resolution and HEAD checks in the application-scoped repository scope (surviving activity destruction).
     */
    suspend fun getOrCurate(
        libraryDir: File,
        forceRefresh: Boolean = false
    ): List<ResolvedCurated> {
        if (!forceRefresh) {
            val cached = loadCached(libraryDir)
            if (cached != null && cached.isNotEmpty() && !isCacheExpired(libraryDir)) {
                return cached
            }
        }

        // Prevent duplicate concurrent refresh jobs
        val deferred = synchronized(this) {
            val existing = activeRefreshJob
            if (existing != null && existing.isActive) {
                existing
            } else {
                val newJob = repositoryScope.async {
                    val indexes = CuratedZimCatalog.folders().associateWith { folder ->
                        runCatching { KiwixCatalog.httpGet(CuratedZimCatalog.indexUrl(folder)) }.getOrNull()
                    }
                    val resolved = CuratedZimCatalog.zimEntries.map { entry ->
                        val url = CuratedZimCatalog.newestUrlFor(entry, indexes[entry.folder])
                        val size = runCatching { KiwixCatalog.headCheck(url) }.getOrNull()?.sizeBytes ?: 0L
                        val sha = if (runCatching { KiwixCatalog.headCheck("$url.sha256") }.isSuccess) {
                            "$url.sha256"
                        } else {
                            ""
                        }
                        ResolvedCurated(entry, url.substringAfterLast('/'), url, size, sha)
                    }
                    saveCache(libraryDir, resolved)
                    resolved
                }
                activeRefreshJob = newJob
                newJob
            }
        }

        return try {
            deferred.await()
        } catch (cancelled: CancellationException) {
            // The activity can leave while this application-scoped job keeps
            // curating. Swallowing cancellation let the caller keep going and
            // touch views off the main thread.
            throw cancelled
        } catch (e: Exception) {
            // Fallback to cache if network/curation fails
            loadCached(libraryDir) ?: emptyList()
        }
    }
}
