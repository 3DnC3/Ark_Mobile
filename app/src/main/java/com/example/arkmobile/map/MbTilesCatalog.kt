package com.example.arkmobile.map

import com.example.arkmobile.library.JsonLite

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
    val vector: Boolean,
    val vectorLayers: List<String>,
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
    const val COUNT_WINDOW =
        "SELECT COUNT(*) FROM tiles WHERE zoom_level=? AND tile_column>=? AND tile_column<=? " +
            "AND tile_row>=? AND tile_row<=?"
    const val LEGACY_COUNT_WINDOW =
        "SELECT COUNT(*) FROM map WHERE zoom_level=? AND tile_column>=? AND tile_column<=? " +
            "AND tile_row>=? AND tile_row<=?"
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
        val raster = format == "png" || format == "jpg" || format == "jpeg" || format == "webp"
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
                raster = raster,
                vector = !raster && (format == "pbf" || format == "mvt"),
                vectorLayers = vectorLayerNames(values),
                legacySchema = legacy,
            ),
        )
    }

    /** Layer ids from the MBTiles `json` metadata, when the file lists them. */
    fun vectorLayerNames(metadata: Map<String, String>): List<String> {
        val json = metadata.entries.firstOrNull { it.key.equals("json", ignoreCase = true) }?.value
            ?: return emptyList()
        val root = try {
            JsonLite.parse(json) as? Map<*, *>
        } catch (_: Exception) {
            null
        } ?: return emptyList()
        val layers = root["vector_layers"] as? List<*> ?: return emptyList()
        return layers.mapNotNull { layer ->
            (layer as? Map<*, *>)?.get("id") as? String
        }.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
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

    fun xyzRowToTms(row: Int, zoom: Int): Int = WebMercator.xyzRowToTms(row, zoom)

    fun tileXY(longitude: Double, latitude: Double, zoom: Int): Pair<Int, Int> =
        WebMercator.tileXY(longitude, latitude, zoom)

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
