package com.example.arkmobile.library

import com.example.arkmobile.R
import java.io.File

/**
 * Search, filter, and sort for My Library and the Settings library list.
 *
 * A subject category matches only a file under one of the three storage branches
 * whose second path segment is that category. Files in 09_Review_Unclassified
 * stay out of those nine filters.
 */
object LibraryFileQuery {

    enum class Sort {
        NAME_ASC,
        NAME_DESC,
        LARGEST,
        SMALLEST,
        NEWEST,
        OLDEST,
        TYPE,
    }

    const val FILTER_ALL = ""
    const val FILTER_DOCUMENTS = "branch:02_DOCUMENTS"
    const val FILTER_ZIM = "branch:03_ZIM_ARCHIVES"
    const val FILTER_MAPS = "branch:04_MAPS"
    const val FILTER_UNCATEGORIZED = "uncategorized"

    private val subjectCategoryIds = LibraryPaths.categoryLabels.map { it.first }.toSet()

    /** Spinner order shared by My Library and the Settings library list. */
    fun filterChoices(): List<String> = listOf(
        FILTER_ALL,
        FILTER_DOCUMENTS,
        FILTER_ZIM,
        FILTER_MAPS,
    ) + LibraryPaths.categoryLabels.map { it.first } + FILTER_UNCATEGORIZED

    fun filterLabelRes(filterId: String): Int = when (filterId) {
        FILTER_DOCUMENTS -> R.string.library_branch_documents
        FILTER_ZIM -> R.string.library_branch_zim
        FILTER_MAPS -> R.string.library_branch_maps
        FILTER_UNCATEGORIZED -> R.string.library_filter_uncategorized
        else -> R.string.library_category_all
    }

    fun listed(files: List<File>): List<File> {
        return files.filter { file ->
            file.isFile &&
                !file.name.endsWith(".partial") &&
                !file.name.endsWith(".extracted.txt") &&
                file.parentFile?.name != "extracted" &&
                file.name != "library_catalog.json" &&
                !file.name.endsWith(".json.tmp")
        }
    }

    fun apply(
        libraryDir: File,
        files: List<File>,
        query: String,
        filterId: String,
        sort: Sort,
    ): List<File> {
        val needle = query.trim()
        val matched = files.filter { file ->
            matchesQuery(file, needle) && matchesFilter(libraryDir, file, filterId)
        }
        return sortFiles(matched, sort)
    }

    fun applyGroups(
        libraryDir: File,
        files: List<File>,
        query: String,
        filterId: String,
        sort: Sort,
    ): List<LibraryFileGroup> {
        val needle = query.trim()
        val groups = LibraryFileGroup.group(
            files.filter { file -> matchesFilter(libraryDir, file, filterId) },
        )
        val matched = groups.filter { group ->
            needle.isEmpty() ||
                group.title.contains(needle, ignoreCase = true) ||
                group.files.any { matchesQuery(it, needle) }
        }
        return sortGroups(matched, sort)
    }

    /** Sort grouped titles, using the whole bundle's size and newest/oldest times. */
    fun sortGroups(groups: List<LibraryFileGroup>, sort: Sort): List<LibraryFileGroup> {
        val byTitle = compareBy<LibraryFileGroup> { it.title.lowercase() }.thenBy { it.key }
        return when (sort) {
            Sort.NAME_ASC -> groups.sortedWith(byTitle)
            Sort.NAME_DESC -> groups.sortedWith(byTitle.reversed())
            Sort.LARGEST -> groups.sortedWith(compareByDescending<LibraryFileGroup> { it.sizeBytes }.then(byTitle))
            Sort.SMALLEST -> groups.sortedWith(compareBy<LibraryFileGroup> { it.sizeBytes }.then(byTitle))
            Sort.NEWEST -> groups.sortedWith(compareByDescending<LibraryFileGroup> { it.newestModifiedMs }.then(byTitle))
            Sort.OLDEST -> groups.sortedWith(compareBy<LibraryFileGroup> { it.oldestModifiedMs }.then(byTitle))
            Sort.TYPE -> groups.sortedWith(
                compareBy<LibraryFileGroup> { it.primary.extension.lowercase() }.then(byTitle),
            )
        }
    }

