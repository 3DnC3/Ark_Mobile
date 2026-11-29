package com.example.arkmobile.map

import androidx.annotation.StringRes
import com.example.arkmobile.R

enum class MapLayer(val storageKey: String, @param:StringRes val labelRes: Int) {
    STREETS("streets", R.string.map_layer_streets),
    BUILDINGS("buildings", R.string.map_layer_buildings),
    WATERWAYS("waterways", R.string.map_layer_waterways),
    RAILROAD("railroad", R.string.map_layer_railroad),
    POWER("power", R.string.map_layer_power),
    NAMES("names", R.string.map_layer_names),
    ;

    companion object {
        fun fromToken(token: String?): MapLayer? {
            val key = token?.trim()?.lowercase()?.ifBlank { null } ?: return null
            return entries.firstOrNull { layer ->
                layer.storageKey == key || layer.name.lowercase() == key
            }
        }
    }
}

object MapLayers {

    fun classify(name: String?, explicit: String? = null, fallback: MapLayer = MapLayer.STREETS): MapLayer {
        MapLayer.fromToken(explicit)?.let { return it }
        val text = name.orEmpty().lowercase()
        if (text.isBlank()) return fallback
        return when {
            hasWord(text, "river", "stream", "creek", "canal", "lake", "hydro", "waterway", "waterways") ->
                MapLayer.WATERWAYS
            hasWord(text, "railroad", "railway", "rail") -> MapLayer.RAILROAD
            hasWord(text, "transmission", "substation", "electrical", "power") -> MapLayer.POWER
            hasWord(text, "building", "structure", "footprint") -> MapLayer.BUILDINGS
            hasWord(text, "boundary", "border", "county", "summit", "city") -> MapLayer.NAMES
            else -> fallback
        }
    }

    fun filterTracks(tracks: List<TrackData>, visible: Set<MapLayer>): List<TrackData> {
        return tracks.filter { it.layer in visible }
    }

    fun filterWaypoints(waypoints: List<WaypointData>, visible: Set<MapLayer>): List<WaypointData> {
        return waypoints.filter { it.layer in visible }
    }

    private fun hasWord(text: String, vararg words: String): Boolean {
        return words.any { word -> containsWord(text, word) }
    }

    private fun containsWord(text: String, word: String): Boolean {
        var from = 0
        while (from < text.length) {
            val found = text.indexOf(word, from)
            if (found < 0) return false
            val before = if (found == 0) ' ' else text[found - 1]
            val afterIndex = found + word.length
            val after = if (afterIndex >= text.length) ' ' else text[afterIndex]
            if (!before.isLetter() && !after.isLetter()) return true
            from = found + 1
        }
        return false
    }
}

/**
 * USGS 3DHP flow direction.
 * 1 draws an arrow with the digitized point order.
 * 2 draws an arrow against that order.
 * 0 or a missing value draws the line with no arrow.
 */
object HydrographyFlow {
    const val UNKNOWN = 0
    const val WITH_DIGITIZED = 1
    const val COUNTER_DIGITIZED = 2

    fun showsArrow(flowDir: Int?): Boolean {
        return flowDir == WITH_DIGITIZED || flowDir == COUNTER_DIGITIZED
    }

    fun arrowVector(points: List<GeoPointData>, flowDir: Int?): Pair<GeoPointData, GeoPointData>? {
        if (!showsArrow(flowDir) || points.size < 2) return null
        val ordered = if (flowDir == COUNTER_DIGITIZED) points.asReversed() else points
        return ordered[ordered.lastIndex - 1] to ordered[ordered.lastIndex]
    }
}
