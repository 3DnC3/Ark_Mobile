package com.example.arkmobile.library

import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.Charset

/**
 * Plain-text and in-app URL helpers for one ZIM entry. No native calls.
 */
object ZimText {
    private const val HOST = "https://zim.local/"

    fun zimUrl(path: String, fragment: String = ""): String {
        val directory = path.endsWith("/")
        val encoded = path.trim('/').split('/').filter { it.isNotEmpty() }.joinToString("/") { segment ->
            URLEncoder.encode(segment, Charsets.UTF_8.name()).replace("+", "%20")
        }
        val url = HOST + encoded
        val base = if (directory && encoded.isNotEmpty()) "$url/" else url
        if (fragment.isBlank()) return base
        val encodedFragment = URLEncoder.encode(fragment, Charsets.UTF_8.name()).replace("+", "%20")
        return "$base#$encodedFragment"
    }

    /** Decoded `#fragment` of [url], or "" when it has none. */
    fun fragmentFromUrl(url: String): String {
        val raw = url.substringAfter('#', "")
        if (raw.isBlank()) return ""
        return runCatching { URLDecoder.decode(raw, Charsets.UTF_8.name()) }.getOrDefault(raw)
    }

    /** Returns the archive path, or null when the URL is outside the reader. */
    fun pathFromUrl(url: String): String? {
        val withoutFragment = url.substringBefore('#')
        if (!withoutFragment.startsWith(HOST)) return null
        val raw = withoutFragment.removePrefix(HOST).substringBefore('?')
        if (raw.isEmpty()) return ""
        return decodePath(raw)
    }

    /**
     * Host plus path from an http(s) URL, keeping a trailing slash.
     * Web recordings store pages under that original path.
     */
    fun webPath(url: String): String? {
        val withoutFragment = url.substringBefore('#')
        if (withoutFragment.startsWith(HOST)) return null
        val rest = when {
            withoutFragment.startsWith("https://") -> withoutFragment.removePrefix("https://")
            withoutFragment.startsWith("http://") -> withoutFragment.removePrefix("http://")
            else -> return null
        }.substringBefore('?')
        if (rest.isEmpty() || rest.startsWith("/")) return null
        return decodePath(rest)
    }

    private fun decodePath(raw: String): String {
        val directory = raw.endsWith("/")
        val decoded = raw.trim('/').split('/').filter { it.isNotEmpty() }.joinToString("/") { segment ->
            URLDecoder.decode(segment, Charsets.UTF_8.name())
        }
        return if (directory && decoded.isNotEmpty()) "$decoded/" else decoded
    }

    fun plain(mime: String, bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        val text = String(bytes, charsetOf(mime))
        val lower = mime.lowercase()
        val body = if (lower.startsWith("text/html") || lower.contains("xml")) stripHtml(text) else text
        return collapse(body)
    }

    fun snippet(raw: String): String = collapse(stripHtml(raw))

    fun prompt(excerpt: String, question: String): String {
        return "Offline archive excerpt:\n${excerpt.take(900)}\n\n" +
            "Use this excerpt when it answers the question. " +
            "If it does not contain the answer, say it is not in the archive excerpt.\n\n" +
            "Question: $question"
    }

    fun stripHtml(html: String): String {
        val withoutScript = html.replace(Regex("(?is)<script\\b[^>]*>.*?</script>"), " ")
        val withoutStyle = withoutScript.replace(Regex("(?is)<style\\b[^>]*>.*?</style>"), " ")
        val withoutTags = withoutStyle.replace(Regex("(?is)<[^>]+>"), " ")
        return decodeEntities(withoutTags)
    }

    private fun charsetOf(mime: String): Charset {
        val mark = "charset="
        val index = mime.indexOf(mark, ignoreCase = true)
        if (index < 0) return Charsets.UTF_8
        val name = mime.substring(index + mark.length).substringBefore(';').trim().trim('"')
        return runCatching { Charset.forName(name) }.getOrDefault(Charsets.UTF_8)
    }

    private fun decodeEntities(text: String): String {
        return entity.replace(text) { match ->
            val decimal = match.groupValues[1]
            val hex = match.groupValues[2]
            val name = match.groupValues[3]
            when {
                decimal.isNotEmpty() -> codePoint(decimal.toIntOrNull()) ?: match.value
                hex.isNotEmpty() -> codePoint(hex.toIntOrNull(16)) ?: match.value
                else -> namedEntity(name) ?: match.value
            }
        }
    }

    private fun codePoint(value: Int?): String? {
        if (value == null || value < 0 || value > 0x10FFFF) return null
        return String(Character.toChars(value))
    }

    private fun namedEntity(name: String): String? = when (name) {
        "amp" -> "&"
        "lt" -> "<"
        "gt" -> ">"
        "quot" -> "\""
        "apos" -> "'"
        "nbsp" -> " "
        else -> null
    }

    private fun collapse(text: String): String {
        return text.replace(Regex("[\\t\\x0B\\f\\r ]+"), " ")
            .replace(Regex(" *\\n *"), "\n")
            .replace(Regex("\\n{3,}"), "\n\n")
            .trim()
    }

    private val entity = Regex("&#(\\d+);|&#x([0-9A-Fa-f]+);|&([A-Za-z]+);")
}
