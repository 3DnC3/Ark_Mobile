package com.example.arkmobile.map

import android.net.Uri

/**
 * Geographic point representation.
 */
data class GeoPointData(
    val latitude: Double,
    val longitude: Double,
    val altitudeMeters: Double? = null,
)

/**
 * Geographic bounding box.
 */
data class BoundingBoxData(
    val minLatitude: Double,
    val maxLatitude: Double,
    val minLongitude: Double,
    val maxLongitude: Double,
) {
    val center: GeoPointData
        get() = GeoPointData(
            latitude = (minLatitude + maxLatitude) / 2.0,
            longitude = (minLongitude + maxLongitude) / 2.0
        )

    val spanArea: Double
        get() = (maxLatitude - minLatitude).coerceAtLeast(0.0) * (maxLongitude - minLongitude).coerceAtLeast(0.0)

    fun contains(latitude: Double, longitude: Double): Boolean {
        return latitude in minLatitude..maxLatitude && longitude in minLongitude..maxLongitude
    }

    fun expanded(fraction: Double = 0.05, minimum: Double = 0.01): BoundingBoxData {
        val latPad = ((maxLatitude - minLatitude) * fraction).coerceAtLeast(minimum)
        val lonPad = ((maxLongitude - minLongitude) * fraction).coerceAtLeast(minimum)
        return BoundingBoxData(
            minLatitude = (minLatitude - latPad).coerceAtLeast(-90.0),
            maxLatitude = (maxLatitude + latPad).coerceAtMost(90.0),
            minLongitude = (minLongitude - lonPad).coerceAtLeast(-180.0),
            maxLongitude = (maxLongitude + lonPad).coerceAtMost(180.0),
        )
    }
}

/**
 * Waypoint or Point of Interest (POI) data.
 */
data class WaypointData(
    val id: String,
    val name: String,
    val description: String? = null,
    val position: GeoPointData,
    val category: String = "Waypoint",
    val layer: MapLayer = MapLayer.NAMES,
)

/**
 * Track or route polyline data.
 */
data class TrackData(
    val id: String,
    val name: String,
    val points: List<GeoPointData>,
    val colorHex: String = "#FF9900",
    val layer: MapLayer = MapLayer.STREETS,
    val flowDir: Int? = null,
)

/**
 * Parsed vector map overlay containing waypoints and tracks.
 */
data class MapOverlayData(
    val waypoints: List<WaypointData> = emptyList(),
    val tracks: List<TrackData> = emptyList(),
    val boundingBox: BoundingBoxData? = null,
    val truncated: Boolean = false,
)

/**
 * Metadata for an imported offline map file.
 */
data class MapMetadata(
    val title: String,
    val fileName: String,
    val fileType: MapFileType,
    val sizeBytes: Long,
    val uri: Uri,
    val bounds: BoundingBoxData? = null,
    val center: GeoPointData? = bounds?.center,
    val minZoom: Int = 0,
    val maxZoom: Int = 18,
    val customAttributes: Map<String, String> = emptyMap(),
)

/**
 * Custom Exception for Offline Map Subsystem errors.
 */
class MapException(
    message: String,
    val mapFileType: MapFileType,
    cause: Throwable? = null,
) : Exception(message, cause)
