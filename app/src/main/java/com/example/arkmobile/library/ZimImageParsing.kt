package com.example.arkmobile.library

/**
 * Pure helpers for finding images inside a ZIM article's HTML and resolving
 * their paths within the archive. No Android dependencies — unit-tested.
 */
object ZimImageParsing {

    private val IMG_TAG_PATTERN = Regex("(?i)<(img|source)\\b[^>]*>")
    private val DATA_SRC_PATTERN = Regex("(?i)\\bdata-src\\s*=\\s*(?:\"([^\"]+)\"|'([^']+)')")
    private val SRC_PATTERN = Regex("(?i)(?<![-\\w])src\\s*=\\s*(?:\"([^\"]+)\"|'([^']+)')")
    private val SRCSET_PATTERN = Regex("(?i)\\bsrcset\\s*=\\s*(?:\"([^\"]+)\"|'([^']+)')")

    private const val MAX_HTML_BYTES = 8_000_000

    /**
     * Image URLs in document order. Lazy-loaded articles (Wikipedia ZIMs)
     * put tiny SVG placeholders in `src` and the real image in `data-src`
     * or `srcset`, so per tag the priority is data-src > src > srcset.
     */
    fun extractImageSources(html: String): List<String> =
        IMG_TAG_PATTERN.findAll(html).mapNotNull { match ->
            val tag = match.value
            val dataSrc = DATA_SRC_PATTERN.find(tag)?.let { it.groupValues[1].ifBlank { it.groupValues[2] } }
            val src = SRC_PATTERN.find(tag)?.let { it.groupValues[1].ifBlank { it.groupValues[2] } }
            val srcset = SRCSET_PATTERN.find(tag)
                ?.let { it.groupValues[1].ifBlank { it.groupValues[2] } }
                ?.trim()?.split(Regex("\\s+"))?.firstOrNull()
            listOfNotNull(dataSrc, src, srcset).firstOrNull { it.isNotBlank() }
        }.toList()

    fun extractImageSources(bytes: ByteArray): List<String> {
        if (bytes.isEmpty() || bytes.size > MAX_HTML_BYTES) return emptyList()
        return extractImageSources(String(bytes, Charsets.UTF_8))
    }

    /**
     * Resolves an article-relative (or root-relative) image src to an
     * archive path, or null for external/data/empty sources and paths that
     * escape the archive root.
     */
    fun resolveImagePath(articlePath: String, src: String): String? {
        val trimmed = src.trim()
        if (trimmed.isEmpty()) return null
        val lower = trimmed.lowercase()
        if (lower.startsWith("data:") || lower.startsWith("http://") ||
            lower.startsWith("https://") || lower.startsWith("//") ||
            lower.startsWith("blob:") || lower.startsWith("javascript:")
        ) {
            return null
        }
        val withoutQuery = trimmed.substringBefore('?').substringBefore('#')
        if (withoutQuery.isBlank()) return null
        val segments = mutableListOf<String>()
        if (!withoutQuery.startsWith("/")) {
            val dir = articlePath.substringBeforeLast('/', "")
            if (dir.isNotBlank()) segments += dir.split('/').filter { it.isNotEmpty() }
        }
        for (segment in withoutQuery.split('/')) {
            when (segment) {
                "", "." -> Unit
                // Clamp at the archive root: root-level articles (e.g.
                // Wikipedia) may still reference "../images/...".
                ".." -> if (segments.isNotEmpty()) segments.removeAt(segments.lastIndex)
                else -> segments += segment
            }
        }
        if (segments.isEmpty()) return null
        return segments.joinToString("/")
    }

    /** Bitmap-decodable raster types we are willing to display. */
    fun isDisplayableImageMime(mime: String): Boolean =
        mime.lowercase() in DISPLAYABLE_MIMES

    private val DISPLAYABLE_MIMES = setOf(
        "image/jpeg", "image/png", "image/webp", "image/gif", "image/bmp",
    )

    fun extensionForMime(mime: String): String = when (mime.lowercase()) {
        "image/jpeg" -> "jpg"
        "image/png" -> "png"
        "image/webp" -> "webp"
        "image/gif" -> "gif"
        "image/bmp" -> "bmp"
        else -> "img"
    }
}