    fun matchesQuery(file: File, query: String): Boolean {
        if (query.isEmpty()) return true
        if (file.name.contains(query, ignoreCase = true)) return true
        // Rows show underscores as spaces, so let the query match that wording too.
        return LibraryFileLabel.readableName(file.nameWithoutExtension)
            .contains(query, ignoreCase = true)
    }

    fun matchesFilter(libraryDir: File, file: File, filterId: String): Boolean {
        if (filterId.isEmpty()) return true
        if (filterId == FILTER_UNCATEGORIZED) return isUncategorized(libraryDir, file)
        if (filterId.startsWith("branch:")) {
            return matchesBranch(libraryDir, file, filterId.removePrefix("branch:"))
        }
        return matchesSubjectCategory(libraryDir, file, filterId)
    }

    fun sortFiles(files: List<File>, sort: Sort): List<File> {
        val byName = compareBy<File> { it.name.lowercase() }
        return when (sort) {
            Sort.NAME_ASC -> files.sortedWith(byName)
            Sort.NAME_DESC -> files.sortedWith(byName.reversed())
            Sort.LARGEST -> files.sortedWith(compareByDescending<File> { it.length() }.then(byName))
            Sort.SMALLEST -> files.sortedWith(compareBy<File> { it.length() }.then(byName))
            Sort.NEWEST -> files.sortedWith(compareByDescending<File> { it.lastModified() }.then(byName))
            Sort.OLDEST -> files.sortedWith(compareBy<File> { it.lastModified() }.then(byName))
            Sort.TYPE -> files.sortedWith(compareBy<File> { it.extension.lowercase() }.then(byName))
        }
    }

    private fun matchesBranch(libraryDir: File, file: File, branch: String): Boolean {
        val relative = libraryRelative(libraryDir, file) ?: return false
        val parts = relative.split('\\', '/').filter { it.isNotBlank() }
        val stored = LibraryPaths.storageBranch(file)
        if (stored != null && stored in parts) return stored == branch
        val first = parts.firstOrNull() ?: return false
        return when (branch) {
            "02_DOCUMENTS" -> first == "documents"
            "04_MAPS" -> first == "maps"
            else -> false
        }
    }

    /**
     * The library-relative top folder must be a storage branch, and the second
     * segment must be [categoryId]. A category-looking folder under documents/
     * or anywhere else does not match.
     */
    private fun matchesSubjectCategory(libraryDir: File, file: File, categoryId: String): Boolean {
        if (categoryId !in LibraryPaths.categories) return false
        val relative = libraryRelative(libraryDir, file) ?: return false
        if (LibraryPaths.categoryId(relative) != categoryId) return false
        val top = relative.split('\\', '/').firstOrNull { it.isNotBlank() }
        return top in LibraryPaths.storageBranches
    }

    /**
     * No nine-category assignment. That is a missing category segment, or
     * 09_Review_Unclassified, which is kept out of [LibraryPaths.categoryLabels].
     * 09_Other_Interests remains its own category.
     */
    private fun isUncategorized(libraryDir: File, file: File): Boolean {
        val relative = libraryRelative(libraryDir, file) ?: return false
        return LibraryPaths.categoryId(relative) !in subjectCategoryIds
    }

    private fun libraryRelative(libraryDir: File, file: File): String? {
        val relative = try {
            file.relativeTo(libraryDir).path
        } catch (_: IllegalArgumentException) {
            return null
        }
        val parts = relative.split('\\', '/').filter { it.isNotBlank() }
        if (parts.isEmpty() || parts.any { it == ".." || it == "." }) return null
        return relative
    }
}
