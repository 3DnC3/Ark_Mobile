package com.example.arkmobile.library

import android.content.Context
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.File
import java.io.InputStream
import java.io.StringReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.zip.GZIPInputStream
import javax.xml.parsers.DocumentBuilderFactory

data class KiwixEntry(
    val id: String,
    val title: String,
    val summary: String,
    val language: String,
    val category: String,
    val arkCategory: String,
    val publisher: String,
    val updated: String,
    val sizeBytes: Long,
    val downloadUrl: String,
    val sha256Url: String?,
    val sha256Checksum: String?,
    val license: String,
    val mimeType: String,
    val variant: String,
)

data class KiwixFeed(
    val entries: List<KiwixEntry>,
    val totalResults: Int,
    val nextUrl: String?,
    val prevUrl: String?,
)

sealed class KiwixResult {
    data class Success(val feed: KiwixFeed) : KiwixResult()
    data class Failed(val message: String) : KiwixResult()
}

/**
 * Official Kiwix OPDS v2 online catalog client.
 * Uses OPDS v2 API (https://opds.library.kiwix.org/catalog/v2/).
 * Caches catalog responses locally to minimize network traffic.
 */
object KiwixCatalog {

    const val CATALOG_ROOT_URL = "https://opds.library.kiwix.org/catalog/v2/root.xml"
    const val CATALOG_ENTRIES_URL = "https://opds.library.kiwix.org/catalog/v2/entries"
    const val CATALOG_CATEGORIES_URL = "https://opds.library.kiwix.org/catalog/v2/categories"
    const val CATALOG_LANGUAGES_URL = "https://opds.library.kiwix.org/catalog/v2/languages"

    const val DEFAULT_PAGE_SIZE = 50
    private const val CACHE_TTL_MS = 24 * 60 * 60 * 1000L // 24 hours

    /**
     * Fetches Kiwix OPDS catalog entries matching query, category, language, pagination.
     */
    fun fetchEntries(
        context: Context,
        query: String = "",
        category: String = "",
        language: String = "",
        start: Int = 0,
        count: Int = DEFAULT_PAGE_SIZE,
        forceRefresh: Boolean = false,
    ): KiwixResult {
        val url = buildEntriesUrl(query, category, language, start, count)
        val cacheFile = getCacheFile(context, url)

        if (!forceRefresh && cacheFile.exists() && (System.currentTimeMillis() - cacheFile.lastModified() < CACHE_TTL_MS)) {
            try {
                val xml = cacheFile.readText()
                val feed = parseOpdsFeed(xml)
                if (feed.entries.isNotEmpty()) {
                    return KiwixResult.Success(feed)
                }
            } catch (_: Exception) {
                // Fall back to network if cache read/parse fails
            }
        }

        return try {
            val xml = httpGet(url)
            if (xml.isNotBlank()) {
                runCatching { cacheFile.writeText(xml) }
            }
            val feed = parseOpdsFeed(xml)
            KiwixResult.Success(feed)
        } catch (e: Exception) {
            if (cacheFile.exists()) {
                try {
                    val xml = cacheFile.readText()
                    val feed = parseOpdsFeed(xml)
                    return KiwixResult.Success(feed)
                } catch (_: Exception) {
                }
            }
            KiwixResult.Failed(e.message ?: "The Kiwix catalog could not be reached.")
        }
    }

    /**
     * Fetches SHA-256 checksum string from Kiwix .sha256 sidecar URL if available.
     */
    fun fetchSha256Checksum(sha256Url: String): String? {
        if (sha256Url.isBlank() || !sha256Url.startsWith("https://")) return null
        return try {
            val text = httpGet(sha256Url, limit = 4096).trim()
            text.substringBefore(' ').trim().takeIf { it.length == 64 }
        } catch (_: Exception) {
            null
        }
    }

    data class HeadResult(val sizeBytes: Long, val contentType: String)

