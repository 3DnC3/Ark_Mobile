package com.example.arkmobile.library

import java.io.File

/**
 * Survival Codex library (https://survivalcodex.com/pages/library).
 * Topics and document pages are read from the library page. The PDF link
 * lives on each document page, so a file with [TopicFile.needsResolve] is
 * resolved once, when the user downloads it.
 * The snapshot below is the published 49-document library, used when the
 * site cannot be read.
 */
object SurvivalCodexCatalog {

    const val PAGE_URL = "https://survivalcodex.com/pages/library"
    const val ORIGIN = "https://survivalcodex.com"
    private const val CACHE_NAME = "survival_codex.html"

    private val folders = mapOf(
        "FIRST AID" to "02_Medical_Health",
        "WATER" to "01_Preparedness_Survival",
        "FOOD" to "03_Food_Cooking",
        "SURVIVAL" to "01_Preparedness_Survival",
        "NAVIGATION" to "06_Nature_Outdoor_Geography",
        "HAZARDS" to "01_Preparedness_Survival",
        "WEATHER" to "01_Preparedness_Survival",
        "SANITATION" to "02_Medical_Health",
        "PREPAREDNESS" to "01_Preparedness_Survival",
    )

    private val TOKEN = Regex(
        """<h2[^>]*>(.*?)</h2>|<a\b[^>]*href\s*=\s*["']([^"']+)["'][^>]*>(.*?)</a>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )
    private val H3 = Regex("""<h3[^>]*>(.*?)</h3>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val FILE_HREF = Regex(
        """href\s*=\s*["']([^"']+\.(pdf|epub)(?:\?[^"']*)?)["']""",
        RegexOption.IGNORE_CASE,
    )
    private val SIZE = Regex("""(\d+(?:\.\d+)?)\s*(kB|KB|MB|GB)""", RegexOption.IGNORE_CASE)

    fun folderId(topic: String): String = folders[topic.trim().uppercase()] ?: "01_Preparedness_Survival"

    fun load(libraryDir: File, force: Boolean): TopicCatalog = TopicCatalogLoader.load(
        libraryDir = libraryDir,
        cacheName = CACHE_NAME,
        url = PAGE_URL,
        accept = "text/html,application/xhtml+xml",
        force = force,
        parse = ::parse,
        fallback = ::snapshot,
    )

    fun parse(html: String): TopicCatalog {
        val topics = mutableListOf<String>()
        val files = mutableListOf<TopicFile>()
        var topic = ""
        val seen = mutableSetOf<String>()
        for (match in TOKEN.findAll(html)) {
            val heading = match.groupValues[1]
            if (heading.isNotEmpty()) {
                val name = HtmlSnips.stripTags(heading).trim()
                topic = if (isTopic(name)) name.uppercase() else ""
                continue
            }
            if (topic.isEmpty()) continue
            val href = HtmlSnips.unescape(match.groupValues[2]).trim()
            val slug = librarySlug(href) ?: continue
            if (!seen.add(slug)) continue
            val inner = match.groupValues[3]
            val direct = directFile(inner)
            val title = titleFrom(inner, slug)
            val sizeLabel = SIZE.find(HtmlSnips.stripTags(inner))?.value?.replace("kB", "KB", ignoreCase = true)
                ?.let { FileSizeLabelsText.normalize(it) }
                .orEmpty()
            if (topics.lastOrNull() != topic) topics += topic
            files += TopicFile(
                id = slug,
                topic = topic,
                title = title,
                url = direct?.first ?: HtmlSnips.absolute(href, ORIGIN),
                extension = direct?.second ?: "pdf",
                // The site publishes only a rounded display size such as
                // "1.6 MB". Treat the exact size as unknown; the HTTP
                // Content-Length is authoritative during the download.
                exactSizeBytes = 0L,
                sizeLabel = sizeLabel,
                folderId = folderId(topic),
                needsResolve = direct == null,
            )
        }
        return if (files.isEmpty()) TopicCatalog.EMPTY else TopicCatalog(topics, files)
    }

    /**
     * The first PDF on a document page, or an EPUB when the page has no PDF.
     * Returns the absolute URL and the extension.
     */
    fun fileFromDocument(html: String): Pair<String, String>? {
        val matches = FILE_HREF.findAll(html).map { match ->
            HtmlSnips.absolute(match.groupValues[1], ORIGIN) to match.groupValues[2].lowercase()
        }.toList()
        return matches.firstOrNull { it.second == "pdf" } ?: matches.firstOrNull()
    }

    fun snapshot(): TopicCatalog {
        val files = SNAPSHOT.map { (topic, title, slug, sizeLabel) ->
            TopicFile(
                id = slug,
                topic = topic,
                title = title,
                url = "$ORIGIN/pages/library/$slug",
                extension = "pdf",
                exactSizeBytes = 0L,
                sizeLabel = sizeLabel,
                folderId = folderId(topic),
                needsResolve = true,
            )
        }
        return TopicCatalog(folders.keys.toList(), files)
    }

    private fun isTopic(name: String): Boolean = name.uppercase() in folders

    private fun librarySlug(href: String): String? {
        val path = href.substringBefore('?').substringBefore('#')
        val marker = "/pages/library/"
        val at = path.indexOf(marker)
        if (at < 0) return null
        val slug = path.substring(at + marker.length).trim('/')
        if (slug.isEmpty() || slug.contains('/')) return null
        return slug
    }

    private fun titleFrom(inner: String, slug: String): String {
        val heading = H3.find(inner)?.let { HtmlSnips.stripTags(it.groupValues[1]) }.orEmpty()
        if (heading.isNotEmpty()) return heading
        val text = HtmlSnips.stripTags(inner)
        return text.take(140).ifBlank { slug }
    }

    private fun directFile(inner: String): Pair<String, String>? {
        val matches = FILE_HREF.findAll(inner).map { match ->
            HtmlSnips.absolute(match.groupValues[1], ORIGIN) to match.groupValues[2].lowercase()
        }.toList()
        return matches.firstOrNull { it.second == "pdf" } ?: matches.firstOrNull()
    }

    private val SNAPSHOT = listOf(
        row("FIRST AID", "Army Techniques Publication for Casualty Response, Tactical Combat Casualty Care, and First Aid", "atp-4-02-11-casualty-response-tccc-first-aid", "12.1 MB"),
        row("FIRST AID", "About Heat and Your Health", "cdc-about-heat-and-your-health", ""),
        row("FIRST AID", "Preventing Hypothermia", "cdc-preventing-hypothermia", ""),
        row("FIRST AID", "First Aid", "fm-4-25-11-first-aid", "2.6 MB"),
        row("WATER", "Drinking Water Advisories", "cdc-drinking-water-advisories", ""),
        row("WATER", "Creating and Storing an Emergency Water Supply", "cdc-emergency-water-supply", ""),
        row("WATER", "Choosing a Water Filter", "cdc-home-water-filters", ""),
        row("WATER", "How Water Treatment Works", "cdc-how-water-treatment-works", ""),
        row("WATER", "Treating Water in the Backcountry", "cdc-water-treatment-backcountry", ""),
        row("WATER", "Before You Go in the Water", "nws-before-you-go-in-the-water-rip-current", ""),
        row("WATER", "Cold Water Hazards and Safety", "nws-cold-water-hazards-and-safety", ""),
        row("WATER", "How to Avoid Getting Caught in a Rip Current", "nws-how-to-avoid-getting-caught-in-a-rip-current", ""),
        row("FOOD", "Eat Safe Food after a Power Outage", "cdc-eat-safe-food-after-power-outage", "1.6 MB"),
        row("FOOD", "Keep Food Safe After a Disaster or Emergency", "cdc-keep-food-safe-after-disaster-or-emergency", ""),
        row("FOOD", "Complete Guide to Home Canning", "usda-aib-539-complete-guide-to-home-canning", "16.5 MB"),
        row("SURVIVAL", "Are You Ready? An In-Depth Guide to Citizen Preparedness", "fema-are-you-ready-guide", "4.0 MB"),
        row("SURVIVAL", "Hike Smart", "nps-hike-smart", ""),
        row("SURVIVAL", "Outdoor Emergency Plan", "nps-outdoor-emergency-plan", "0.6 MB"),
        row("SURVIVAL", "Know Before You Go", "usfs-know-before-you-go", ""),
        row("NAVIGATION", "Map Reading and Land Navigation", "fm-3-25-26-land-navigation", "8.2 MB"),
        row("HAZARDS", "Carbon Monoxide Poisoning Basics", "cdc-carbon-monoxide-poisoning-basics", ""),
        row("HAZARDS", "Homeowner's and Renter's Guide to Mold Cleanup After Disasters", "cdc-homeowners-renters-guide-mold-cleanup-after-disasters", "3.0 MB"),
        row("HAZARDS", "Decontamination for Yourself and Others", "cdc-radiation-decontamination-infographic", "0.5 MB"),
        row("HAZARDS", "What to Do in a Chemical Emergency", "cdc-what-to-do-in-a-chemical-emergency", ""),
        row("HAZARDS", "Be Prepared for a Tsunami", "fema-v-1011-be-prepared-for-a-tsunami", "0.3 MB"),
        row("HAZARDS", "Flood Safety Tips and Resources", "nws-flood-safety", ""),
        row("HAZARDS", "Tsunami Safety", "nws-tsunami-safety", ""),
        row("HAZARDS", "Earthquakes", "ready-earthquakes", ""),
        row("HAZARDS", "Floods", "ready-floods", ""),
        row("HAZARDS", "Chemicals and Hazardous Materials Incidents", "ready-hazmat-chemicals-hazardous-materials-incidents", ""),
        row("HAZARDS", "Nuclear Detonation Safety: Food, Drinking Water and Medicine", "ready-nuclear-detonation-safety-food-water-medicine", "0.6 MB"),
        row("HAZARDS", "Radiation Emergencies", "ready-radiation-emergencies", ""),
        row("HAZARDS", "Tsunamis", "ready-tsunamis", ""),
        row("HAZARDS", "Wildfires", "ready-wildfires", ""),
        row("WEATHER", "Hurricane Safety Tips and Resources", "nws-hurricane-safety-tips-and-resources", ""),
        row("WEATHER", "Lightning Safety for You and Your Family", "nws-lightning-safety-for-you-and-your-family", "2.0 MB"),
        row("WEATHER", "Lightning Safety Tips and Resources", "nws-lightning-safety-tips-and-resources", ""),
        row("WEATHER", "Tornado Safety", "nws-tornado-safety", ""),
        row("WEATHER", "Lightning Safety When Working Outdoors", "osha-fs-3863-lightning-safety-working-outdoors", "0.7 MB"),
        row("WEATHER", "Extreme Heat", "ready-heat", ""),
        row("WEATHER", "Winter Weather", "ready-winter-weather", ""),
        row("SANITATION", "Personal Hygiene During an Emergency", "cdc-personal-hygiene-emergency", ""),
        row("SANITATION", "Field Hygiene and Sanitation", "fm-21-10-field-hygiene", "8.3 MB"),
        row("PREPAREDNESS", "Your Disaster Checklist: Protect Your Personal Finances", "cfpb-disaster-checklist-worksheet", "0.5 MB"),
        row("PREPAREDNESS", "Safeguard Critical Documents and Valuables", "fema-p-1096-safeguard-critical-documents", "0.7 MB"),
        row("PREPAREDNESS", "Document and Insure Your Property", "fema-p-1097-document-and-insure-your-property", "0.8 MB"),
        row("PREPAREDNESS", "Be Prepared for a Financial Emergency", "fema-v-1005-be-prepared-financial-emergency", "0.3 MB"),
        row("PREPAREDNESS", "Build a Kit", "ready-build-a-kit", ""),
        row("PREPAREDNESS", "Financial Preparedness", "ready-financial-preparedness", ""),
    )

    private fun row(topic: String, title: String, slug: String, sizeLabel: String) =
        SnapshotRow(topic, title, slug, sizeLabel)

    private data class SnapshotRow(
        val topic: String,
        val title: String,
        val slug: String,
        val sizeLabel: String,
    )
}

/** Keeps size text in the form [com.example.arkmobile.storage.FileSizeLabels] reads. */
private object FileSizeLabelsText {
    fun normalize(raw: String): String = raw.trim().replace(Regex("""\s+"""), " ")
        .replace("kB", "KB", ignoreCase = false)
        .let { text ->
            if (text.endsWith("kb", ignoreCase = true) && !text.endsWith("KB")) {
                text.dropLast(2) + "KB"
            } else {
                text
            }
        }
}
