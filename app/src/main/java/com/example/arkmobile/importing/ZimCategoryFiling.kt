package com.example.arkmobile.importing

import com.example.arkmobile.library.LibraryContentAnalyzer
import com.example.arkmobile.library.LibraryPaths
import com.example.arkmobile.library.ZimArchive
import com.example.arkmobile.library.ZimText

/**
 * Chooses a ZIM folder from archive text.
 * An explicit category is kept. A null classification stays unfiled so placement
 * uses 03_ZIM_ARCHIVES/09_Other_Interests. 09_Review_Unclassified is not a result.
 * The whole sampled archive is analyzed, so a name without a category word still
 * files when the articles clearly cover one subject.
 */
internal object ZimCategoryFiling {

    private const val MAX_CHARS = 24_000
    private const val MAX_ARTICLES = 8
    private const val MAX_ARTICLE_CHARS = 4_000

    private val acceptedIds = LibraryPaths.categoryLabels.map { it.first }.toSet()

    fun sample(archive: ZimArchive): String {
        val parts = ArrayList<String>()
        var used = 0
        val metadata = ZimText.stripHtml(archive.metadataText()).trim()
        if (metadata.isNotEmpty()) {
            parts += metadata.take(MAX_CHARS)
            used += parts.last().length
        }
        if (used >= MAX_CHARS) return parts.joinToString("\n")
        for (path in archive.textPaths(MAX_ARTICLES)) {
            if (used >= MAX_CHARS) break
            val item = archive.get(path) ?: continue
            if (item.tooLarge || item.bytes.isEmpty()) continue
            val plain = ZimText.plain(item.mime, item.bytes).take(MAX_ARTICLE_CHARS).trim()
            if (plain.isEmpty()) continue
            parts += plain
            used += plain.length
        }
        return parts.joinToString("\n").take(MAX_CHARS)
    }

    fun folderId(explicitCategory: String, fileName: String, sample: String): String {
        if (explicitCategory.isNotEmpty() && explicitCategory != LibraryPaths.AUTO_CATEGORY) {
            return explicitCategory
        }
        val id = LibraryContentAnalyzer.analyze(fileName, sample, "zim").detectedCategoryId ?: return ""
        if (id !in acceptedIds) return ""
        return id
    }
}
