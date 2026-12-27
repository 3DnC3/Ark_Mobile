package com.example.arkmobile.document.extractors

import org.w3c.dom.Document
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.URLDecoder
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

data class EpubChapter(
    /** Zip-entry path within the archive (or relative path under the extraction root). */
    val href: String,
    val title: String,
    val mediaType: String,
)

data class EpubBook(
    val title: String,
    val opfPath: String,
    val chapters: List<EpubChapter>,
)

data class ParsedEpub(
    val book: EpubBook,
    val entries: Map<String, ByteArray>,
)

/**
 * Minimal EPUB reader core: container.xml → OPF manifest/spine → chapter
 * documents in reading order. Pure JVM (zip + XML DOM) so the in-app reader
 * and the document indexer share it and it is unit-testable.
 */
object EpubBookParser {

    // Caps keep a malformed or oversized archive from exhausting the heap
    // while still allowing large single-file books: 32 MB per entry, 64 MB
    // of text retained for parsing, 128 MB written when extracting for the
    // reader. Binary assets are never needed by the parser.
    private const val MAX_TOTAL_BYTES = 64L * 1024 * 1024
    private const val MAX_EXTRACT_BYTES = 128L * 1024 * 1024
    private const val MAX_ENTRY_BYTES = 32L * 1024 * 1024

    private val BINARY_EXTENSIONS = setOf(
        "jpg", "jpeg", "png", "gif", "webp", "bmp", "tif", "tiff", "svg",
        "ttf", "otf", "woff", "woff2", "eot",
        "mp3", "m4a", "ogg", "wav", "mp4", "webm", "mov",
        "pdf", "zip", "jar", "bin",
    )

