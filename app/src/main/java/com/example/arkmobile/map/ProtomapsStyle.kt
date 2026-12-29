package com.example.arkmobile.map

import org.json.JSONObject
import java.io.File

/**
 * Dark vector style for local Protomaps basemaps.
 * One file keeps the original layer ids. Extra regions add the same layers
 * with an @ index so MapLibre can draw them together. Area overlays stay in
 * the basemap and start hidden. Survival points come from the state's
 * .pois.pmtiles file when that file is present. Roads, rail, water,
 * buildings, and names stay in the basic file.
 */
internal object ProtomapsStyle {
    const val SOURCE = "basemap"
    val STREETS = listOf("road-highway", "road-major", "road-minor")
    val TRAILS = listOf("road-path")
    val RAIL = listOf("rail")
    val WATER = listOf("water-fill", "water-line")
    val BUILDINGS = listOf("buildings")
    val NAMES = listOf(
        "places",
        "road-name-major",
        "road-name-minor",
        "road-ref",
        "water-name-line",
        "water-name-area",
        "poi-peak",
        "poi-label",
        "boundaries",
    )
    val OPTIONAL_IDS = listOf(
        "opt-forest",
        "opt-rivers",
        "opt-lakes",
        "opt-spring",
        "opt-wetland",
        "opt-protected",
        "opt-camp",
        "opt-hut",
        "opt-farmland",
        "opt-hospital",
        "opt-fire",
        "opt-emergency",
        "opt-water",
        "opt-police",
    )

    fun empty(): String {
        return """
            {"version":8,"name":"Ark","sources":{},"layers":[{"id":"background","type":"background","paint":{"background-color":"#1c1a17"}}]}
        """.trimIndent()
    }

    fun forFile(file: File): String = forFiles(listOf(file))

    fun forFiles(files: List<File>): String {
        if (files.isEmpty()) return empty()
        val multi = files.size > 1
        fun sourceId(index: Int) = if (multi) "basemap-$index" else SOURCE
        fun suffix(index: Int) = if (multi) "@$index" else ""
        val present = files.mapIndexedNotNull { index, file ->
            val side = SurvivalPois.sidecar(file)
            if (SurvivalPois.isReady(side)) Triple(index, file, side) else null
        }
        val owners = present.map { SurvivalPois.regionIdOf(it.second) }
        val sources = buildList {
            files.forEachIndexed { index, file ->
                val url = JSONObject.quote("pmtiles://file://${file.absolutePath}")
                add("\"${sourceId(index)}\":{\"type\":\"vector\",\"url\":$url,\"attribution\":\"© OpenStreetMap\"}")
            }
            for ((index, _, side) in present) {
                val id = if (multi) "survival-$index" else "survival"
                val url = JSONObject.quote("pmtiles://file://${side.absolutePath}")
                add("\"$id\":{\"type\":\"vector\",\"url\":$url,\"attribution\":\"© OpenStreetMap\"}")
            }
        }.joinToString(",")
        val perSource = files.indices.map { index ->
            val source = sourceId(index)
            val mark = suffix(index)
            listOf(
                ground(source, mark) + optionalFills(source, mark),
                detail(source, mark),
                symbols(source, mark),
            )
        }
        val layers = buildList {
            add("""{"id":"background","type":"background","paint":{"background-color":"#163044"}}""")
            for (group in 0 until 3) {
                val rows = perSource.map { it[group] }
                repeat(rows.first().size) { layer ->
                    for (sourceLayers in rows) add(sourceLayers[layer])
                }
            }
            for ((index, file, _) in present) {
                val source = if (multi) "survival-$index" else "survival"
                val mark = if (multi) "@$index" else ""
                val others = owners.filter { it != SurvivalPois.regionIdOf(file) }
                addAll(survivalLayers(source, mark, others))
            }
        }
        return """{"version":8,"name":"Ark","sources":{$sources},"glyphs":"asset://fonts/{fontstack}/{range}.pbf","layers":[${layers.joinToString(",")}]}"""
    }

    private fun ground(source: String, suffix: String): List<String> = listOf(
        fill("earth$suffix", source, "earth", """{"fill-color":"#2c2924"}"""),
        fill("landcover$suffix", source, "landcover", """{"fill-color":"#243028","fill-opacity":0.45}"""),
        fill("landuse$suffix", source, "landuse", """{"fill-color":"#243028","fill-opacity":0.35}"""),
    )

