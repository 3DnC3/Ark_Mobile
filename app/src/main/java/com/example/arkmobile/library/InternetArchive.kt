package com.example.arkmobile.library

import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class ArchiveHit(val identifier: String, val title: String)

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
)

/**
 * Internet Archive metadata client.
 * File addresses are taken from each item's server and directory. They are not stored in the app.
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
     * Title phrase, then every word in the title, then the description.
     * Description is not combined with the title, so it cannot outrank a title match.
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
        return tiers
    }

    fun searchUrl(query: String, page: Int = 1): String = tierUrl(searchTiers(query).first(), page)

    private fun tierUrl(luceneQuery: String, page: Int): String {
        val encoded = URLEncoder.encode(luceneQuery, Charsets.UTF_8.name())
        val safePage = page.coerceAtLeast(1)
        return "https://archive.org/advancedsearch.php?q=$encoded" +
            "&fl[]=identifier&fl[]=title&rows=$SEARCH_PAGE_SIZE&page=$safePage&output=json"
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
        if (name.isBlank() || name.contains("..") || name.contains('\\')) return null
        val directory = if (dir.startsWith("/")) dir else "/$dir"
        val segments = name.split('/')
        if (segments.any { segment -> segment.isBlank() || segment == "." || segment == ".." }) return null
        val encoded = segments.joinToString("/") { segment ->
            URLEncoder.encode(segment, Charsets.UTF_8.name()).replace("+", "%20")
        }
        return "https://$server$directory/$encoded"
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
            )
        }
        val reported = longValue(response["numFound"])
        val numFound = if (reported >= 0) reported.coerceAtMost(Int.MAX_VALUE.toLong()).toInt() else hits.size
        return SearchPage(hits, numFound)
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
        return ArchiveItem(
            identifier = identifier,
            title = title,
            server = root["server"] as? String ?: "",
            dir = root["dir"] as? String ?: "",
            files = files,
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
        return try {
            val tiers = searchTiers(query)
            for ((index, tier) in tiers.withIndex()) {
                val parsed = parseSearchPage(httpGet(tierUrl(tier, safePage)))
                val laterTierMightMatch = index < tiers.lastIndex && parsed.numFound == 0
                if (laterTierMightMatch) continue
                if (parsed.hits.isEmpty()) {
                    return LookupResult.Failed("No Internet Archive items matched that search.")
                }
                return LookupResult.Hits(parsed.hits, safePage, parsed.numFound)
            }
            LookupResult.Failed("No Internet Archive items matched that search.")
        } catch (e: Exception) {
            LookupResult.Failed(e.message ?: "The Internet Archive search failed.")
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
