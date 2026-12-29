package com.example.arkmobile.library

import java.io.File

/**
 * Free guides from The Survival University
 * (https://thesurvivaluniversity.com/free-survival-guides-and-field-manuals/).
 * The page groups direct PDF links under topic sections.
 */
object SurvivalUniversityCatalog {

    const val PAGE_URL =
        "https://thesurvivaluniversity.com/free-survival-guides-and-field-manuals/"
    private const val ORIGIN = "https://thesurvivaluniversity.com"
    private const val CACHE_NAME = "survival_university.html"

    private val folders = mapOf(
        "guides-navigation" to "06_Nature_Outdoor_Geography",
        "guides-bushcraft" to "01_Preparedness_Survival",
        "guides-workshop" to "04_Engineering_Technology",
        "guides-hunting-trapping" to "06_Nature_Outdoor_Geography",
        "guides-natural-history" to "06_Nature_Outdoor_Geography",
        "guides-fishing-paddling" to "06_Nature_Outdoor_Geography",
        "guides-campfire" to "03_Food_Cooking",
        "guides-field-safety" to "02_Medical_Health",
        "guides-garden-homestead" to "03_Food_Cooking",
        "guides-food-water" to "03_Food_Cooking",
        "guides-home" to "01_Preparedness_Survival",
        "guides-radio" to "04_Engineering_Technology",
        "guides-weather" to "01_Preparedness_Survival",
        "guides-stress" to "02_Medical_Health",
    )

    private val SECTION = Regex("""<section\b([^>]*)>""", RegexOption.IGNORE_CASE)
    private val ID = Regex("""\bid\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val CLASS = Regex("""\bclass\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val H2 = Regex("""<h2[^>]*>(.*?)</h2>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val ROW = Regex(
        """<li\b[^>]*class\s*=\s*["'][^"']*tg-row[^"']*["'][^>]*>(.*?)</li>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )
    private val TITLE = Regex(
        """<h[34][^>]*>(.*?)</h[34]>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )
    private val HREF = Regex("""href\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
    private val PAGES = Regex("""(\d+)\s+pages""", RegexOption.IGNORE_CASE)

    fun folderId(sectionId: String): String = folders[sectionId] ?: "01_Preparedness_Survival"

    fun load(libraryDir: File, force: Boolean): TopicCatalog = TopicCatalogLoader.load(
        libraryDir = libraryDir,
        cacheName = CACHE_NAME,
        url = PAGE_URL,
        accept = "text/html,application/xhtml+xml",
        force = force,
        parse = ::parse,
    )

    fun parse(html: String): TopicCatalog {
        val opens = SECTION.findAll(html).toList()
        val topics = mutableListOf<String>()
        val files = mutableListOf<TopicFile>()
        for ((index, open) in opens.withIndex()) {
            val attrs = open.groupValues[1]
            val classes = CLASS.find(attrs)?.groupValues?.get(1).orEmpty()
            if (!classes.split(Regex("\\s+")).contains("tg-section")) continue
            val sectionId = ID.find(attrs)?.groupValues?.get(1).orEmpty()
            val end = opens.getOrNull(index + 1)?.range?.first ?: html.length
            val body = html.substring(open.range.last + 1, end)
            val topic = H2.find(body)?.let { HtmlSnips.stripTags(it.groupValues[1]) }.orEmpty()
            if (topic.isEmpty() || topic.equals("Browse by topic", ignoreCase = true)) continue
            val folder = folderId(sectionId)
            var added = 0
            for (row in ROW.findAll(body)) {
                val file = fileFrom(row.groupValues[1], topic, folder) ?: continue
                files += file
                added += 1
            }
            if (added > 0) topics += topic
        }
        return TopicCatalog(topics, files)
    }

    private fun fileFrom(row: String, topic: String, folder: String): TopicFile? {
        val href = HREF.find(row)?.groupValues?.get(1).orEmpty()
        if (href.isEmpty()) return null
        val url = HtmlSnips.absolute(href, ORIGIN)
        val extension = TopicFiles.extensionOf(url).ifEmpty { return null }
        val title = TITLE.find(row)?.let { HtmlSnips.stripTags(it.groupValues[1]) }
            ?.takeIf { it.isNotEmpty() }
            ?: return null
        val pages = PAGES.find(row)?.groupValues?.get(1)
        val sizeLabel = if (pages != null) "$pages pages" else "PDF"
        return TopicFile(
            id = TopicFiles.idFor(url),
            topic = topic,
            title = title,
            url = url,
            extension = extension,
            exactSizeBytes = 0L,
            sizeLabel = sizeLabel,
            folderId = folder,
        )
    }
}