    private fun detail(source: String, suffix: String): List<String> = listOf(
        """{"id":"water-fill$suffix","type":"fill","source":"$source","source-layer":"water","filter":["==","${'$'}type","Polygon"],"paint":{"fill-color":"#3f86b0"}}""",
        """{"id":"water-line$suffix","type":"line","source":"$source","source-layer":"water","filter":["==","${'$'}type","LineString"],"paint":{"line-color":"#3f86b0","line-width":1.4}}""",
        """{"id":"road-path$suffix","type":"line","source":"$source","source-layer":"roads","filter":["==","kind","path"],"paint":{"line-color":"#6e675d","line-width":["interpolate",["linear"],["zoom"],6,0.3,14,1.4]}}""",
        """{"id":"road-minor$suffix","type":"line","source":"$source","source-layer":"roads","filter":["==","kind","minor_road"],"paint":{"line-color":"#9a9186","line-width":["interpolate",["linear"],["zoom"],5,0.4,12,1.4,15,3]}}""",
        """{"id":"road-major$suffix","type":"line","source":"$source","source-layer":"roads","filter":["==","kind","major_road"],"paint":{"line-color":"#d9c7a4","line-width":["interpolate",["linear"],["zoom"],5,0.6,12,1.8,15,4]}}""",
        """{"id":"road-highway$suffix","type":"line","source":"$source","source-layer":"roads","filter":["==","kind","highway"],"paint":{"line-color":"#e7a15a","line-width":["interpolate",["linear"],["zoom"],4,0.8,12,2.4,15,5]}}""",
        """{"id":"rail$suffix","type":"line","source":"$source","source-layer":"roads","filter":["==","kind","rail"],"paint":{"line-color":"#c4a46a","line-width":1.2,"line-dasharray":[2,2]}}""",
        """{"id":"buildings$suffix","type":"fill","source":"$source","source-layer":"buildings","minzoom":13,"paint":{"fill-color":"#4c483f","fill-opacity":0.9}}""",
        """{"id":"opt-lakes$suffix","type":"fill","source":"$source","source-layer":"water","filter":["all",["==",["geometry-type"],"Polygon"],["any",["==",["get","kind"],"lake"],["==",["get","kind_detail"],"lake"]]],"layout":{"visibility":"none"},"paint":{"fill-color":"#9fd4ea","fill-opacity":0.7}}""",
        """{"id":"opt-rivers$suffix","type":"line","source":"$source","source-layer":"water","filter":["all",["==",["geometry-type"],"LineString"],["in",["get","kind_detail"],["literal",["river","stream"]]]],"layout":{"visibility":"none"},"paint":{"line-color":"#9fd4ea","line-width":["interpolate",["linear"],["zoom"],6,0.6,14,2.2]}}""",
        """{"id":"boundaries$suffix","type":"line","source":"$source","source-layer":"boundaries","paint":{"line-color":"#d5d0c4","line-width":1.2,"line-dasharray":[3,2]}}""",
    )

