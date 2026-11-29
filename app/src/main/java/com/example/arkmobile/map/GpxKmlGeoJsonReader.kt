package com.example.arkmobile.map

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader

/**
 * Reads GPX and KML through the streaming parser.
 * GeoJSON is still parsed here, but it is not part of the tested import set.
 */
class GpxKmlGeoJsonReader(private val context: Context) {

    suspend fun readOverlay(uri: Uri, mapType: MapFileType): Result<MapOverlayData> = withContext(Dispatchers.IO) {
        try {
            when (mapType) {
                MapFileType.GPX -> open(uri, MapFileType.GPX, VectorOverlayParser::parseGpx)
                MapFileType.KML -> open(uri, MapFileType.KML, VectorOverlayParser::parseKml)
                MapFileType.GEOJSON -> readGeoJson(uri)
                else -> Result.failure(
                    MapException("${mapType.displayName} is not a tested overlay format.", mapType),
                )
            }
        } catch (e: Exception) {
            Result.failure(
                MapException("Failed to parse map overlay: ${e.message ?: "the file is corrupted"}", mapType, e),
            )
        }
    }

    private fun open(
        uri: Uri,
        type: MapFileType,
        parser: (java.io.InputStream) -> Result<MapOverlayData>,
    ): Result<MapOverlayData> {
        val input = context.contentResolver.openInputStream(uri)
            ?: return Result.failure(MapException("Unable to open ${type.displayName} file.", type))
        return input.use(parser)
    }

    private fun readGeoJson(uri: Uri): Result<MapOverlayData> {
        val inputStream = context.contentResolver.openInputStream(uri)
            ?: return Result.failure(MapException("Unable to open GeoJSON stream", MapFileType.GEOJSON))

        val text = BufferedReader(InputStreamReader(inputStream)).use { it.readText() }
        val root = JSONObject(text)
        val waypoints = mutableListOf<WaypointData>()
        val tracks = mutableListOf<TrackData>()

        if (root.optString("type") == "FeatureCollection") {
            val features = root.optJSONArray("features")
            if (features != null) {
                for (i in 0 until features.length()) {
                    val feat = features.getJSONObject(i)
                    val geom = feat.optJSONObject("geometry") ?: continue
                    val props = feat.optJSONObject("properties")
                    val name = props?.optString("name")?.takeIf { it.isNotBlank() } ?: "Feature ${i + 1}"
                    val geomType = geom.optString("type")
                    val layerToken = props?.optString("layer")?.takeIf { it.isNotBlank() }
                    val flowDir = when {
                        props == null -> null
                        props.has("FlowDir") -> props.optInt("FlowDir")
                        props.has("flowDir") -> props.optInt("flowDir")
                        else -> null
                    }

                    if (geomType == "Point") {
                        val coords = geom.optJSONArray("coordinates")
                        if (coords != null && coords.length() >= 2) {
                            waypoints.add(
                                WaypointData(
                                    id = "geojson_pt_${waypoints.size + 1}",
                                    name = name,
                                    position = GeoPointData(coords.getDouble(1), coords.getDouble(0)),
                                    layer = MapLayers.classify(name, layerToken, MapLayer.NAMES),
                                ),
                            )
                        }
                    } else if (geomType == "LineString") {
                        val coordsArr = geom.optJSONArray("coordinates")
                        if (coordsArr != null) {
                            val trackPts = mutableListOf<GeoPointData>()
                            for (j in 0 until coordsArr.length()) {
                                val pt = coordsArr.getJSONArray(j)
                                if (pt.length() >= 2) {
                                    trackPts.add(GeoPointData(pt.getDouble(1), pt.getDouble(0)))
                                }
                            }
                            if (trackPts.isNotEmpty()) {
                                tracks.add(
                                    TrackData(
                                        id = "geojson_trk_${tracks.size + 1}",
                                        name = name,
                                        points = trackPts,
                                        layer = MapLayers.classify(name, layerToken, MapLayer.STREETS),
                                        flowDir = flowDir,
                                    ),
                                )
                            }
                        }
                    }
                }
            }
        }

        return Result.success(MapOverlayData(waypoints, tracks, boundsOf(waypoints, tracks)))
    }

    private fun boundsOf(waypoints: List<WaypointData>, tracks: List<TrackData>): BoundingBoxData? {
        val allPoints = waypoints.map { it.position } + tracks.flatMap { it.points }
        if (allPoints.isEmpty()) return null
        var minLat = 90.0
        var maxLat = -90.0
        var minLon = 180.0
        var maxLon = -180.0
        for (pt in allPoints) {
            if (pt.latitude < minLat) minLat = pt.latitude
            if (pt.latitude > maxLat) maxLat = pt.latitude
            if (pt.longitude < minLon) minLon = pt.longitude
            if (pt.longitude > maxLon) maxLon = pt.longitude
        }
        return BoundingBoxData(minLat, maxLat, minLon, maxLon)
    }
}
