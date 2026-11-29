package com.example.arkmobile.library

import java.io.File

/**
 * Search, filter, and sort for the downloaded-file list in Settings.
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

    fun matchesQuery(file: File, query: String): Boolean {
        if (query.isEmpty()) return true
        return file.name.contains(query, ignoreCase = true)
    }

    fun matchesFilter(libraryDir: File, file: File, filterId: String): Boolean {
        if (filterId.isEmpty()) return true
        if (filterId.startsWith("branch:")) {
            val branch = filterId.removePrefix("branch:")
            val stored = LibraryPaths.storageBranch(file)
            if (stored != null) return stored == branch
            val parentName = file.parentFile?.name ?: return false
            return when (branch) {
                "02_DOCUMENTS" -> parentName == "documents"
                "04_MAPS" -> parentName == "maps"
                else -> false
            }
        }
        val relative = try {
            file.relativeTo(libraryDir).path
        } catch (_: IllegalArgumentException) {
            return false
        }
        return LibraryPaths.categoryId(relative) == filterId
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
}