    private fun symbols(source: String, suffix: String): List<String> = listOf(
        """{"id":"places$suffix","type":"symbol","source":"$source","source-layer":"places","layout":{"text-field":["get","name"],"text-font":["Noto Sans Regular"],"text-size":["interpolate",["linear"],["zoom"],4,10,12,14]},"paint":{"text-color":"#e6e0d4","text-halo-color":"#1c1a17","text-halo-width":1.2}}""",
        """{"id":"water-name-area$suffix","type":"symbol","source":"$source","source-layer":"water","minzoom":6,"filter":["in",["get","kind"],["literal",["lake","water","ocean","sea","bay"]]],"layout":{"text-field":["get","name"],"text-font":["Noto Sans Regular"],"text-size":["interpolate",["linear"],["zoom"],6,11,12,14],"text-max-width":9},"paint":{"text-color":"#d5ebf7","text-halo-color":"#143044","text-halo-width":1.2}}""",
        """{"id":"water-name-line$suffix","type":"symbol","source":"$source","source-layer":"water","minzoom":13,"filter":["in",["get","kind"],["literal",["river","stream"]]],"layout":{"symbol-placement":"line","text-field":["get","name"],"text-font":["Noto Sans Regular"],"text-size":12},"paint":{"text-color":"#d5ebf7","text-halo-color":"#143044","text-halo-width":1.2}}""",
        """{"id":"road-ref$suffix","type":"symbol","source":"$source","source-layer":"roads","minzoom":10,"filter":["all",["in",["get","kind"],["literal",["highway","major_road"]]],["has","ref"]],"layout":{"symbol-placement":"line","text-field":["get","ref"],"text-font":["Noto Sans Regular"],"text-size":11},"paint":{"text-color":"#f0d7b0","text-halo-color":"#1c1a17","text-halo-width":1.2}}""",
        """{"id":"road-name-major$suffix","type":"symbol","source":"$source","source-layer":"roads","minzoom":11,"filter":["in",["get","kind"],["literal",["highway","major_road"]]],"layout":{"symbol-placement":"line","text-field":["get","name"],"text-font":["Noto Sans Regular"],"text-size":12},"paint":{"text-color":"#e6e0d4","text-halo-color":"#1c1a17","text-halo-width":1.2}}""",
        """{"id":"road-name-minor$suffix","type":"symbol","source":"$source","source-layer":"roads","minzoom":15,"filter":["==",["get","kind"],"minor_road"],"layout":{"symbol-placement":"line","text-field":["get","name"],"text-font":["Noto Sans Regular"],"text-size":11},"paint":{"text-color":"#e6e0d4","text-halo-color":"#1c1a17","text-halo-width":1.2}}""",
        """{"id":"poi-peak$suffix","type":"symbol","source":"$source","source-layer":"pois","minzoom":11,"filter":["==",["get","kind"],"peak"],"layout":{"text-field":["get","name"],"text-font":["Noto Sans Regular"],"text-size":12},"paint":{"text-color":"#e6e0d4","text-halo-color":"#1c1a17","text-halo-width":1.2}}""",
        """{"id":"poi-label$suffix","type":"symbol","source":"$source","source-layer":"pois","minzoom":14,"filter":["all",["has","name"],["!=",["get","kind"],"peak"],["!",["in",["get","kind"],["literal",[$SURVIVAL_KINDS]]]],[">=",["zoom"],["get","min_zoom"]]],"layout":{"text-field":["get","name"],"text-font":["Noto Sans Regular"],"text-size":11,"text-max-width":8},"paint":{"text-color":"#e6e0d4","text-halo-color":"#1c1a17","text-halo-width":1.2}}""",
    )

    private fun optionalFills(source: String, suffix: String): List<String> = listOf(
        hiddenFill("opt-wetland$suffix", source, "landuse", kind("wetland"), "#3d6b5a"),
        hiddenFill("opt-forest$suffix", source, "landuse", kinds("forest", "wood"), "#2f7a3f", opacity = 0.58),
        hiddenFill("opt-farmland$suffix", source, "landuse", kinds("farmland", "farmyard", "orchard"), "#6d7342"),
        hiddenFill("opt-protected$suffix", source, "landuse", kinds("national_park", "nature_reserve", "protected_area"), "#3e6b4a"),
    )

    /**
     * Circles, cluster counts, and names for one survival file.
     * [otherStates] are installed neighbors. A place is drawn by the file
     * whose region owns it, and by a neighbor only when that owner is absent.
     */
    private fun survivalLayers(source: String, suffix: String, otherStates: List<String>): List<String> {
        val state = stateClause(otherStates)
        return SURVIVAL_LAYERS.flatMap { layer ->
            val id = layer.id + suffix
            val category = """["==",["get","c"],"${layer.category}"]"""
            val markerStyle = MapEmergencyMarkers.byCategory(layer.category)
            buildList {
                add(marker(id, source, """["all",$category$state]""", layer.color))
                if (markerStyle != null) {
                    add(
                        markerIcon(
                            iconId(id),
                            source,
                            """["all",$category,["==",["get","n"],1]$state]""",
                            markerStyle.imageId,
                        ),
                    )
                }
                add(countLayer(countId(id), source, """["all",$category,[">",["get","n"],1]$state]""", layer.color))
                add(
                    poi(
                        labelId(id),
                        source,
                        """["all",$category,["has","name"],["==",["get","n"],1]$state]""",
                        layer.color,
                    ),
                )
            }
        }
    }

    private fun stateClause(otherStates: List<String>): String {
        if (otherStates.isEmpty()) return ""
        val literal = otherStates.joinToString(",") { "\"$it\"" }
        return """,["!",["in",["get","s"],["literal",[$literal]]]]"""
    }

    private fun labelId(id: String): String = splitSuffix(id, "-label")

    private fun countId(id: String): String = splitSuffix(id, "-count")

    private fun iconId(id: String): String = splitSuffix(id, "-icon")

    private fun splitSuffix(id: String, piece: String): String {
        val at = id.lastIndexOf('@')
        return if (at < 0) id + piece else id.substring(0, at) + piece + id.substring(at)
    }

