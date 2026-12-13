package com.example.arkmobile.map

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import com.example.arkmobile.LibraryStorageManager
import com.example.arkmobile.document.extractors.EpubBookParser
import com.example.arkmobile.importing.FileStreams
import com.example.arkmobile.library.LibraryPaths
import com.example.arkmobile.importing.ImportDisposition
import com.example.arkmobile.importing.ImportSniffer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/**
 * Imports MBTiles, GPX, and KML. Other map types are rejected until they have a tested reader.
 */
class OfflineMapManager(private val context: Context) {

    private val storageManager = LibraryStorageManager(context)
    private val detector = MapFileTypeDetector(context)

    suspend fun importMap(
        uri: Uri,
        destinationDir: File? = null,
        onProgress: (percent: Int, stage: String) -> Unit = { _, _ -> },
    ): Result<MapMetadata> = withContext(Dispatchers.IO) {
        var destFile: File? = null
        try {
            onProgress(5, "Reading map")
            val uriInfo = detector.queryUriInfo(uri)
            val header = context.contentResolver.openInputStream(uri)?.use { FileStreams.readHeader(it) }
                ?: return@withContext Result.failure(
                    MapException("Unable to read map file.", MapFileType.UNKNOWN),
                )
            coroutineContext.ensureActive()
            val sniff = ImportSniffer.classify(uriInfo.displayName, header)
            if (sniff.disposition != ImportDisposition.MAP || sniff.mapType == null || sniff.extension == null) {
                return@withContext Result.failure(
                    MapException(sniff.message, sniff.mapType ?: MapFileType.UNKNOWN),
                )
            }
            val safeName = FileStreams.withExtension(
                FileStreams.sanitizeFileName(uriInfo.displayName),
                sniff.extension,
            )
            destFile = FileStreams.uniqueFile(destinationDir ?: storageManager.mapsDir, safeName)
            onProgress(10, "Copying ${destFile.name}")
            val copied = context.contentResolver.openInputStream(uri)?.use { input ->
                destFile.outputStream().use { output ->
                    FileStreams.copy(input, output) { copiedBytes ->
                        val size = uriInfo.sizeBytes
                        val percent = if (size > 0) {
                            (10 + (70 * copiedBytes / size)).toInt().coerceIn(10, 80)
                        } else {
                            40
                        }
                        onProgress(percent, "Copying ${destFile.name}")
                    }
                }
            } ?: return@withContext Result.failure(
                MapException("Unable to copy map file.", sniff.mapType),
            )
            if (copied <= 0L) {
                destFile.delete()
                return@withContext Result.failure(
                    MapException("The map file is empty.", sniff.mapType),
                )
            }
            onProgress(85, "Opening ${sniff.mapType.displayName}")
            val described = describeLocal(destFile, sniff.mapType)
            if (described.isFailure) {
                destFile.delete()
            } else {
                onProgress(100, "Map ready")
            }
            described
        } catch (e: kotlinx.coroutines.CancellationException) {
            destFile?.delete()
            throw e
        } catch (e: Exception) {
            destFile?.delete()
            Result.failure(
                MapException("Failed to import offline map: ${e.message ?: "the file is corrupted"}", MapFileType.UNKNOWN, e),
            )
        }
    }

