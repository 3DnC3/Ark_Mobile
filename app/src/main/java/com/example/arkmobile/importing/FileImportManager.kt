package com.example.arkmobile.importing

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.example.arkmobile.LibraryStorageManager
import com.example.arkmobile.SettingsManager
import com.example.arkmobile.library.LibraryPaths
import com.example.arkmobile.document.DocumentContent
import com.example.arkmobile.document.DocumentExtractionManager
import com.example.arkmobile.document.FileType
import com.example.arkmobile.document.FileTypeDetector
import com.example.arkmobile.document.SectionSink
import com.example.arkmobile.map.MapFileType
import com.example.arkmobile.map.OfflineMapManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.coroutineContext

/**
 * Imports many content:// or file:// URIs. Each file is copied in 8 KB chunks, then read by
 * the document or map subsystem. One failure does not stop the rest of the batch.
 */
class FileImportManager(context: Context) {

    private val appContext = context.applicationContext
    private val storage = LibraryStorageManager(appContext)
    private val names = FileTypeDetector(appContext)
    private val documents = DocumentExtractionManager(appContext)
    private val maps = OfflineMapManager(appContext)

    suspend fun importAll(
        uris: List<Uri>,
        categoryOverride: String? = null,
        onUpdate: (ImportJob) -> Unit,
    ) = coroutineScope {
        activeCategory = resolvedCategory(categoryOverride)
        val updates = Channel<ImportJob>(Channel.UNLIMITED)
        val collector = launch(Dispatchers.Main.immediate) {
            for (job in updates) onUpdate(job)
        }
        try {
            for ((index, uri) in uris.withIndex()) {
                ensureActive()
                updates.trySend(importOne(index, uri) { updates.trySend(it) })
            }
        } finally {
            updates.close()
            collector.join()
        }
    }

