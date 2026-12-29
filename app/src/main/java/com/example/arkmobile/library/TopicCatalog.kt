package com.example.arkmobile.library

import kotlinx.coroutines.CancellationException
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.GZIPInputStream

/**
 * One downloadable file inside a content-provider topic.
 * [url] is the file itself, unless [needsResolve] is set. Then [url] is the
 * document page and the file link is read from that page at download time.
 */
data class TopicFile(
    val id: String,
    val topic: String,
    val title: String,
    val url: String,
    val extension: String,
    /** Exact byte count from the provider, or 0 when the provider gives only a rounded display size. */
    val exactSizeBytes: Long,
    /** Human-readable size for display only. Never used as an exact download requirement. */
    val sizeLabel: String,
    val folderId: String,
    val needsResolve: Boolean = false,
) {
    val fileName: String
        get() = TopicFiles.fileName(title, id, extension)
}

data class TopicCatalog(
    val topics: List<String>,
    val files: List<TopicFile>,
) {
    fun filesIn(topic: String): List<TopicFile> = files.filter { it.topic == topic }

    companion object {
        val EMPTY = TopicCatalog(emptyList(), emptyList())
    }
}

object TopicFiles {

    private val STORABLE = setOf("pdf", "html", "htm", "epub", "txt", "doc", "docx")

    fun isStorable(extension: String): Boolean = extension.lowercase() in STORABLE

    fun extensionOf(path: String): String {
        val name = path.substringBefore('?').substringBefore('#').substringAfterLast('/')
        val ext = name.substringAfterLast('.', "").lowercase(Locale.US)
        return ext.takeIf { it.isNotEmpty() && it.length <= 5 && isStorable(it) }.orEmpty()
    }

    /**
     * The id stays in the name so two guides with the same title do not
     * overwrite each other. The extension is kept inside the 180-character
     * library file-name limit.
     */
    fun fileName(title: String, id: String, extension: String): String {
        val ext = extension.lowercase(Locale.US).trim().trimStart('.')
        val safeId = id.map { if (it.isLetterOrDigit() || it == '-' || it == '_') it else '-' }
            .joinToString("")
            .trim('-')
            .ifBlank { "file" }
            .take(48)
        val suffix = " ($safeId).$ext"
        val budget = (180 - suffix.length).coerceAtLeast(1)
        val stem = LibraryPaths.sanitizeFileName(title)
            .substringBeforeLast('.')
            .take(budget)
            .trim()
            .ifBlank { safeId }
        val named = LibraryPaths.sanitizeFileName("$stem$suffix")
        return if (named.endsWith(".$ext", ignoreCase = true)) named else "$safeId.$ext"
    }

    fun sizeLabel(bytes: Long): String {
        if (bytes <= 0L) return ""
        val kb = 1024.0
        val mb = kb * 1024.0
        val gb = mb * 1024.0
        return when {
            bytes >= gb -> String.format(Locale.US, "%.1f GB", bytes / gb)
            bytes >= mb -> String.format(Locale.US, "%.1f MB", bytes / mb)
            bytes >= kb -> String.format(Locale.US, "%.0f KB", bytes / kb)
            else -> "$bytes B"
        }
    }

    fun idFor(key: String): String {
        val stem = key.substringBefore('?')
            .substringAfterLast('/')
            .substringBeforeLast('.')
            .lowercase(Locale.US)
            .map { if (it.isLetterOrDigit() || it == '-' || it == '_') it else '-' }
            .joinToString("")
            .trim('-')
            .take(40)
        val hash = hash12(key).take(8)
        val base = stem.ifBlank { "file" }
        return "$base-$hash"
    }

    private fun hash12(key: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
        return digest.take(6).joinToString("") { "%02x".format(it) }
    }
}

internal object HtmlSnips {

    private val TAGS = Regex("<[^>]+>")
    private val SPACE = Regex("\\s+")
    private val DECIMAL_ENTITY = Regex("&#(\\d+);")
    private val HEX_ENTITY = Regex("&#x([0-9a-fA-F]+);")

    fun stripTags(html: String): String =
        unescape(TAGS.replace(html, " ")).replace(SPACE, " ").trim()

    fun unescape(text: String): String {
        val named = text
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&#39;", "'")
            .replace("&nbsp;", " ")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&amp;", "&")
        val decimal = DECIMAL_ENTITY.replace(named) { match ->
            match.groupValues[1].toIntOrNull()?.toChar()?.toString() ?: match.value
        }
        return HEX_ENTITY.replace(decimal) { match ->
            match.groupValues[1].toIntOrNull(16)?.toChar()?.toString() ?: match.value
        }
    }

