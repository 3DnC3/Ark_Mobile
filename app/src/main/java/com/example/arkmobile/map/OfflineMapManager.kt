package com.example.arkmobile.map

import android.content.Context
import android.net.Uri
import com.example.arkmobile.LibraryStorageManager
import com.example.arkmobile.importing.FileStreams
import com.example.arkmobile.library.LibraryPaths
import com.example.arkmobile.importing.ImportDisposition
import com.example.arkmobile.importing.ImportSniffer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Imports MBTiles, GPX, and KML. Other map types are rejected until they have a tested reader.
 */
class OfflineMapManager(private val context: Context) {

    private val storageManager = LibraryStorageManager(context)
    private val detector = MapFileTypeDetector(context)
    private val overlayReader = GpxKmlGeoJsonReader(context)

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

    suspend fun loadMapOverlay(mapFile: File, type: MapFileType): Result<MapOverlayData> {
        return overlayReader.readOverlay(Uri.fromFile(mapFile), type)
    }

    fun getImportedMapFiles(): List<File> = storageManager.getDownloadedMaps()

    fun installBundledSample(region: MapRegion): Result<File> {
        val assetName = region.sampleAsset?.trim().orEmpty()
        if (assetName.isEmpty() || !assetName.matches(SAMPLE_NAME)) {
            return Result.failure(
                MapException("No offline sample is packaged for ${region.name}.", MapFileType.GPX),
            )
        }
        return try {
            val dest = File(storageManager.mapsDir, assetName)
            context.assets.open("map_samples/$assetName").use { input ->
                dest.outputStream().use { output -> input.copyTo(output) }
            }
            if (!dest.isFile || dest.length() <= 0L) {
                dest.delete()
                Result.failure(MapException("The offline sample could not be saved.", MapFileType.GPX))
            } else {
                Result.success(dest)
            }
        } catch (e: Exception) {
            Result.failure(MapException("The offline sample could not be opened.", MapFileType.GPX, e))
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

    suspend fun getGeographicSummaryForAi(mapFile: File, type: MapFileType): String = withContext(Dispatchers.IO) {
        if (type == MapFileType.GPX || type == MapFileType.KML) {
            val overlay = overlayReader.readOverlay(Uri.fromFile(mapFile), type).getOrNull()
            if (overlay != null) {
                return@withContext buildString {
                    append("[Offline Map Geographic Context: ${mapFile.name}]\n")
                    overlay.boundingBox?.let { bounds ->
                        append(
                            "Bounding Box: Lat (${bounds.minLatitude} to ${bounds.maxLatitude}), " +
                                "Lon (${bounds.minLongitude} to ${bounds.maxLongitude})\n",
                        )
                    }
                    if (overlay.waypoints.isNotEmpty()) {
                        append("Waypoints (${overlay.waypoints.size}):\n")
                        for (waypoint in overlay.waypoints.take(10)) {
                            append("- ${waypoint.name}: Lat ${waypoint.position.latitude}, Lon ${waypoint.position.longitude}\n")
                        }
                    }
                    if (overlay.tracks.isNotEmpty()) {
                        append("Tracks (${overlay.tracks.size}):\n")
                        for (track in overlay.tracks.take(5)) {
                            append("- ${track.name}: ${track.points.size} waypoints\n")
                        }
                    }
                }
            }
        }
        if (type == MapFileType.MBTILES) {
            val info = MbTilesReader.open(mapFile).getOrNull()?.use { it.info }
            if (info != null) {
                return@withContext "[Offline MBTiles: ${info.name}, format ${info.format}, " +
                    "zoom ${info.minZoom}-${info.maxZoom}, tiles ${info.tileCount}]"
            }
        }
        "[Offline Map File: ${mapFile.name} (${type.displayName}, ${mapFile.length() / 1024} KB)]"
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

    companion object {
        private val SAMPLE_NAME = Regex("^[A-Za-z0-9._-]+$")
    }
}
