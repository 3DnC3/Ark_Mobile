package com.example.arkmobile.library

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.example.arkmobile.LibraryStorageManager
import com.example.arkmobile.document.extractors.EpubBookParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File

/**
 * Reads a library file, analyzes its content, persists the profile, and
 * optionally files it into the analyzed subject folder.
 *
 * Downloads and files copied into the library land in a review or staging
 * folder; this service moves them into the same nine category folders the
 * import picker uses. Imports already pass through the native publication
 * path in `ImportCategorization`, so they only need the analysis row.
 */
object LibraryAnalysisService {

    private const val TAG = "ArkLibraryAnalysis"
    private const val MAX_TEXT_CHARS = 120_000
    private const val REVIEW = "09_Review_Unclassified"

    private val mutex = Mutex()

    /**
     * @param fileIntoCategory move the file out of a staging folder into the
     * analyzed category (downloads, external copies). Imports keep the native
     * publication result and pass false.
     * @param knownText text already extracted by the caller, so imports do not
     * read and extract the same document twice.
     */
    suspend fun analyzeFile(
        context: Context,
        libraryDir: File,
        file: File,
        fileIntoCategory: Boolean,
        knownText: String? = null,
    ): StoredAnalysis? = withContext(Dispatchers.IO) {
        mutex.withLock {
            val appContext = context.applicationContext
            val library = runCatching { libraryDir.canonicalFile }.getOrNull() ?: return@withLock null
            if (!file.isFile) return@withLock null
            if (!LibraryPaths.isInside(library, file)) return@withLock null
            try {
                var target = file
                val text = knownText ?: readText(appContext, library, target)
                val profile = LibraryContentAnalyzer.analyze(target.name, text, target.extension)
                if (fileIntoCategory) {
                    target = moveIntoCategory(appContext, library, target, profile.categoryId) ?: target
                }
                val relative = runCatching {
                    LibraryFileAccess.relativePath(library, target)
                }.getOrNull() ?: return@withLock null
                LibraryAnalysisRepository(appContext, library).use { repository ->
                    repository.save(relative, profile, target.length(), target.lastModified())
                }
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (error: Exception) {
                Timber.tag(TAG).w(error, "analysis failed for %s", file.name)
                null
            }
        }
    }

    /** Persists an already computed profile for [file]. */
    suspend fun record(
        context: Context,
        libraryDir: File,
        file: File,
        profile: LibraryContentProfile,
    ): StoredAnalysis? = withContext(Dispatchers.IO) {
        mutex.withLock {
            val library = runCatching { libraryDir.canonicalFile }.getOrNull() ?: return@withLock null
            val relative = runCatching {
                LibraryFileAccess.relativePath(library, file)
            }.getOrNull() ?: return@withLock null
            runCatching {
                LibraryAnalysisRepository(context.applicationContext, library).use { repository ->
                    repository.save(relative, profile, file.length(), file.lastModified())
                }
            }.getOrNull()
        }
    }

    /** Text used for analysis: extracted sidecar first, then the file itself. */
    private suspend fun readText(context: Context, library: File, file: File): String {
        val extension = file.extension.lowercase()
        if (extension == "zim") return zimText(context, file)
        if (extension == "mbtiles") return mbtilesText(file)
        if (extension == "gpx" || extension == "kml") {
            return runCatching {
                EpubBookParser.stripHtml(readLimited(file)).take(MAX_TEXT_CHARS)
            }.getOrDefault("")
        }
        val indexed = runCatching {
            DocumentIndexer.ensureIndexed(context, library, file, deferrable = true)
        }.getOrDefault(false)
        if (indexed) {
            val sidecar = runCatching {
                DocumentIndexRepository(context, library).use { repository ->
                    val relative = LibraryFileAccess.relativePath(library, file)
                    val row = repository.findByPath(relative) ?: return@runCatching null
                    LibraryStorageManager(context).extractedSidecarFile(row.documentId)
                }
            }.getOrNull()
            if (sidecar != null && sidecar.isFile && sidecar.length() > 0L) {
                return readLimited(sidecar)
            }
        }
        return if (extension in plainTextExtensions) readLimited(file) else ""
    }

    private fun zimText(context: Context, file: File): String = runCatching {
        ZimArchive.open(context, file).use { archive ->
            com.example.arkmobile.importing.ZimCategoryFiling.sample(archive)
        }
    }.getOrDefault("")

    private fun mbtilesText(file: File): String = runCatching {
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            val lines = mutableListOf<String>()
            db.rawQuery("SELECT name, value FROM metadata", null).use { cursor ->
                while (cursor.moveToNext()) {
                    lines += "${cursor.getString(0)}: ${cursor.getString(1)}"
                }
            }
            lines.joinToString("\n")
        }
    }.getOrDefault("")