    fun absolute(href: String, origin: String): String {
        val trimmed = unescape(href).trim()
        return when {
            trimmed.startsWith("//") -> "https:$trimmed"
            trimmed.startsWith("http://", ignoreCase = true) ||
                trimmed.startsWith("https://", ignoreCase = true) -> trimmed
            trimmed.startsWith("/") -> origin.trimEnd('/') + trimmed
            else -> origin.trimEnd('/') + "/" + trimmed
        }
    }

    /** encodeURIComponent-style encoding so path spaces and punctuation survive. */
    fun encodePath(path: String): String =
        path.split('/').joinToString("/") { segment ->
            buildString(segment.length) {
                for (ch in segment) {
                    if (ch.isLetterOrDigit() || ch in "-_.!~*'()") {
                        append(ch)
                    } else {
                        for (byte in ch.toString().toByteArray(Charsets.UTF_8)) {
                            append("%${"%02X".format(byte.toInt() and 0xFF)}")
                        }
                    }
                }
            }
        }
}

internal object TopicCatalogCache {

    const val TTL_MS = 24 * 60 * 60 * 1000L

    fun readFresh(file: File, force: Boolean): String? {
        if (force || !file.isFile) return null
        if (System.currentTimeMillis() - file.lastModified() >= TTL_MS) return null
        return readAny(file)
    }

    fun readAny(file: File): String? {
        if (!file.isFile) return null
        return runCatching { file.readText(Charsets.UTF_8) }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    fun write(file: File, text: String) {
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(text, Charsets.UTF_8)
            if (file.exists()) file.delete()
            if (!tmp.renameTo(file)) {
                file.writeText(text, Charsets.UTF_8)
                tmp.delete()
            }
        }
    }
}

internal object TopicCatalogHttp {

    fun get(url: String, accept: String, limit: Int = 4_000_000): String {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = 20_000
            readTimeout = 45_000
            setRequestProperty("Accept-Encoding", "gzip")
            setRequestProperty("Accept", accept)
            setRequestProperty(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 ArkMobile/1.0",
            )
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("The catalog site returned HTTP $code.")
            }
            val stream = decode(connection)
            val body = stream.bufferedReader().use { reader ->
                val buffer = CharArray(8192)
                val out = StringBuilder()
                while (true) {
                    val count = reader.read(buffer)
                    if (count < 0) break
                    if (out.length + count > limit) {
                        throw IllegalStateException("The catalog response was too large to read.")
                    }
                    out.append(buffer, 0, count)
                }
                out.toString()
            }
            if (body.contains("cf-chl") || body.contains("Verifying your connection")) {
                throw IllegalStateException("The catalog site asked for a browser check.")
            }
            return body
        } finally {
            connection.disconnect()
        }
    }

    private fun decode(connection: HttpURLConnection): InputStream {
        val raw = connection.inputStream
        return if (connection.contentEncoding.equals("gzip", true)) GZIPInputStream(raw) else raw
    }
}

internal object TopicCatalogLoader {

    fun load(
        libraryDir: File,
        cacheName: String,
        url: String,
        accept: String,
        force: Boolean,
        parse: (String) -> TopicCatalog,
        fallback: () -> TopicCatalog = { TopicCatalog.EMPTY },
    ): TopicCatalog {
        val cacheFile = File(libraryDir, "04_CATALOG/$cacheName")
        TopicCatalogCache.readFresh(cacheFile, force)?.let { cached ->
            val parsed = runCatching { parse(cached) }.getOrNull()
            if (parsed != null && parsed.files.isNotEmpty()) return parsed
        }
        return try {
            val body = TopicCatalogHttp.get(url, accept)
            val parsed = parse(body)
            if (parsed.files.isNotEmpty()) {
                TopicCatalogCache.write(cacheFile, body)
                parsed
            } else {
                staleOrFallback(cacheFile, parse, fallback)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if (DownloadErrors.isTransport(error)) {
                DownloadErrors.explain(cacheName, url, error)
            }
            staleOrFallback(cacheFile, parse, fallback)
        }
    }

    private fun staleOrFallback(
        cacheFile: File,
        parse: (String) -> TopicCatalog,
        fallback: () -> TopicCatalog,
    ): TopicCatalog {
        val stale = TopicCatalogCache.readAny(cacheFile)?.let { body ->
            runCatching { parse(body) }.getOrNull()
        }
        if (stale != null && stale.files.isNotEmpty()) return stale
        return fallback()
    }
}