    private suspend fun importOne(
        index: Int,
        uri: Uri,
        report: (ImportJob) -> Unit,
    ): ImportJob = withContext(Dispatchers.IO) {
        var displayName = uri.lastPathSegment ?: "File ${index + 1}"
        try {
            takePermission(uri)
            val info = names.queryUriInfo(uri)
            displayName = info.displayName.ifBlank { displayName }
            report(working(index, displayName, 5, "Reading $displayName"))
            val header = appContext.contentResolver.openInputStream(uri)?.use { FileStreams.readHeader(it) }
                ?: return@withContext failed(
                    index,
                    displayName,
                    "Unable to open this file. The content provider returned no data.",
                )
            coroutineContext.ensureActive()
            when (val sniff = ImportSniffer.classify(displayName, header)) {
                else -> when (sniff.disposition) {
                    ImportDisposition.DOCUMENT ->
                        importDocument(index, uri, displayName, info.sizeBytes, sniff, report)
                    ImportDisposition.MAP -> importMap(index, uri, displayName, sniff, report)
                    ImportDisposition.CORRUPT, ImportDisposition.UNSUPPORTED ->
                        failed(index, displayName, sniff.message)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failed(index, displayName, e.message ?: "Import failed because the file could not be read.")
        }
    }

    private suspend fun importDocument(
        index: Int,
        uri: Uri,
        displayName: String,
        sizeBytes: Long,
        sniff: SniffResult,
        report: (ImportJob) -> Unit,
    ): ImportJob {
        val extension = sniff.extension ?: return failed(index, displayName, "The file has no extension.")
        val safeName = FileStreams.withExtension(FileStreams.sanitizeFileName(displayName), extension)
        val directory = ImportPlacement.directory(storage.libraryDir, activeCategory, extension)
            ?: return failed(index, safeName, "This file type cannot be stored.")
        if (skipDuplicates() && File(directory, safeName).isFile) {
            return skipped(index, safeName)
        }
        val dest = FileStreams.uniqueFile(directory, safeName)
        var keepFile = false
        try {
            report(working(index, safeName, 10, "Copying $safeName"))
            val copied = copyUri(uri, dest, sizeBytes) { percent ->
                report(working(index, safeName, percent, "Copying $safeName"))
            }
            if (copied <= 0L) {
                return failed(index, safeName, "$safeName is empty.")
            }
            report(working(index, safeName, 90, "Extracting text"))
            val sidecar = File(storage.extractedDir, "${dest.nameWithoutExtension}.extracted.txt")
            val extracted = documents.extractDocument(Uri.fromFile(dest), sidecar)
            val content = extracted.getOrElse { error ->
                sidecar.delete()
                return failed(index, safeName, error.message ?: "Could not extract text from $safeName.")
            }
            keepFile = true
            return success(
                index = index,
                name = safeName,
                kind = ImportKind.DOCUMENT,
                outputPath = dest.absolutePath,
                summary = documentSummary(content),
                preview = previewText(content),
            )
        } catch (e: CancellationException) {
            throw e
        } finally {
            if (!keepFile) dest.delete()
        }
    }

    private suspend fun importMap(
        index: Int,
        uri: Uri,
        displayName: String,
        sniff: SniffResult,
        report: (ImportJob) -> Unit,
    ): ImportJob {
        val extension = sniff.extension ?: return failed(index, displayName, "The file has no extension.")
        val safeName = FileStreams.withExtension(FileStreams.sanitizeFileName(displayName), extension)
        val directory = ImportPlacement.directory(storage.libraryDir, activeCategory, extension)
            ?: return failed(index, safeName, "This file type cannot be stored.")
        if (skipDuplicates() && File(directory, safeName).isFile) {
            return skipped(index, safeName)
        }
        val imported = maps.importMap(uri, directory) { percent, stage ->
            report(working(index, displayName, percent, stage))
        }
        val metadata = imported.getOrElse { error ->
            return failed(index, displayName, error.message ?: "Could not open this map.")
        }
        val path = metadata.uri.path
            ?: return failed(index, metadata.fileName, "The map was copied but its local path is missing.")
        return success(
            index = index,
            name = metadata.fileName,
            kind = ImportKind.MAP,
            outputPath = path,
            summary = mapSummary(metadata.fileType, metadata.customAttributes),
            preview = "",
        )
    }

    private suspend fun copyUri(
        uri: Uri,
        dest: File,
        sizeBytes: Long,
        onPercent: (Int) -> Unit,
    ): Long {
        var lastPercent = 9
        val job = coroutineContext
        return appContext.contentResolver.openInputStream(uri)?.use { input ->
            dest.outputStream().use { output ->
                FileStreams.copy(input, output) { copied ->
                    job.ensureActive()
                    val percent = if (sizeBytes > 0L) {
                        (10 + (70 * copied / sizeBytes)).toInt().coerceIn(10, 80)
                    } else {
                        -1
                    }
                    if (percent != lastPercent) {
                        lastPercent = percent
                        onPercent(percent)
                    }
                }
            }
        } ?: 0L
    }

    private fun documentSummary(content: DocumentContent): String {
        val amount = when (content.metadata.fileType) {
            FileType.PDF -> "${content.sectionCount} pages"
            else -> "${content.sectionCount} sections"
        }
        return "${content.metadata.fileType.displayName} · $amount · ${content.totalWordCount} words"
    }

    private fun previewText(content: DocumentContent): String {
        val body = content.sections.joinToString("\n---\n") { SectionSink.formatSection(it) }
        val note = if (content.previewTruncated || content.sectionCount > content.sections.size) {
            "\n\nShowing ${content.sections.size} of ${content.sectionCount} sections.\nFull text: ${content.sidecarPath}"
        } else {
            ""
        }
        return (body + note).take(4_000)
    }

    private fun mapSummary(type: MapFileType, attributes: Map<String, String>): String {
        return when (type) {
            MapFileType.MBTILES -> {
                val format = attributes["format"] ?: "unknown"
                val tiles = attributes["tileCount"] ?: "?"
                val minZoom = attributes["minZoom"] ?: "?"
                val maxZoom = attributes["maxZoom"] ?: "?"
                val render = if (attributes["raster"] == "true") {
                    "raster tiles"
                } else {
                    "metadata only ($format is not drawn as a raster preview)"
                }
                "MBTiles · $format · zoom $minZoom-$maxZoom · $tiles tiles · $render"
            }
            MapFileType.GPX, MapFileType.KML -> {
                val points = attributes["waypointsCount"] ?: "0"
                val tracks = attributes["tracksCount"] ?: "0"
                val shortened = if (attributes["truncated"] == "true") " · simplified for memory" else ""
                "${type.displayName} · $points waypoints · $tracks tracks$shortened"
            }
            else -> type.displayName
        }
    }

    private fun takePermission(uri: Uri) {
        if (uri.scheme != "content") return
        try {
            appContext.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        } catch (_: SecurityException) {
            // The picker grant still covers this import. The bytes are copied before it expires.
        }
    }

    private fun working(index: Int, name: String, progress: Int, stage: String) = ImportJob(
        index = index,
        displayName = name,
        status = ImportStatus.WORKING,
        progress = progress,
        stage = stage,
    )

    private fun success(
        index: Int,
        name: String,
        kind: ImportKind,
        outputPath: String,
        summary: String,
        preview: String,
    ) = ImportJob(
        index = index,
        displayName = name,
        status = ImportStatus.SUCCESS,
        progress = 100,
        stage = summary,
        kind = kind,
        outputPath = outputPath,
        summary = summary,
        preview = preview,
    )

    private var activeCategory: String = ""

    private fun resolvedCategory(override: String?): String {
        val raw = override ?: SettingsManager(appContext).importCategoryId
        return raw.takeIf { it in LibraryPaths.categories }.orEmpty()
    }

    private fun skipDuplicates(): Boolean = SettingsManager(appContext).importSkipDuplicates

    private fun skipped(index: Int, name: String) = ImportJob(
        index = index,
        displayName = name,
        status = ImportStatus.SKIPPED,
        progress = 0,
        stage = "Skipped",
        error = "Already in the library.",
    )

    private fun failed(index: Int, name: String, message: String) = ImportJob(
        index = index,
        displayName = name,
        status = ImportStatus.FAILED,
        progress = 0,
        stage = "Failed",
        error = message,
    )

    private fun CoroutineScope.ensureActive() {
        coroutineContext.ensureActive()
    }
}