    /**
     * Verifies a download URL before transferring: reachable over HTTPS and
     * reporting its real size/type. Falls back to a one-byte Range request
     * when the server refuses HEAD. Throws on any network/HTTP failure so
     * the caller can record a diagnostic instead of downloading blind.
     */
    fun headCheck(urlStr: String): HeadResult {
        require(urlStr.startsWith("https://")) { "The download address is not a secure link." }
        val connection = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = 20_000
            readTimeout = 30_000
            requestMethod = "HEAD"
            setRequestProperty("User-Agent", "ArkMobile/1.0")
        }
        try {
            val code = connection.responseCode
            if (code in 200..299) {
                return HeadResult(
                    sizeBytes = connection.contentLengthLong.takeIf { it > 0L } ?: 0L,
                    contentType = connection.contentType.orEmpty().substringBefore(';').trim(),
                )
            }
            if (code !in listOf(405, 501)) {
                throw IllegalStateException("The download server returned HTTP $code.")
            }
        } finally {
            connection.disconnect()
        }
        // HEAD refused: ask for the first byte and read the total from Content-Range.
        val range = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = 20_000
            readTimeout = 30_000
            setRequestProperty("Range", "bytes=0-0")
            setRequestProperty("Accept-Encoding", "identity")
            setRequestProperty("User-Agent", "ArkMobile/1.0")
        }
        try {
            val code = range.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("The download server returned HTTP $code.")
            }
            val type = range.contentType.orEmpty().substringBefore(';').trim()
            val totalText = range.getHeaderField("Content-Range")?.substringAfter('/', "")?.trim().orEmpty()
            val total = totalText.toLongOrNull() ?: range.contentLengthLong.takeIf { it > 0L } ?: 0L
            runCatching { range.inputStream.read() }
            return HeadResult(sizeBytes = total, contentType = type)
        } finally {
            range.disconnect()
        }
    }

    fun buildEntriesUrl(
        query: String,
        category: String,
        language: String,
        start: Int,
        count: Int,
    ): String {
        val params = mutableListOf<String>()
        val safeCount = count.coerceIn(1, 100)
        val safeStart = start.coerceAtLeast(0)

        params.add("count=$safeCount")
        if (safeStart > 0) params.add("start=$safeStart")

        if (query.isNotBlank()) {
            params.add("q=${encode(query.trim())}")
        }
        if (category.isNotBlank()) {
            params.add("category=${encode(category.trim())}")
        }
        if (language.isNotBlank()) {
            params.add("lang=${encode(language.trim())}")
        }

        return "$CATALOG_ENTRIES_URL?${params.joinToString("&")}"
    }

    fun parseOpdsFeed(xml: String): KiwixFeed {
        if (xml.isBlank()) return KiwixFeed(emptyList(), 0, null, null)

        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = true
        val builder = factory.newDocumentBuilder()
        val doc = builder.parse(InputSource(StringReader(xml)))
        val root = doc.documentElement

        var totalResults = 0
        var nextUrl: String? = null
        var prevUrl: String? = null

        val totalElements = root.getElementsByTagNameNS("*", "totalResults")
        if (totalElements.length > 0) {
            totalResults = totalElements.item(0).textContent.trim().toIntOrNull() ?: 0
        }

        val childNodes = root.childNodes
        for (i in 0 until childNodes.length) {
            val node = childNodes.item(i)
            if (node is Element && node.localName == "link") {
                val rel = node.getAttribute("rel")
                val href = node.getAttribute("href")
                if (rel == "next" && href.isNotBlank()) nextUrl = href
                if (rel == "previous" && href.isNotBlank()) prevUrl = href
            }
        }

        val entries = mutableListOf<KiwixEntry>()
        val entryNodes = root.getElementsByTagNameNS("*", "entry")
        for (i in 0 until entryNodes.length) {
            val entryElem = entryNodes.item(i) as? Element ?: continue
            val entry = parseOpdsEntryElement(entryElem)
            if (entry != null) entries.add(entry)
        }

        if (totalResults <= 0) totalResults = entries.size
        return KiwixFeed(entries, totalResults, nextUrl, prevUrl)
    }

    private fun parseOpdsEntryElement(elem: Element): KiwixEntry? {
        var id = getTagText(elem, "id")
        val title = getTagText(elem, "title")
        val summary = getTagText(elem, "summary").ifBlank { getTagText(elem, "content") }
        val language = getTagText(elem, "language")
        val publisher = getTagText(elem, "publisher")
        val updated = getTagText(elem, "updated").ifBlank { getTagText(elem, "issued") }
        var license = getTagText(elem, "rights")

        var category = ""
        val catNodes = elem.getElementsByTagNameNS("*", "category")
        for (i in 0 until catNodes.length) {
            val catElem = catNodes.item(i) as? Element ?: continue
            val label = catElem.getAttribute("label")
            val term = catElem.getAttribute("term")
            // OPDS v2 also emits plain-text <category>wikipedia</category>.
            val text = catElem.textContent?.trim().orEmpty()
            category = label.ifBlank { term }.ifBlank { text }.ifBlank { category }
        }

        var downloadUrl = ""
        var sha256Url: String? = null
        var sizeBytes = 0L
        var mimeType = "application/x-zim"

        val linkNodes = elem.getElementsByTagNameNS("*", "link")
        for (i in 0 until linkNodes.length) {
            val linkElem = linkNodes.item(i) as? Element ?: continue
            val rel = linkElem.getAttribute("rel")
            val href = linkElem.getAttribute("href")
            val type = linkElem.getAttribute("type")
            val lengthStr = linkElem.getAttribute("length")
            val length = lengthStr.toLongOrNull() ?: -1L

            if (href.endsWith(".sha256", true)) {
                sha256Url = href
            } else if (href.endsWith(".zim.meta4", true)) {
                // Live OPDS v2 points acquisition links at a MirrorBrain
                // metalink; the archive itself is the same URL minus .meta4.
                downloadUrl = href.dropLast(".meta4".length)
                if (type.isNotBlank()) mimeType = type
                if (length > 0L) sizeBytes = length
            } else if (href.endsWith(".meta4", true)) {
                // Unrecognised metalink target: let the .zim branch below judge it.
                val isZimLink = type.contains("zim", ignoreCase = true)
                if ((rel.contains("acquisition") || isZimLink) && href.isNotBlank()) {
                    downloadUrl = href
                    if (type.isNotBlank()) mimeType = type
                    if (length > 0L) sizeBytes = length
                }
            } else if (rel == "license" && href.isNotBlank()) {
                val titleAttr = linkElem.getAttribute("title")
                license = titleAttr.ifBlank { href }
            } else {
                val isZimLink = href.endsWith(".zim", true) || type.contains("zim", ignoreCase = true)
                val isAcquisition = rel.contains("acquisition") || isZimLink
                if (isAcquisition && href.isNotBlank()) {
                    downloadUrl = href
                    if (type.isNotBlank()) mimeType = type
                    if (length > 0L) sizeBytes = length
                }
            }
        }

        if (sha256Url == null && downloadUrl.contains("download.kiwix.org")) {
            // Kiwix download mirrors publish a .sha256 sidecar next to every
            // ZIM even when the catalog entry does not link it explicitly.
            sha256Url = "$downloadUrl.sha256"
        }

        if (downloadUrl.isBlank()) return null
        if (id.isBlank()) id = downloadUrl.substringAfterLast('/')
        id = cleanId(id)

        val arkCat = KiwixCategoryMapper.mapCategory(category, title)
        val variant = detectVariant(downloadUrl.substringAfterLast('/').ifBlank { title })

        return KiwixEntry(
            id = id,
            title = title,
            summary = summary,
            language = language,
            category = category,
            arkCategory = arkCat,
            publisher = publisher,
            updated = updated,
            sizeBytes = sizeBytes,
            downloadUrl = downloadUrl,
            sha256Url = sha256Url,
            sha256Checksum = null,
            license = license,
            mimeType = mimeType,
            variant = variant,
        )
    }

    private fun detectVariant(str: String): String {
        val lower = str.lowercase()
        return when {
            lower.contains("_mini") || lower.contains(" mini") -> "Mini"
            lower.contains("_nopic") || lower.contains(" nopic") || lower.contains(" no pic") -> "No Pictures"
            lower.contains("_maxi") || lower.contains(" maxi") || lower.contains(" full") -> "Maxi"
            else -> "Standard"
        }
    }

    private fun getTagText(elem: Element, tagName: String): String {
        val list = elem.getElementsByTagNameNS("*", tagName)
        if (list.length > 0) {
            return list.item(0).textContent.trim()
        }
        return ""
    }

    private fun cleanId(raw: String): String {
        val trimmed = raw.trim()
        return if (trimmed.startsWith("urn:uuid:", ignoreCase = true)) {
            trimmed.substring(9)
        } else {
            trimmed
        }
    }

    internal fun httpGet(urlStr: String, limit: Int = 16_000_000): String {
        val connection = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = 20_000
            readTimeout = 30_000
            setRequestProperty("Accept-Encoding", "gzip")
            setRequestProperty("User-Agent", "ArkMobile/1.0")
            setRequestProperty("Accept", "application/atom+xml, application/xml, text/xml")
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("The Kiwix catalog server returned HTTP $code.")
            }
            val encoding = connection.contentEncoding
            val rawStream = connection.inputStream
            val stream: InputStream = if (encoding.equals("gzip", true)) {
                GZIPInputStream(rawStream)
            } else {
                rawStream
            }

            return stream.bufferedReader().use { reader ->
                val buffer = CharArray(8192)
                val body = StringBuilder()
                while (true) {
                    val count = reader.read(buffer)
                    if (count < 0) break
                    if (body.length + count > limit) {
                        throw IllegalStateException("The catalog response was too large to read.")
                    }
                    body.append(buffer, 0, count)
                }
                body.toString()
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun getCacheFile(context: Context, url: String): File {
        val hash = url.hashCode().toString()
        val dir = File(context.cacheDir, "kiwix_cache")
        dir.mkdirs()
        return File(dir, "feed_$hash.xml")
    }

    fun clearCache(context: Context) {
        val dir = File(context.cacheDir, "kiwix_cache")
        if (dir.exists()) {
            dir.deleteRecursively()
        }
    }

    private fun encode(value: String): String = URLEncoder.encode(value, Charsets.UTF_8.name())
}
