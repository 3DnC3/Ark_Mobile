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
    TRAILS("trails", R.string.map_layer_trails),
    AIRPORTS("airports", R.string.map_layer_airports),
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