    private fun readLimited(file: File, limit: Int = MAX_TEXT_CHARS): String = runCatching {
        file.inputStream().use { input ->
            input.bufferedReader(Charsets.UTF_8).use { reader ->
                val buffer = CharArray(8192)
                val text = StringBuilder()
                while (text.length < limit) {
                    val count = reader.read(buffer)
                    if (count < 0) break
                    text.append(buffer, 0, minOf(count, limit - text.length))
                }
                text.toString()
            }
        }
    }.getOrDefault("")

    /**
     * Moves a file from the documents/maps root or the review folder into a
     * subject folder, then points the catalog, document index, analysis row,
     * and passage rows at the new path. Returns the new file, or the original
     * when it was already filed or could not be moved.
     */
    private fun moveIntoCategory(
        context: Context,
        library: File,
        file: File,
        categoryId: String,
    ): File? {
        val branch = LibraryPaths.topFolder(file.extension) ?: return null
        val relative = runCatching { LibraryFileAccess.relativePath(library, file) }.getOrNull() ?: return null
        val parts = relative.split('/')
        val currentCategory = LibraryPaths.categoryId(relative)
        val stagingRoots = LibraryPaths.storageBranches + setOf("documents", "maps")
        val staging = (parts.size == 2 && parts[0] in stagingRoots) ||
            currentCategory == REVIEW
        if (!staging) return file
        if (categoryId == REVIEW) return file
        val targetCategory = categoryId.takeIf { it in LibraryPaths.categories } ?: LibraryPaths.OTHER_INTERESTS
        val destinationDirectory = File(File(library, branch), targetCategory)
        val destination = uniqueDestination(destinationDirectory, file.name)
        if (!destination.parentFile.exists() && !destination.parentFile.mkdirs()) return file
        if (!moveFile(file, destination)) return file
        val newRelative = runCatching {
            LibraryFileAccess.relativePath(library, destination)
        }.getOrNull() ?: return destination
        LibraryCatalog.rewriteMoved(catalogFile(library), library, file, destination)
        runCatching {
            DocumentIndexRepository(context, library).use { repository ->
                val row = repository.findByPath(relative)
                if (row != null) repository.updatePath(row.documentId, destination)
            }
        }.onFailure { Timber.tag(TAG).w(it, "index path update failed for %s", destination.name) }
        runCatching {
            LibraryAnalysisRepository(context, library).use { repository ->
                repository.move(relative, newRelative)
            }
        }
        runCatching {
            PassageIndexRepository(context, library).use { passages ->
                passages.move(
                    relative,
                    newRelative,
                    destination.name,
                    destination.length(),
                    destination.lastModified(),
                )
            }
        }.onFailure { Timber.tag(TAG).w(it, "passage path update failed for %s", destination.name) }
        return destination
    }

    private fun moveFile(from: File, to: File): Boolean {
        if (to.exists()) return false
        if (from.renameTo(to)) return true
        val staging = File(to.parentFile, to.name + ".moving")
        staging.delete()
        return try {
            from.inputStream().use { input ->
                staging.outputStream().use { output -> input.copyTo(output, 8192) }
            }
            if (staging.length() != from.length()) {
                staging.delete()
                return false
            }
            if (!staging.renameTo(to)) {
                staging.delete()
                return false
            }
            from.delete()
            true
        } catch (_: Exception) {
            staging.delete()
            false
        }
    }

    private fun uniqueDestination(directory: File, name: String): File {
        val base = name.substringBeforeLast('.', name)
        val extension = name.substringAfterLast('.', "")
        var candidate = File(directory, name)
        var suffix = 1
        while (candidate.exists()) {
            val next = if (extension.isEmpty()) "$base ($suffix)" else "$base ($suffix).$extension"
            candidate = File(directory, next)
            suffix += 1
        }
        return candidate
    }

    private fun catalogFile(library: File): File =
        File(library, "04_CATALOG/library_catalog.json")

    private val plainTextExtensions = setOf("txt", "md", "markdown", "mdown", "csv", "json", "xml", "yaml", "yml", "html", "htm")
}
