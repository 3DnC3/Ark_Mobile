package com.example.arkmobile.map

import kotlin.math.PI
import kotlin.math.ln
import kotlin.math.tan

/**
 * MBTiles metadata and tile-index math. SQLite I/O stays in [MbTilesReader].
 */
data class MbTilesInfo(
    val name: String,
    val format: String,
    val minZoom: Int,
    val maxZoom: Int,
    val bounds: BoundingBoxData?,
    val center: GeoPointData?,
    val centerZoom: Int?,
    val tileCount: Long,
    val raster: Boolean,
    val legacySchema: Boolean,
)

object MbTilesSql {
    const val TABLES = "SELECT name FROM sqlite_master WHERE type='table'"
    const val METADATA = "SELECT name, value FROM metadata"
    const val COUNT = "SELECT COUNT(*) FROM tiles"
    const val LEGACY_COUNT = "SELECT COUNT(*) FROM map"
    const val SAMPLE = "SELECT tile_data FROM tiles LIMIT 1"
    const val LEGACY_SAMPLE =
        "SELECT images.tile_data FROM map JOIN images ON images.tile_id = map.tile_id LIMIT 1"
    const val TILE =
        "SELECT tile_data FROM tiles WHERE zoom_level=? AND tile_column=? AND tile_row=? LIMIT 1"
    const val LEGACY_TILE =
        "SELECT images.tile_data FROM map JOIN images ON images.tile_id = map.tile_id " +
            "WHERE map.zoom_level=? AND map.tile_column=? AND map.tile_row=? LIMIT 1"
}

object MbTilesCatalog {

    fun inspect(
        tableNames: Set<String>,
        metadata: Map<String, String>,
        tileCount: Long,
        sampleHeader: ByteArray?,
    ): Result<MbTilesInfo> {
        val tables = tableNames.map { it.lowercase() }.toSet()
        if ("metadata" !in tables) {
            return Result.failure(
                MapException(
                    "This SQLite file is not MBTiles: the metadata table is missing.",
                    MapFileType.MBTILES,
                ),
            )
        }
        val legacy = "tiles" !in tables && "map" in tables && "images" in tables
        if ("tiles" !in tables && !legacy) {
            return Result.failure(
                MapException(
                    "This SQLite file is not MBTiles: the tiles table is missing.",
                    MapFileType.MBTILES,
                ),
            )
        }
        if (tileCount <= 0L) {
            return Result.failure(
                MapException("This MBTiles database contains no tiles.", MapFileType.MBTILES),
            )
        }
        val values = metadata.mapKeys { it.key.lowercase() }
        val format = values["format"]?.lowercase() ?: sniffFormat(sampleHeader)
        if (format == null) {
            return Result.failure(
                MapException(
                    "This MBTiles database does not say which tile format it uses, and the first tile was not recognized.",
                    MapFileType.MBTILES,
                ),
            )
        }
        val bounds = values["bounds"]?.let { parseBounds(it) }
        val centerParts = values["center"]?.let { parseCenter(it) }
        val minZoom = values["minzoom"]?.toIntOrNull() ?: centerParts?.second ?: 0
        val maxZoom = values["maxzoom"]?.toIntOrNull() ?: minZoom
        return Result.success(
            MbTilesInfo(
                name = values["name"]?.ifBlank { null } ?: "MBTiles",
                format = format,
                minZoom = minZoom.coerceAtLeast(0),
                maxZoom = maxZoom.coerceAtLeast(minZoom),
                bounds = bounds,
                center = centerParts?.first ?: bounds?.center,
                centerZoom = centerParts?.second,
                tileCount = tileCount,
                raster = format == "png" || format == "jpg" || format == "jpeg" || format == "webp",
                legacySchema = legacy,
            ),
        )
    }

    fun parseBounds(raw: String): BoundingBoxData? {
        val parts = raw.split(',').map { it.trim() }
        if (parts.size < 4) return null
        val west = parts[0].toDoubleOrNull() ?: return null
        val south = parts[1].toDoubleOrNull() ?: return null
        val east = parts[2].toDoubleOrNull() ?: return null
        val north = parts[3].toDoubleOrNull() ?: return null
        return BoundingBoxData(south, north, west, east)
    }

    fun parseCenter(raw: String): Pair<GeoPointData, Int?>? {
        val parts = raw.split(',').map { it.trim() }
        if (parts.size < 2) return null
        val lon = parts[0].toDoubleOrNull() ?: return null
        val lat = parts[1].toDoubleOrNull() ?: return null
        val zoom = parts.getOrNull(2)?.toIntOrNull()
        return GeoPointData(lat, lon) to zoom
    }

    fun xyzRowToTms(row: Int, zoom: Int): Int {
        val span = 1 shl zoom.coerceIn(0, 30)
        return (span - 1 - row).coerceIn(0, span - 1)
    }

    fun tileXY(longitude: Double, latitude: Double, zoom: Int): Pair<Int, Int> {
        val z = zoom.coerceIn(0, 22)
        val n = 1 shl z
        var x = kotlin.math.floor((longitude + 180.0) / 360.0 * n).toInt()
        if (x >= n) x = n - 1
        if (x < 0) x = 0
        val clamped = latitude.coerceIn(-85.05112878, 85.05112878)
        val latRad = clamped * PI / 180.0
        val yFloat = (1.0 - ln(tan(latRad) + 1.0 / kotlin.math.cos(latRad)) / PI) / 2.0 * n
        var y = kotlin.math.floor(yFloat).toInt()
        if (y >= n) y = n - 1
        if (y < 0) y = 0
        return x to y
    }

    fun sniffFormat(header: ByteArray?): String? {
        if (header == null || header.size < 3) return null
        if (header.size >= 8 &&
            header[0] == 0x89.toByte() &&
            header[1] == 0x50.toByte() &&
            header[2] == 0x4E.toByte() &&
            header[3] == 0x47.toByte()
        ) {
            return "png"
        }
        if (header[0] == 0xFF.toByte() && header[1] == 0xD8.toByte()) return "jpg"
        if (header.size >= 4 &&
            header[0] == 'R'.code.toByte() &&
            header[1] == 'I'.code.toByte() &&
            header[2] == 'F'.code.toByte() &&
            header[3] == 'F'.code.toByte()
        ) {
            return "webp"
        }
        return null
    }
}
