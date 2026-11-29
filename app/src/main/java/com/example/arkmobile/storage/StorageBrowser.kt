package com.example.arkmobile.storage

import com.example.arkmobile.importing.FileStreams
import com.example.arkmobile.library.LibraryPaths
import java.io.File

/**
 * Lists one folder and checks moves, copies, renames, and deletes
 * so they stay inside the storage roots the screen opened.
 */
object StorageBrowser {

    enum class Kind {
        ALL,
        FOLDERS,
        DOCUMENTS,
        MAPS,
        PICTURES,
        AUDIO,
        VIDEO,
        OTHER,
    }

    enum class Sort {
        NAME_ASC,
        NAME_DESC,
        LARGEST,
        SMALLEST,
        NEWEST,
        OLDEST,
        TYPE,
    }

    data class Entry(
        val file: File,
        val directory: Boolean,
        val size: Long,
        val modified: Long,
    )

    fun entries(directory: File): List<Entry>? {
        val children = try {
            directory.listFiles()
        } catch (e: SecurityException) {
            null
        } ?: return null
        return children.map { file ->
            val folder = file.isDirectory
            Entry(
                file = file,
                directory = folder,
                size = if (folder) 0L else file.length(),
                modified = file.lastModified(),
            )
        }
    }

    fun apply(entries: List<Entry>, query: String, kind: Kind, sort: Sort): List<Entry> {
        val needle = query.trim()
        val matched = entries.filter { entry ->
            matchesQuery(entry, needle) && matchesKind(entry, kind)
        }
        return sortEntries(matched, sort)
    }

    fun matchesQuery(entry: Entry, query: String): Boolean {
        if (query.isEmpty()) return true
        return entry.file.name.contains(query, ignoreCase = true)
    }

    fun matchesKind(entry: Entry, kind: Kind): Boolean {
        if (kind == Kind.ALL) return true
        if (entry.directory) return true
        if (kind == Kind.FOLDERS) return false
        return groupOf(entry.file.extension) == kind
    }

    fun sortEntries(entries: List<Entry>, sort: Sort): List<Entry> {
        val byName = compareBy<Entry> { it.file.name.lowercase() }
        val within = when (sort) {
            Sort.NAME_ASC -> byName
            Sort.NAME_DESC -> byName.reversed()
            Sort.LARGEST -> compareByDescending<Entry> { it.size }.then(byName)
            Sort.SMALLEST -> compareBy<Entry> { it.size }.then(byName)
            Sort.NEWEST -> compareByDescending<Entry> { it.modified }.then(byName)
            Sort.OLDEST -> compareBy<Entry> { it.modified }.then(byName)
            Sort.TYPE -> compareBy<Entry> { if (it.directory) "" else it.file.extension.lowercase() }.then(byName)
        }
        val foldersFirst = compareBy<Entry> { if (it.directory) 0 else 1 }
        return entries.sortedWith(foldersFirst.then(within))
    }

    fun groupOf(extension: String): Kind = when (extension.lowercase()) {
        "txt", "md", "markdown", "pdf", "doc", "docx" -> Kind.DOCUMENTS
        "mbtiles", "gpx", "kml", "geojson" -> Kind.MAPS
        "jpg", "jpeg", "png", "gif", "webp", "heic", "bmp" -> Kind.PICTURES
        "mp3", "wav", "ogg", "m4a", "aac", "flac" -> Kind.AUDIO
        "mp4", "mkv", "webm", "mov", "3gp" -> Kind.VIDEO
        else -> Kind.OTHER
    }

    fun validName(raw: String): Boolean {
        val name = raw.trim()
        if (name.isEmpty() || name == "." || name == "..") return false
        if (name.contains('/') || name.contains('\\') || name.contains('\u0000')) return false
        return true
    }

    fun containingRoot(file: File, roots: List<File>): File? {
        val canonical = canonicalOrNull(file) ?: return null
        return roots.firstOrNull { root ->
            val rootCanonical = canonicalOrNull(root) ?: return@firstOrNull false
            LibraryPaths.isInside(rootCanonical, canonical)
        }
    }

