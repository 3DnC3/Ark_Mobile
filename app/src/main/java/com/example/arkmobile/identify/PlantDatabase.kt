package com.example.arkmobile.identify

import android.content.Context
import android.os.Environment
import com.example.arkmobile.LibraryStorageManager
import com.example.arkmobile.library.CatalogEntry
import com.example.arkmobile.library.LibraryCatalog
import com.example.arkmobile.library.LibraryPaths
import com.example.arkmobile.library.ZimArchive
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File
import kotlin.coroutines.coroutineContext

/**
 * The edible-plant reference database (a ~9 GB ZIM) used by the Identify
 * camera tool. Photo identification searches this installed archive directly
 * by each BioCLIP scientific name ([com.example.arkmobile.library.ZimReference.candidateArticles]).
 * That lookup does not require the name to be present in the archive's
 * analysis sample. Chat still reaches the file through normal library search.
 *
 * The download URL sits behind a Cloudflare bot challenge that rejects
 * non-browser clients, so when the exact file is already present in the
 * public Downloads folder it is imported locally instead (validated and
 * catalogued the same way as a checked download).
 */
object PlantDatabase {

    private const val TAG = "ArkIdentify"

    const val IDENTIFIER = "edibleplantdb"
    const val FILE_NAME = "edibleplantdb.zim"
    const val DOWNLOAD_URL = "https://files.edibleplantdb.org/downloads/edibleplantdb.zim"
    const val EXPECTED_BYTES = 9_626_194_829L
    const val CATEGORY = "06_Nature_Outdoor_Geography"

    private const val MIN_INSTALLED_BYTES = 1_000_000_000L

    fun destination(context: Context): File? =
        LibraryPaths.place(
            LibraryStorageManager(context.applicationContext).libraryDir,
            CATEGORY,
            FILE_NAME,
            "zim",
        )?.destination

    fun isInstalled(context: Context): Boolean =
        destination(context)?.let { it.isFile && it.length() >= MIN_INSTALLED_BYTES } == true

    /** A previously downloaded copy in public Downloads, if readable and complete. */
    fun localDownloadCopy(): File? {
        val downloads = Environment.getExternalStoragePublicDirectory(
            Environment.DIRECTORY_DOWNLOADS,
        ) ?: return null
        val candidate = File(downloads, FILE_NAME)
        return candidate.takeIf {
            it.isFile && it.length() == EXPECTED_BYTES && it.canRead()
        }
    }

    /**
     * Copies [source] into the library through the same checked install path
     * as downloads: stream to `.partial`, verify size, validate with libzim,
     * then atomically catalog/install. Returns true when installed.
     */
    suspend fun importLocalCopy(
        context: Context,
        source: File,
        onProgress: (percent: Int, downloadedBytes: Long, totalBytes: Long) -> Unit = { _, _, _ -> },
    ): Boolean = importFromStream(
        context = context,
        openStream = { source.inputStream() },
        totalBytes = source.length(),
        onProgress = onProgress,
    )

    /**
     * Imports the database from any stream (local file or a picked content
     * URI) through the checked install path. [totalBytes] may be -1 when
     * unknown; the expected size is then required after copying.
     */
    suspend fun importFromStream(
        context: Context,
        openStream: () -> java.io.InputStream?,
        totalBytes: Long,
        onProgress: (percent: Int, downloadedBytes: Long, totalBytes: Long) -> Unit = { _, _, _ -> },
    ): Boolean = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val libraryDir = LibraryStorageManager(appContext).libraryDir
        val placed = LibraryPaths.place(libraryDir, CATEGORY, FILE_NAME, "zim")
            ?: return@withContext false
        placed.destination.parentFile?.mkdirs()
        val total = if (totalBytes > 0L) totalBytes else EXPECTED_BYTES
        val input = openStream() ?: return@withContext false
        var written = 0L
        try {
            input.use { stream ->
                placed.partial.outputStream().use { output ->
                    val buffer = ByteArray(1024 * 1024)
                    while (true) {
                        coroutineContext.ensureActive()
                        val read = stream.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        written += read
                        onProgress(((written * 100L) / total).toInt().coerceIn(0, 100), written, total)
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (throwable: Throwable) {
            Timber.tag(TAG).w(throwable, "plant database local copy failed")
            placed.partial.delete()
            return@withContext false
        }
        if (placed.partial.length() != total || !validateZim(appContext, placed.partial)) {
            Timber.tag(TAG).w("plant database local copy failed validation")
            placed.partial.delete()
            return@withContext false
        }
        val entry = CatalogEntry(
            id = IDENTIFIER,
            filename = placed.fileName,
            relativePath = placed.relativePath,
            extension = placed.extension,
            sizeBytes = total,
            sizeGB = LibraryCatalog.sizeGb(total),
            category = CATEGORY,
            downloadUrl = DOWNLOAD_URL,
        )
        val catalogFile = File(libraryDir, "04_CATALOG/library_catalog.json")
        val error = LibraryCatalog.install(
            catalogFile = catalogFile,
            partial = placed.partial,
            destination = placed.destination,
            entry = entry,
        )
        if (error != null) {
            Timber.tag(TAG).w("plant database install failed: %s", error)
            return@withContext false
        }
        Timber.tag(TAG).i("plant database imported from local copy (%s bytes)", total)
        // Derived data: start the visual index right after the database
        // lands so the first identify query already has plant-photo
        // candidates instead of waiting for a manual trigger.
        PlantVisualSearch.maybeBuildAsync(appContext)
        true
    }

    private fun validateZim(context: Context, file: File): Boolean = try {
        ZimArchive.ensureLoaded(context)
        ZimArchive.open(context, file).close()
        true
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (throwable: Throwable) {
        Timber.tag(TAG).w(throwable, "plant database validation failed")
        false
    }
}