    private fun fill(id: String, source: String, sourceLayer: String, paint: String): String =
        """{"id":"$id","type":"fill","source":"$source","source-layer":"$sourceLayer","paint":$paint}"""

    private fun hiddenFill(
        id: String,
        source: String,
        sourceLayer: String,
        filter: String,
        color: String,
        opacity: Double = 0.45,
    ): String =
        """{"id":"$id","type":"fill","source":"$source","source-layer":"$sourceLayer","filter":$filter,"layout":{"visibility":"none"},"paint":{"fill-color":"$color","fill-opacity":$opacity}}"""

    /**
     * Circle on the place, same zoom curve as the saved-location pin head
     * (8 dp at icon size 1: 0.55 at z8, 1.4 at z14, 4 at z18).
     */
    private fun marker(id: String, source: String, filter: String, color: String): String {
        return """{"id":"$id","type":"circle","source":"$source","source-layer":"pois","filter":$filter,"minzoom":0,"layout":{"visibility":"none"},"paint":{"circle-color":"$color","circle-radius":$DOT_RADIUS,"circle-stroke-width":1.5,"circle-stroke-color":"#F4F0E6"}}"""
    }

    /** White glyph centered over the colored dot. Clusters keep their count number instead. */
    private fun markerIcon(id: String, source: String, filter: String, image: String): String {
        return """{"id":"$id","type":"symbol","source":"$source","source-layer":"pois","filter":$filter,"minzoom":0,"layout":{"visibility":"none","icon-image":"$image","icon-allow-overlap":true,"icon-ignore-placement":true,"icon-size":["interpolate",["exponential",1.4],["zoom"],10,0.26,14,0.46,16,0.59,18,0.78]}}"""
    }

    private fun poi(id: String, source: String, filter: String, color: String): String {
        return """{"id":"$id","type":"symbol","source":"$source","source-layer":"pois","filter":$filter,"minzoom":16,"layout":{"visibility":"none","text-field":["get","name"],"text-font":["Noto Sans Regular"],"text-size":12,"text-anchor":"left","text-offset":[0.8,0],"text-max-width":8,"text-optional":true,"text-padding":2},"paint":{"text-color":"$color","text-halo-color":"#1c1a17","text-halo-width":1.2}}"""
    }

    private fun countLayer(id: String, source: String, filter: String, color: String): String {
        return """{"id":"$id","type":"symbol","source":"$source","source-layer":"pois","filter":$filter,"maxzoom":12,"layout":{"visibility":"none","text-field":["to-string",["get","n"]],"text-font":["Noto Sans Regular"],"text-size":11,"text-optional":true,"text-padding":2},"paint":{"text-color":"#1c1a17","text-halo-color":"$color","text-halo-width":1.2}}"""
    }

    private fun kind(value: String): String = """["==",["get","kind"],"$value"]"""

    private fun kinds(vararg values: String): String {
        val literal = values.joinToString(",") { "\"$it\"" }
        return """["in",["get","kind"],["literal",[$literal]]]"""
    }

    /** Agreed shelter purple, and the colors already used for these names. */
    private const val COLOR_SHELTER = "#6A1B9A"
    private const val COLOR_SPRING = "#9fd4ea"
    private const val COLOR_CAMP = "#d7c4a1"

    private data class SurvivalLayer(val id: String, val category: String, val color: String)

    private val SURVIVAL_LAYERS = listOf(
        SurvivalLayer("opt-spring", "spring", COLOR_SPRING),
        SurvivalLayer("opt-camp", "camp", COLOR_CAMP),
        SurvivalLayer("opt-hut", "hut", COLOR_SHELTER),
        SurvivalLayer("opt-hospital", "hospital", MapEmergencyMarkers.HOSPITAL.colorHex),
        SurvivalLayer("opt-fire", "fire", MapEmergencyMarkers.FIRE.colorHex),
        SurvivalLayer("opt-emergency", "shelter", MapEmergencyMarkers.SHELTER.colorHex),
        SurvivalLayer("opt-water", "water", MapEmergencyMarkers.WATER.colorHex),
        SurvivalLayer("opt-police", "police", MapEmergencyMarkers.POLICE.colorHex),
    )
    /** Grows with zoom and stays small enough to read at street level. */
    private const val DOT_RADIUS =
        """["interpolate",["exponential",1.4],["zoom"],10,4,14,7,16,9,18,12]"""
    private const val SURVIVAL_KINDS =
        """"spring","watering_place","camp_site","alpine_hut","wilderness_hut","shelter","social_facility","hospital","clinic","doctors","dentist","fire_station","police","drinking_water","water_point""""
}