    fun transferError(source: File, destDir: File, roots: List<File>, move: Boolean): String? {
        val sourceCanonical = canonicalOrNull(source) ?: return "That item could not be opened."
        val destCanonical = canonicalOrNull(destDir) ?: return "That folder could not be opened."
        if (containingRoot(sourceCanonical, roots) == null) return "That item is outside the open storage."
        if (containingRoot(destCanonical, roots) == null || !destCanonical.isDirectory) {
            return "Choose a folder inside the open storage."
        }
        if (roots.any { canonicalOrNull(it) == sourceCanonical }) return "Storage roots stay in place."
        if (move && sourceCanonical.parentFile?.let(::canonicalOrNull) == destCanonical) {
            return "Already in this folder."
        }
        if (sourceCanonical.isDirectory && LibraryPaths.isInside(sourceCanonical, destCanonical)) {
            return "A folder can't be placed inside itself."
        }
        return null
    }

    /**
     * Copies or moves [source] into [destDir]. Returns the new file and an error.
     * The error is null when the transfer finished.
     */
    fun transfer(source: File, destDir: File, roots: List<File>, move: Boolean): Pair<File?, String?> {
        val problem = transferError(source, destDir, roots, move)
        if (problem != null) return null to problem
        val dest = uniqueChild(destDir, source.name, source.isDirectory)
        if (move && source.renameTo(dest)) return dest to null
        val copied = copyTree(source, dest)
        if (copied != null) {
            dest.deleteRecursively()
            return null to copied
        }
        if (move) {
            val removed = deleteTree(source, roots)
            if (removed != null) return dest to "Copied ${dest.name}, but the original is still there."
        }
        return dest to null
    }

    fun createFolder(parent: File, rawName: String, roots: List<File>): String? {
        val name = rawName.trim()
        if (!validName(name)) return "Use a name without slashes."
        if (containingRoot(parent, roots) == null || !parent.isDirectory) return "Choose a folder."
        val dir = File(parent, name)
        if (dir.exists()) return "That name is already used."
        if (!dir.mkdir()) return "The folder could not be created."
        return null
    }

    fun rename(file: File, rawName: String, roots: List<File>): Pair<File?, String?> {
        val name = rawName.trim()
        if (!validName(name)) return null to "Use a name without slashes."
        val source = canonicalOrNull(file) ?: return null to "That item could not be opened."
        if (containingRoot(source, roots) == null) return null to "That item is outside the open storage."
        if (roots.any { canonicalOrNull(it) == source }) return null to "Storage roots stay in place."
        val parent = source.parentFile ?: return null to "That item could not be renamed."
        val dest = File(parent, name)
        if (canonicalOrNull(dest) == source || dest.path == source.path) return source to null
        if (dest.exists()) return null to "That name is already used."
        if (!source.renameTo(dest)) return null to "Could not rename ${source.name}."
        return dest to null
    }

    fun deleteTree(file: File, roots: List<File>): String? {
        val canonical = canonicalOrNull(file) ?: return "Could not delete ${file.name}."
        if (roots.any { canonicalOrNull(it) == canonical }) return "Storage roots stay in place."
        if (containingRoot(canonical, roots) == null) return "That item is outside the open storage."
        if (canonical.isDirectory) {
            val children = canonical.listFiles() ?: return "Could not open ${canonical.name}."
            for (child in children) {
                val error = deleteTree(child, roots)
                if (error != null) return error
            }
        }
        if (canonical.exists() && !canonical.delete()) return "Could not delete ${canonical.name}."
        return null
    }

    fun uniqueChild(directory: File, fileName: String, directoryName: Boolean): File {
        var candidate = File(directory, fileName)
        if (!candidate.exists()) return candidate
        val dot = if (directoryName) -1 else fileName.lastIndexOf('.')
        val base = if (dot > 0) fileName.substring(0, dot) else fileName
        val ext = if (dot > 0) fileName.substring(dot) else ""
        var index = 1
        while (candidate.exists() && index < 10_000) {
            candidate = File(directory, "$base ($index)$ext")
            index += 1
        }
        return candidate
    }

    private fun copyTree(source: File, dest: File): String? {
        if (source.isDirectory) {
            if (!dest.mkdirs() && !dest.isDirectory) return "Could not create ${dest.name}."
            val children = source.listFiles() ?: return "Could not open ${source.name}."
            for (child in children) {
                val error = copyTree(child, File(dest, child.name))
                if (error != null) return error
            }
            return null
        }
        return try {
            dest.parentFile?.mkdirs()
            source.inputStream().use { input ->
                dest.outputStream().use { output ->
                    FileStreams.copy(input, output)
                }
            }
            if (dest.isFile) null else "Could not copy ${source.name}."
        } catch (e: Exception) {
            "Could not copy ${source.name}."
        }
    }

    private fun canonicalOrNull(file: File): File? = try {
        file.canonicalFile
    } catch (e: Exception) {
        null
    }
}
