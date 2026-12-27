package com.example.arkmobile.library

import com.example.arkmobile.R
import java.io.File

/**
 * Places a downloaded file in the same library folders the catalog already uses.
 * The extension decides the top folder. The user picks the category.
 */
object LibraryPaths {

    /** Import setting value that asks the analyzer to choose a category from the content. */
    const val AUTO_CATEGORY = "auto"

    /** Catch-all used when the analyzer cannot prove a more specific subject. */
    const val OTHER_INTERESTS = "09_Other_Interests"

    val categories = listOf(
        "01_Preparedness_Survival",
        "02_Medical_Health",
        "03_Food_Cooking",
        "04_Engineering_Technology",
        "05_Science_Education",
        "06_Nature_Outdoor_Geography",
        "07_Security_Privacy",
        "08_General_Reference",
        "09_Other_Interests",
        "09_Review_Unclassified",
    )

    /** Folder id to the name shown in Download Center. Review stays out of the picker. */
    val categoryLabels = listOf(
        "04_Engineering_Technology" to "Engineering & Technology",
        "03_Food_Cooking" to "Food & Cooking",
        "08_General_Reference" to "General Reference",
        "02_Medical_Health" to "Medical & Health",
        "06_Nature_Outdoor_Geography" to "Nature, Outdoor & Geography",
        "09_Other_Interests" to "Other Interests",
        "01_Preparedness_Survival" to "Preparedness & Survival",
        "05_Science_Education" to "Science & Education",
        "07_Security_Privacy" to "Security & Privacy",
    )

    val storageBranches = listOf("02_DOCUMENTS", "03_ZIM_ARCHIVES", "04_MAPS")

    /** Display name for a subject category, or null for the review folder. */
    fun labelFor(categoryId: String?): String? =
        categoryLabels.firstOrNull { it.first == categoryId }?.second

    /** The nine categories shown in every picker. Review is deliberately excluded. */
    fun subjectCategories(): List<String> = categoryLabels.map { it.first }

    const val SUPPORTED_SUMMARY =
        "Documents: TXT, Markdown, PDF, DOC, DOCX, RTF, ODT, EPUB, MOBI, HTML, CSV, JSON, XML, XLS, XLSX, ODS, PPT, PPTX, and YAML. Maps: MBTiles, GPX, KML. Archives: ZIM. ZIP archives are unpacked into the library."

    fun normalizeExtension(extension: String): String {
        val clean = extension.lowercase().trim().trimStart('.')
        return if (clean.isEmpty()) "" else ".$clean"
    }

    fun topFolder(extension: String): String? = when (normalizeExtension(extension)) {
        ".zim" -> "03_ZIM_ARCHIVES"
        ".mbtiles", ".gpx", ".kml" -> "04_MAPS"
        ".pdf", ".txt", ".md", ".markdown", ".mdown", ".doc", ".docx", ".rtf", ".odt",
        ".epub", ".mobi", ".html", ".htm", ".csv", ".json", ".xml", ".yaml", ".yml",
        ".xlsx", ".xls", ".ods", ".pptx", ".ppt" -> "02_DOCUMENTS"
        else -> null
    }

    fun canStore(extension: String): Boolean = topFolder(extension) != null

    fun opensInMapViewer(extension: String): Boolean =
        normalizeExtension(extension) in setOf(".mbtiles", ".gpx", ".kml")

    /** Top folder, category folder, then the file. Imports outside that layout have no category. */
    fun categoryId(relativePath: String): String? {
        val parts = relativePath.split('\\', '/').filter { it.isNotBlank() }
        if (parts.size < 3) return null
        return parts[1].takeIf { it in categories }
    }

    fun branchTitleRes(branch: String): Int = when (branch) {
        "03_ZIM_ARCHIVES" -> R.string.library_branch_zim
        "04_MAPS" -> R.string.library_branch_maps
        else -> R.string.library_branch_documents
    }

    fun storageBranch(file: File): String? {
        var current = file.parentFile
        while (current != null) {
            if (current.name in storageBranches) return current.name
            current = current.parentFile
        }
        return null
    }

    /**
     * Every saved file under this category, across documents, ZIM archives, and maps.
     */
    fun filesInCategory(libraryDir: File, categoryId: String): List<File> {
        if (categoryId !in categories) return emptyList()
        return storageBranches.flatMap { branch ->
            val folder = File(File(libraryDir, branch), categoryId)
            if (!folder.isDirectory) {
                emptyList()
            } else {
                folder.walkTopDown().filter { isListedFile(it) }.toList()
            }
        }.sortedBy { it.name.lowercase() }
    }

    private fun isListedFile(file: File): Boolean {
        return file.isFile &&
            !file.name.endsWith(".partial") &&
            !file.name.endsWith(".extracted.txt") &&
            file.parentFile?.name != "extracted" &&
            file.name != "library_catalog.json" &&
            file.name != "wikipedia_downloads.json" &&
            !file.name.endsWith(".json.tmp")
    }

    fun sanitizeFileName(name: String): String {
        val base = name.substringAfterLast('/').substringAfterLast('\\').trim()
        val cleaned = buildString(base.length) {
            for (ch in base) {
                append(
                    if (ch.isLetterOrDigit() || ch in " ._-()[]") ch else '_',
                )
            }
        }.trim().trim('.')
        if (cleaned.isBlank() || cleaned == "." || cleaned == "..") return ""
        return cleaned.take(180)
    }

    fun place(libraryDir: File, category: String, fileName: String, extension: String): Placed? {
        if (category !in categories) return null
        val safeName = sanitizeFileName(fileName)
        if (safeName.isBlank()) return null
        val top = topFolder(extension) ?: return null
        val ext = normalizeExtension(extension)
        if (!safeName.lowercase().endsWith(ext)) return null
        val destination = File(File(File(libraryDir, top), category), safeName)
        return Placed(
            destination = destination,
            partial = File(destination.parentFile, "$safeName.partial"),
            relativePath = "$top\\$category\\$safeName",
            extension = ext,
            fileName = safeName,
        )
    }

    fun isInside(root: File, child: File): Boolean {
        val rootPath = root.canonicalFile
        var current: File? = child.canonicalFile
        while (current != null) {
            if (current == rootPath) return true
            current = current.parentFile
        }
        return false
    }

    data class Placed(
        val destination: File,
        val partial: File,
        val relativePath: String,
        val extension: String,
        val fileName: String,
    )
}