    fun parse(input: InputStream): ParsedEpub {
        val entries = linkedMapOf<String, ByteArray>()
        var total = 0L
        ZipInputStream(input).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                if (!entry.isDirectory && keepTextEntry(entry.name)) {
                    val bytes = readBounded(zip, entry.size)
                    total += bytes.size
                    if (total > MAX_TOTAL_BYTES) {
                        throw IOException("This EPUB is too large to read safely.")
                    }
                    entries[entry.name] = bytes
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
        if (entries.isEmpty()) throw IOException("This EPUB archive is empty.")
        val book = parseEntries(entries)
        return ParsedEpub(book, entries)
    }

    fun parseEntries(entries: Map<String, ByteArray>): EpubBook {
        val containerBytes = entries["META-INF/container.xml"]
            ?: throw IOException("This EPUB is missing META-INF/container.xml.")
        val opfPath = opfPathFromContainer(containerBytes)
            ?: throw IOException("This EPUB does not declare its content file.")
        val opfBytes = entries[opfPath]
            ?: throw IOException("This EPUB is missing its content file ($opfPath).")
        return parseOpf(opfBytes, opfPath) { href -> entries[href] }
    }

    /** Extracts [source] under [targetDir] (zip-slip safe) and parses the book from disk. */
    fun extractToDirectory(source: File, targetDir: File): EpubBook {
        targetDir.mkdirs()
        val root = targetDir.canonicalFile
        var total = 0L
        ZipFile(source).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                val destination = File(targetDir, entry.name).canonicalFile
                if (!destination.path.startsWith(root.path + File.separator) && destination != root) {
                    continue // zip-slip entry: skip it, never write outside the root
                }
                if (entry.isDirectory) {
                    destination.mkdirs()
                    continue
                }
                destination.parentFile?.mkdirs()
                val copied = zip.getInputStream(entry).use { input ->
                    destination.outputStream().use { output -> copyBounded(input, output) }
                }
                total += copied
                if (total > MAX_EXTRACT_BYTES) {
                    throw IOException("This EPUB is too large to extract safely.")
                }
            }
        }
        return parseFromDirectory(targetDir)
    }

    fun parseFromDirectory(rootDir: File): EpubBook {
        val container = File(rootDir, "META-INF/container.xml")
        if (!container.isFile) throw IOException("This EPUB is missing META-INF/container.xml.")
        val opfPath = opfPathFromContainer(readFileBounded(container))
            ?: throw IOException("This EPUB does not declare its content file.")
        val opfFile = File(rootDir, opfPath)
        if (!opfFile.isFile) throw IOException("This EPUB is missing its content file ($opfPath).")
        return parseOpf(readFileBounded(opfFile), opfPath) { href ->
            File(rootDir, href).takeIf { it.isFile }?.let { readFileBounded(it) }
        }
    }

    private fun keepTextEntry(name: String): Boolean {
        val extension = name.substringAfterLast('.', "").lowercase()
        return extension !in BINARY_EXTENSIONS
    }

    private fun readBounded(input: InputStream, declaredSize: Long): ByteArray {
        // Only use the declared size as a hint: a lying header must not force
        // a large allocation, and the real cap is enforced while reading.
        val initial = declaredSize.coerceIn(0L, 1024L * 1024L).toInt()
        val out = ByteArrayOutputStream(initial)
        val buffer = ByteArray(16 * 1024)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > MAX_ENTRY_BYTES) {
                throw IOException("An EPUB entry is too large to read safely.")
            }
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    private fun copyBounded(input: InputStream, output: OutputStream): Long {
        val buffer = ByteArray(32 * 1024)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > MAX_ENTRY_BYTES) {
                throw IOException("An EPUB entry is too large to extract safely.")
            }
            output.write(buffer, 0, read)
        }
        return total
    }

    private fun readFileBounded(file: File): ByteArray {
        if (file.length() > MAX_ENTRY_BYTES) {
            throw IOException("EPUB file is too large to read safely: ${file.name}")
        }
        // Stream through the same running cap so a file growing between the
        // size check and the read cannot force one oversized allocation.
        return file.inputStream().use { input -> readBounded(input, file.length()) }
    }

    private fun opfPathFromContainer(bytes: ByteArray): String? {
        val doc = parseXml(bytes) ?: return null
        val rootfiles = doc.getElementsByTagNameNS("*", "rootfile")
        for (index in 0 until rootfiles.length) {
            val element = rootfiles.item(index) as? Element ?: continue
            val fullPath = element.getAttribute("full-path").trim()
            if (fullPath.isNotBlank()) return fullPath.replace('\\', '/')
        }
        return null
    }

    private fun parseOpf(
        opfBytes: ByteArray,
        opfPath: String,
        resolve: (href: String) -> ByteArray?,
    ): EpubBook {
        val doc = parseXml(opfBytes) ?: throw IOException("This EPUB content file could not be read.")
        val opfDir = opfPath.substringBeforeLast('/', "")

        var title = ""
        val metadataNodes = doc.getElementsByTagNameNS("*", "metadata")
        if (metadataNodes.length > 0) {
            val metadata = metadataNodes.item(0) as? Element
            val children = metadata?.childNodes
            if (children != null) {
                for (index in 0 until children.length) {
                    val child = children.item(index) as? Element ?: continue
                    if (child.localName == "title") {
                        title = child.textContent?.trim().orEmpty()
                        if (title.isNotBlank()) break
                    }
                }
            }
        }

        val manifest = mutableMapOf<String, Pair<String, String>>()
        val itemNodes = doc.getElementsByTagNameNS("*", "item")
        for (index in 0 until itemNodes.length) {
            val item = itemNodes.item(index) as? Element ?: continue
            val id = item.getAttribute("id").trim()
            val href = item.getAttribute("href").trim()
            if (id.isBlank() || href.isBlank()) continue
            manifest[id] = normalizeHref(opfDir, href) to item.getAttribute("media-type").trim()
        }

        val chapters = mutableListOf<EpubChapter>()
        val spineNodes = doc.getElementsByTagNameNS("*", "itemref")
        for (index in 0 until spineNodes.length) {
            val itemref = spineNodes.item(index) as? Element ?: continue
            if (itemref.getAttribute("linear").equals("no", ignoreCase = true)) continue
            val idref = itemref.getAttribute("idref").trim()
            val (href, mediaType) = manifest[idref] ?: continue
            val bytes = resolve(href)
            val chapterTitle = bytes?.let { chapterTitle(it, href) } ?: fallbackTitle(href)
            chapters += EpubChapter(href, chapterTitle, mediaType)
        }
        if (chapters.isEmpty()) throw IOException("This EPUB has no readable chapters.")
        return EpubBook(title.ifBlank { "EPUB" }, opfPath, chapters)
    }

    private fun normalizeHref(opfDir: String, href: String): String {
        val decoded = runCatching { URLDecoder.decode(href, "UTF-8") }
            .getOrDefault(href).replace('\\', '/')
        val segments = mutableListOf<String>()
        if (opfDir.isNotBlank()) segments += opfDir.split('/').filter { it.isNotEmpty() && it != "." }
        for (segment in decoded.split('/')) {
            when {
                segment.isEmpty() || segment == "." -> Unit
                segment == ".." -> if (segments.isNotEmpty()) segments.removeAt(segments.lastIndex)
                else -> segments += segment
            }
        }
        return segments.joinToString("/")
    }

    fun chapterTitle(htmlBytes: ByteArray, href: String): String {
        val html = String(htmlBytes, Charsets.UTF_8)
        val title = Regex("""(?is)<title[^>]*>(.*?)</title>""").find(html)
            ?.groupValues?.get(1)
            ?.let { stripHtml(it) }
            ?.takeIf { it.isNotBlank() }
        if (!title.isNullOrBlank()) return title
        val heading = Regex("""(?is)<h[12][^>]*>(.*?)</h[12]>""").find(html)
            ?.groupValues?.get(1)
            ?.let { stripHtml(it) }
            ?.takeIf { it.isNotBlank() }
        return heading ?: fallbackTitle(href)
    }

    private fun fallbackTitle(href: String): String =
        href.substringAfterLast('/').substringBeforeLast('.')
            .replace('_', ' ').replace('-', ' ').trim()
            .ifBlank { "Chapter" }

    /** Plain text of one chapter document (scripts/styles removed, entities decoded). */
    fun chapterText(htmlBytes: ByteArray): String =
        stripHtml(String(htmlBytes, Charsets.UTF_8))

    fun stripHtml(html: String): String {
        val withoutScript = html.replace(Regex("(?is)<script\\b[^>]*>.*?</script>"), " ")
        val withoutStyle = withoutScript.replace(Regex("(?is)<style\\b[^>]*>.*?</style>"), " ")
        val withoutTags = withoutStyle.replace(Regex("(?is)<[^>]+>"), " ")
        return collapse(decodeEntities(withoutTags))
    }

    private fun decodeEntities(text: String): String {
        var result = text
            .replace("&nbsp;", " ")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&#39;", "'")
        result = Regex("""&#x([0-9a-fA-F]+);""").replace(result) { match ->
            match.groupValues[1].toIntOrNull(16)?.let { codePoint(it) } ?: match.value
        }
        result = Regex("""&#(\d+);""").replace(result) { match ->
            match.groupValues[1].toIntOrNull()?.let { codePoint(it) } ?: match.value
        }
        return result.replace("&amp;", "&")
    }

    private fun codePoint(code: Int): String? =
        if (code in 0..0x10FFFF) String(Character.toChars(code)) else null

    private fun collapse(text: String): String =
        text.replace(Regex("[\\t\\x0B\\f\\r ]+"), " ")
            .replace(Regex(" *\\n *"), "\n")
            .replace(Regex("\\n{3,}"), "\n\n")
            .trim()

    private fun parseXml(bytes: ByteArray): Document? = runCatching {
        val factory = DocumentBuilderFactory.newInstance()
        factory.isNamespaceAware = true
        val builder = factory.newDocumentBuilder()
        builder.parse(ByteArrayInputStream(bytes))
    }.getOrNull()
}