    fun describeLocal(file: File, type: MapFileType): Result<MapMetadata> {
        return when (type) {
            MapFileType.GPX, MapFileType.KML -> {
                val overlay = file.inputStream().use { input ->
                    if (type == MapFileType.GPX) {
                        VectorOverlayParser.parseGpx(input)
                    } else {
                        VectorOverlayParser.parseKml(input)
                    }
                }
                overlay.map { data ->
                    metadata(file, type, data.boundingBox, data.waypoints.size, data.tracks.size, data.truncated)
                }
            }
            MapFileType.MBTILES -> {
                MbTilesReader.open(file).map { reader ->
                    reader.use { openReader ->
                        val info = openReader.info
                        metadata(
                            file,
                            type,
                            info.bounds,
                            waypoints = 0,
                            tracks = 0,
                            truncated = false,
                            extra = mapOf(
                                "format" to info.format,
                                "minZoom" to info.minZoom.toString(),
                                "maxZoom" to info.maxZoom.toString(),
                                "tileCount" to info.tileCount.toString(),
                                "raster" to info.raster.toString(),
                                "name" to info.name,
                            ),
                        )
                    }
                }
            }
            else -> Result.failure(
                MapException(
                    "${type.displayName} does not have a tested reader yet. Tested map formats: MBTiles, GPX, and KML.",
                    type,
                ),
            )
        }
    }

    suspend fun getImportedMapFiles(): List<File> = storageManager.getDownloadedMaps()

    /**
     * Human-readable summary of a map file for the "Ask Ark about this map"
     * excerpt: MBTiles metadata rows, GPX/KML text, or the PMTiles header
     * (bounds/center/zooms). Performs file I/O; call off the main thread.
     */
    fun describeMapFile(file: File): String = when (file.extension.lowercase()) {
        "mbtiles" -> SQLiteDatabase.openDatabase(
            file.path, null, SQLiteDatabase.OPEN_READONLY,
        ).use { db ->
            val lines = mutableListOf<String>()
            db.rawQuery("SELECT name, value FROM metadata", null).use { cursor ->
                while (cursor.moveToNext()) {
                    lines += "${cursor.getString(0)}: ${cursor.getString(1)}"
                }
            }
            lines.joinToString("\n")
        }
        "gpx", "kml" -> EpubBookParser.stripHtml(file.readText(Charsets.UTF_8).take(200_000))
        else -> file.inputStream().use { input ->
            val bytes = ByteArray(PmTiles.HEADER_BYTES)
            val read = input.read(bytes)
            if (read < PmTiles.HEADER_BYTES) error("short header")
            val header = PmTiles.readHeader(bytes)
            listOf(
                "Bounds: %.4f to %.4f latitude, %.4f to %.4f longitude".format(
                    Locale.US, header.minLat, header.maxLat, header.minLon, header.maxLon,
                ),
                "Center: %.4f, %.4f (zoom %d)".format(
                    Locale.US, header.centerLat, header.centerLon, header.centerZoom,
                ),
                "Zoom range: %d to %d".format(Locale.US, header.minZoom, header.maxZoom),
                "Addressed tiles: %d".format(Locale.US, header.addressedTiles),
            ).joinToString("\n")
        }
    }

    fun canDeleteImportedMap(file: File): Boolean = importedMapOrNull(file) != null

    /** Deletes a map file stored in the maps folder. Map Memory pins are left untouched. */
    fun deleteImportedMap(file: File): Boolean {
        val target = importedMapOrNull(file) ?: return false
        return target.delete()
    }

    private fun importedMapOrNull(file: File): File? {
        return try {
            if (!file.isFile) return null
            val target = file.canonicalFile
            if (!LibraryPaths.isInside(storageManager.mapsDir, target)) return null
            target
        } catch (_: Exception) {
            null
        }
    }

    private fun metadata(
        file: File,
        type: MapFileType,
        bounds: BoundingBoxData?,
        waypoints: Int,
        tracks: Int,
        truncated: Boolean,
        extra: Map<String, String> = emptyMap(),
    ): MapMetadata {
        return MapMetadata(
            title = file.nameWithoutExtension,
            fileName = file.name,
            fileType = type,
            sizeBytes = file.length(),
            uri = Uri.fromFile(file),
            bounds = bounds,
            customAttributes = extra + mapOf(
                "waypointsCount" to waypoints.toString(),
                "tracksCount" to tracks.toString(),
                "truncated" to truncated.toString(),
                "category" to type.category.name,
            ),
        )
    }
}
