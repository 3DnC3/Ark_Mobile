package com.example.arkmobile.library

import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class ArchiveHit(
    val identifier: String,
    val title: String,
    val creator: String = "",
    val date: String = "",
    val addeddate: String = "",
)

data class SearchPage(val hits: List<ArchiveHit>, val numFound: Int)

data class ArchiveFile(
    val name: String,
    val sizeBytes: Long,
    val format: String,
)

data class ArchiveItem(
    val identifier: String,
    val title: String,
    val server: String,
    val dir: String,
    val files: List<ArchiveFile>,
    /** Other storage hosts the item metadata reports (`d1`, `d2`). */
    val alternateServers: List<String> = emptyList(),
)

/**
 * Internet Archive metadata client.
 * File addresses are resolved at download time from the item's server and
 * directory, its alternate hosts, and the stable archive.org download
 * endpoint. They are not stored in the app.
 */
object InternetArchive {

    const val SEARCH_PAGE_SIZE = 20

    private val identifierPattern = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,99}$")
    private val serverPattern = Regex("^[A-Za-z0-9.-]+$")
    private val searchOperators = setOf("and", "or", "not")

    /** Books and other texts. Audio, video, music, software, and collections stay out. */
    private const val TEXT_ITEMS =
        "mediatype:texts AND -mediatype:audio AND -mediatype:movies AND -mediatype:etree AND -mediatype:software AND -mediatype:collection"

    fun isIdentifier(value: String): Boolean = identifierPattern.matches(value)

    fun metadataUrl(identifier: String): String {
        require(isIdentifier(identifier)) { "That is not an Internet Archive identifier." }
        return "https://archive.org/metadata/$identifier"
    }

    /**
     * Title phrase, then every word in the title, then the description
     * phrase. Description is not combined with the title, so it cannot
     * outrank a title match. When none of those match (common for the
     * curated topic searches, whose extra words rarely all appear), fall
     * back through every-word-in-description, every-word-anywhere, and
     * progressively shorter leading term groups, so a curated entry never
     * dead-ends on an empty result.
     */
    fun searchTiers(raw: String): List<String> {
        val terms = searchTerms(raw)
        val phrase = quoteTerm(terms.joinToString(" "))
        val tiers = mutableListOf("$TEXT_ITEMS AND title:$phrase")
        if (terms.size > 1) {
            val allTerms = terms.joinToString(" AND ") { quoteTerm(it) }
            tiers += "$TEXT_ITEMS AND title:($allTerms)"
        }
        tiers += "$TEXT_ITEMS AND description:$phrase"
        if (terms.size > 1) {
            val allTerms = terms.joinToString(" AND ") { quoteTerm(it) }
            tiers += "$TEXT_ITEMS AND description:($allTerms)"
            tiers += "$TEXT_ITEMS AND ($allTerms)"
            for (keep in terms.size - 1 downTo 2) {
                val prefix = terms.take(keep).joinToString(" AND ") { quoteTerm(it) }
                tiers += "$TEXT_ITEMS AND ($prefix)"
            }
        } else {
            tiers += "$TEXT_ITEMS AND $phrase"
        }
        return tiers
    }

    fun searchUrl(query: String, page: Int = 1): String = tierUrl(searchTiers(query).first(), page)

    private fun tierUrl(luceneQuery: String, page: Int): String {
        val encoded = URLEncoder.encode(luceneQuery, Charsets.UTF_8.name())
        val safePage = page.coerceAtLeast(1)
        return "https://archive.org/advancedsearch.php?q=$encoded" +
            "&fl[]=identifier&fl[]=title&fl[]=creator&fl[]=date&fl[]=addeddate" +
            "&rows=$SEARCH_PAGE_SIZE&page=$safePage&output=json"
    }

    private fun searchTerms(raw: String): List<String> {
        return raw.trim()
            .split(Regex("\\s+"))
            .filter { it.isNotEmpty() && it.lowercase() !in searchOperators }
    }

    fun downloadableFiles(files: List<ArchiveFile>): List<ArchiveFile> {
        return files.filter { file ->
            val extension = file.name.substringAfterLast('.', "")
            LibraryPaths.canStore(extension) && !isSidecar(file)
        }
    }

    fun directFileUrl(server: String, dir: String, name: String): String? {
        if (!serverPattern.matches(server)) return null
        if (dir.isBlank() || dir.contains("..") || dir.contains("://") || dir.any { it.isWhitespace() }) return null
        val encoded = encodeRelativePath(name) ?: return null
        val directory = if (dir.startsWith("/")) dir else "/$dir"
        return "https://$server$directory/$encoded"
    }

    /**
     * Stable archive.org download endpoint. The Archive answers this by
     * redirecting to a live storage host, so it keeps working when the
     * metadata's `server`/`dir` fields point at a host or folder that no
     * longer serves the item.
     */
    fun canonicalFileUrl(identifier: String, name: String): String? {
        if (!isIdentifier(identifier)) return null
        val encoded = encodeRelativePath(name) ?: return null
        return "https://archive.org/download/$identifier/$encoded"
    }

    /** Every address that may serve [name] for [item], best first. */
    fun candidateFileUrls(item: ArchiveItem, name: String): List<String> {
        val urls = LinkedHashSet<String>()
        val hosts = (listOf(item.server) + item.alternateServers)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        for (host in hosts) {
            directFileUrl(host, item.dir, name)?.let { urls += it }
        }
        canonicalFileUrl(item.identifier, name)?.let { urls += it }
        return urls.toList()
    }

    data class ResolvedFile(val url: String, val sizeBytes: Long)

    /**
     * Mirrors the curated ZIM resolver: the listed address is not trusted
     * blindly. Each candidate is HEAD-verified (reachable, not an HTML error
     * page, matching reported size) before the transfer starts, falling
     * through stale storage hosts to the archive.org download endpoint.
     */
    fun resolveFileUrl(
        item: ArchiveItem,
        file: ArchiveFile,
        head: (String) -> KiwixCatalog.HeadResult = { url ->
            KiwixCatalog.headCheck(url, connectTimeoutMs = 8_000, readTimeoutMs = 12_000)
        },
    ): ResolvedFile? {
        val candidates = candidateFileUrls(item, file.name)
        if (candidates.isEmpty()) return null
        for (url in candidates) {
            val result = runCatching { head(url) }.getOrNull() ?: continue
            if (result.contentType.equals("text/html", true) || result.contentType.equals("application/xhtml+xml", true)) {
                continue
            }
            if (file.sizeBytes > 0L && result.sizeBytes > 0L && result.sizeBytes != file.sizeBytes) continue
            return ResolvedFile(url, result.sizeBytes.takeIf { it > 0L } ?: file.sizeBytes)
        }
        // Nothing answered right now (offline or briefly down): keep the
        // canonical archive.org endpoint and let the download service retry.
        val fallback = canonicalFileUrl(item.identifier, file.name) ?: candidates.last()
        return ResolvedFile(fallback, file.sizeBytes)
    }

    private fun encodeRelativePath(name: String): String? {
        if (name.isBlank() || name.contains("..") || name.contains('\\')) return null
        val segments = name.split('/')
        if (segments.any { segment -> segment.isBlank() || segment == "." || segment == ".." }) return null
        return segments.joinToString("/") { segment ->
            URLEncoder.encode(segment, Charsets.UTF_8.name()).replace("+", "%20")
        }
    }

    fun parseSearch(json: String): List<ArchiveHit> = parseSearchPage(json).hits

    fun parseSearchPage(json: String): SearchPage {
        val root = JsonLite.parse(json) as? Map<*, *> ?: return SearchPage(emptyList(), 0)
        val response = root["response"] as? Map<*, *> ?: return SearchPage(emptyList(), 0)
        val docs = response["docs"] as? List<*> ?: return SearchPage(emptyList(), 0)
        val hits = docs.mapNotNull { raw ->
            val doc = raw as? Map<*, *> ?: return@mapNotNull null
            val identifier = textOrFirst(doc, "identifier")
            if (!isIdentifier(identifier)) return@mapNotNull null
            ArchiveHit(
                identifier = identifier,
                title = textOrFirst(doc, "title").ifBlank { identifier },
                creator = textOrFirst(doc, "creator"),
                date = textOrFirst(doc, "date"),
                addeddate = textOrFirst(doc, "addeddate"),
            )
        }
        val reported = longValue(response["numFound"])
        val numFound = if (reported >= 0) reported.coerceAtMost(Int.MAX_VALUE.toLong()).toInt() else hits.size
        return SearchPage(dedupeHits(hits), numFound)
    }

    fun parseMetadata(json: String): ArchiveItem {
        val root = JsonLite.parse(json) as? Map<*, *>
            ?: throw IllegalArgumentException("The Archive response was not an object.")
        val metadata = root["metadata"] as? Map<*, *>
        val identifier = textOrFirst(metadata, "identifier").ifBlank { textOrFirst(root, "identifier") }
        if (!isIdentifier(identifier)) {
            throw IllegalArgumentException("The Archive response did not include an identifier.")
        }
        val title = textOrFirst(metadata, "title").ifBlank { identifier }
        val files = (root["files"] as? List<*>).orEmpty().mapNotNull { raw ->
            val file = raw as? Map<*, *> ?: return@mapNotNull null
            if (file["private"] == true) return@mapNotNull null
            val name = file["name"] as? String ?: return@mapNotNull null
            if (name.isBlank() || name.endsWith("/")) return@mapNotNull null
            ArchiveFile(
                name = name,
                sizeBytes = longValue(file["size"]),
                format = file["format"] as? String ?: "",
            )
        }
        val server = (root["server"] as? String ?: "").trim()
        val alternates = listOf("d1", "d2").mapNotNull { key ->
            (root[key] as? String)?.trim()?.takeIf { it.isNotEmpty() && serverPattern.matches(it) }
        }.distinct()
        return ArchiveItem(
            identifier = identifier,
            title = title,
            server = server,
            dir = root["dir"] as? String ?: "",
            files = files,
            alternateServers = alternates,
        )
    }

    fun lookup(query: String): LookupResult {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return LookupResult.Failed("Enter an Internet Archive identifier or a search.")
        if (isIdentifier(trimmed)) {
            try {
                return LookupResult.Item(parseMetadata(httpGet(metadataUrl(trimmed))))
            } catch (_: Exception) {
                return searchPage(trimmed, 1)
            }
        }
        return searchPage(trimmed, 1)
    }

    fun searchPage(query: String, page: Int): LookupResult {
        val safePage = page.coerceAtLeast(1)
        var lastUrl = "https://archive.org/"
        return try {
            val tiers = searchTiers(query)
            for ((index, tier) in tiers.withIndex()) {
                lastUrl = tierUrl(tier, safePage)
                val parsed = parseSearchPage(httpGet(lastUrl))
                val laterTierMightMatch = index < tiers.lastIndex && parsed.numFound == 0
                if (laterTierMightMatch) continue
                if (parsed.hits.isEmpty()) {
                    return LookupResult.Failed("No Internet Archive items matched that search.")
                }
                return LookupResult.Hits(parsed.hits, safePage, parsed.numFound)
            }
            LookupResult.Failed("No Internet Archive items matched that search.")
        } catch (e: Exception) {
            val message = if (DownloadErrors.isTransport(e)) {
                DownloadErrors.explain("Internet Archive", lastUrl, e).message
            } else {
                e.message ?: "The Internet Archive search failed."
            }
            LookupResult.Failed(message)
        }
    }

    fun fetchItem(identifier: String): ArchiveItem = parseMetadata(httpGet(metadataUrl(identifier)))

    internal fun httpGet(url: String, limit: Int = 8_000_000): String {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = 20_000
            readTimeout = 30_000
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "ArkMobile/1.0")
        }
        try {
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader()?.use { reader ->
                val buffer = CharArray(8192)
                val body = StringBuilder()
                while (true) {
                    val count = reader.read(buffer)
                    if (count < 0) break
                    if (body.length + count > limit) {
                        throw IllegalStateException("The Archive response is too large to read.")
                    }
                    body.append(buffer, 0, count)
                }
                body.toString()
            }.orEmpty()
            if (code !in 200..299) {
                throw IllegalStateException("The Archive server returned HTTP $code.")
            }
            return text
        } finally {
            connection.disconnect()
        }
    }

    private fun quoteTerm(term: String): String {
        val escaped = buildString(term.length) {
            for (ch in term) {
                if (ch == '\\' || ch == '"') append('\\')
                append(ch)
            }
        }
        return "\"$escaped\""
    }

    private fun isSidecar(file: ArchiveFile): Boolean {
        val format = file.format.lowercase()
        if (format == "metadata") return true
        val name = file.name.lowercase()
        return name.endsWith("_meta.xml") ||
            name.endsWith("_files.xml") ||
            name.endsWith("_scandata.xml") ||
            name.endsWith(".html") ||
            name.endsWith(".htm")
    }

    /**
     * Drops duplicate editions: identical core titles (author-name tokens
     * removed) whose authors are compatible collapse to the most recently
     * dated hit. Authors are
     * compared as name-token sets ignoring initials, so "Werner, David",
     * "David Werner" and "d Werner" are the same author, as is a missing
     * creator against any authored copy of the same title. Same title by
     * genuinely different authors, and different titles, are kept in
     * first-seen order.
     */
    fun dedupeHits(hits: List<ArchiveHit>): List<ArchiveHit> {
        // Author tokens across the whole page: copies with a blank creator
        // still carry the author in their title suffix ("... Handbook d
        // Werner"), so suffix tokens are stripped using the batch-wide set.
        val allAuthorTokens = hits.flatMap { creatorTokens(it.creator) }.toSet()
        val kept = mutableListOf<ArchiveHit>()
        val keys = mutableListOf<Pair<String, Set<String>>>()
        for (hit in hits) {
            val authorTokens = creatorTokens(hit.creator)
            val titleKey = coreTitleKey(hit, authorTokens + allAuthorTokens)
            val index = keys.indexOfFirst { (existingTitle, existingAuthor) ->
                existingTitle == titleKey && creatorsCompatible(existingAuthor, authorTokens)
            }
            if (index >= 0) {
                if (isMoreUpdated(hit, kept[index])) {
                    kept[index] = hit
                    keys[index] = titleKey to authorTokens
                }
            } else {
                kept += hit
                keys += titleKey to authorTokens
            }
        }
        return kept
    }

    private fun creatorTokens(creator: String): Set<String> =
        normalizeWords(creator).split(' ').filter { it.length > 1 }.toSet()

    /**
     * Title key with author-name tokens removed: editions of the same book
     * often carry the author appended to the title ("... Handbook d Werner"
     * vs "... Handbook David Werner"), which must not split the group.
     */
    private fun coreTitleKey(hit: ArchiveHit, authorTokens: Set<String>): String =
        normalizeWords(hit.title).split(' ')
            .filter { it.length > 1 && it !in authorTokens }
            .joinToString(" ")

    private fun creatorsCompatible(a: Set<String>, b: Set<String>): Boolean =
        a.isEmpty() || b.isEmpty() || a == b || a.all { it in b } || b.all { it in a } ||
            a.intersect(b).any { it.length >= 5 }

    private fun isMoreUpdated(candidate: ArchiveHit, current: ArchiveHit): Boolean {
        val candidateDate = candidate.date.trim()
        val currentDate = current.date.trim()
        if (candidateDate != currentDate) return candidateDate > currentDate
        return candidate.addeddate.trim() > current.addeddate.trim()
    }

    private fun normalizeWords(text: String): String =
        text.lowercase().replace(Regex("[^a-z0-9]+"), " ").trim().replace(Regex(" +"), " ")

    private fun textOrFirst(item: Map<*, *>?, key: String): String {
        val value = item?.get(key)
        return when (value) {
            is String -> value
            is List<*> -> value.firstOrNull() as? String ?: ""
            else -> ""
        }
    }

    private fun longValue(value: Any?): Long = when (value) {
        is Number -> value.toLong()
        is String -> value.toLongOrNull() ?: -1L
        else -> -1L
    }
}

sealed class LookupResult {
    data class Item(val item: ArchiveItem) : LookupResult()
    data class Hits(val hits: List<ArchiveHit>, val page: Int, val numFound: Int) : LookupResult()
    data class Failed(val message: String) : LookupResult()
}
