package com.example.arkmobile.library

import java.io.File

/**
 * The Readiness Library (https://readyisonyou.com/library/).
 * Shelves and files come from the public `/library/list` catalog. Hosted
 * files download from this site. Linked files download from the publisher
 * when the link is a PDF, EPUB, or other file this library can store.
 */
object ReadinessLibraryCatalog {

    const val LIST_URL = "https://readyisonyou.com/library/list"
    private const val FILE_ROOT = "https://readyisonyou.com/library/file/"
    private const val CACHE_NAME = "readiness_library.json"

    private val folders = mapOf(
        "fema-and-ready-gov" to "01_Preparedness_Survival",
        "army-field-manuals" to "01_Preparedness_Survival",
        "cdc-health-and-preparedness" to "02_Medical_Health",
        "home-canning-usda" to "03_Food_Cooking",
        "weather-safety-nws" to "01_Preparedness_Survival",
        "field-manuals-and-government-guides" to "01_Preparedness_Survival",
        "red-cross" to "02_Medical_Health",
        "homesteading-and-farming-attra" to "03_Food_Cooking",
        "extension-tennessee" to "03_Food_Cooking",
        "extension-arkansas" to "03_Food_Cooking",
        "extension-mississippi-state" to "03_Food_Cooking",
        "extension-nc-state" to "03_Food_Cooking",
        "extension-oregon-state" to "03_Food_Cooking",
        "extension-utah-state" to "03_Food_Cooking",
        "field-medicine-and-survival-guides" to "02_Medical_Health",
        "grid-down-skills-government-manuals" to "01_Preparedness_Survival",
        "foraging-government-guides" to "06_Nature_Outdoor_Geography",
        "foraging-extension-and-state-guides" to "06_Nature_Outdoor_Geography",
        "vintage-books-canning-camp-workshop-and-kitchen" to "03_Food_Cooking",
        "dig-for-victory-wwii-garden-leaflets" to "03_Food_Cooking",
        "livestock-and-homesteading" to "03_Food_Cooking",
    )

    fun folderId(shelfId: String): String = folders[shelfId] ?: "01_Preparedness_Survival"

    fun load(libraryDir: File, force: Boolean): TopicCatalog = TopicCatalogLoader.load(
        libraryDir = libraryDir,
        cacheName = CACHE_NAME,
        url = LIST_URL,
        accept = "application/json, text/plain",
        force = force,
        parse = ::parse,
    )

    fun parse(json: String): TopicCatalog {
        val root = JsonLite.parse(json) as? Map<*, *> ?: return TopicCatalog.EMPTY
        val shelves = root["shelves"] as? List<*> ?: return TopicCatalog.EMPTY
        val topics = mutableListOf<String>()
        val files = mutableListOf<TopicFile>()
        for (rawShelf in shelves) {
            val shelf = rawShelf as? Map<*, *> ?: continue
            val topic = (shelf["name"] as? String)?.trim().orEmpty()
            val shelfId = (shelf["id"] as? String)?.trim().orEmpty()
            if (topic.isEmpty()) continue
            val items = shelf["items"] as? List<*> ?: continue
            val folder = folderId(shelfId)
            var added = 0
            for (rawItem in items) {
                val item = rawItem as? Map<*, *> ?: continue
                val file = fileFrom(item, topic, folder) ?: continue
                files += file
                added += 1
            }
            if (added > 0) topics += topic
        }
        return TopicCatalog(topics, files)
    }

    private fun fileFrom(item: Map<*, *>, topic: String, folder: String): TopicFile? {
        val title = (item["t"] as? String)?.trim().orEmpty()
        if (title.isEmpty()) return null
        val hosted = (item["f"] as? String)?.trim().orEmpty()
        val linked = (item["u"] as? String)?.trim().orEmpty()
        val bytes = (item["b"] as? Number)?.toLong()?.coerceAtLeast(0L) ?: 0L
        val (url, extension, key) = when {
            hosted.isNotEmpty() -> {
                val ext = TopicFiles.extensionOf(hosted)
                if (ext.isEmpty()) return null
                Triple(FILE_ROOT + HtmlSnips.encodePath(hosted), ext, hosted)
            }
            linked.isNotEmpty() -> {
                val ext = TopicFiles.extensionOf(linked)
                if (ext.isEmpty()) return null
                Triple(linked, ext, linked)
            }
            else -> return null
        }
        return TopicFile(
            id = TopicFiles.idFor(key),
            topic = topic,
            title = title,
            url = url,
            extension = extension,
            // The catalog's numeric byte field is authoritative; sizeLabel is
            // only the formatted version shown beside the row.
            exactSizeBytes = bytes,
            sizeLabel = TopicFiles.sizeLabel(bytes),
            folderId = folder,
        )
    }
}
