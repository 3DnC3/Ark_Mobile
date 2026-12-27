package com.example.arkmobile.shared.map

import org.json.JSONObject
import java.io.File

/**
 * Dark vector style for a local Protomaps basemap.
 * Roads, rail, water, and buildings come from the file. Place names use the
 * Protomaps font files when the phone is online.
 */
internal object ProtomapsStyle {
    const val SOURCE = "basemap"
    val STREETS = listOf("road-highway", "road-major", "road-minor")
    val TRAILS = listOf("road-path")
    val RAIL = listOf("rail")
    val WATER = listOf("water-fill", "water-line")
    val BUILDINGS = listOf("buildings")
    val NAMES = listOf("places")

    fun empty(): String {
        return """
            {"version":8,"name":"Ark","sources":{},"layers":[{"id":"background","type":"background","paint":{"background-color":"#1c1a17"}}]}
        """.trimIndent()
    }

    fun forFile(file: File): String = forFiles(listOf(file))

    fun forFiles(files: List<File>): String {
        if (files.isEmpty()) return empty()
        val sources = files.mapIndexed { index, file ->
            val sourceId = if (index == 0) SOURCE else "$SOURCE$index"
            val url = JSONObject.quote("pmtiles://file://${file.absolutePath}")
            """"$sourceId":{"type":"vector","url":$url,"attribution":"c OpenStreetMap"}"""
        }.joinToString(",")
        val layers = buildList {
            add("""{"id":"background","type":"background","paint":{"background-color":"#163044"}}""")
            files.forEachIndexed { index, _ ->
                val sourceId = if (index == 0) SOURCE else "$SOURCE$index"
                val suffix = if (index == 0) "" else "@$index"
                fun id(base: String) = "$base$suffix"
                add("""{"id":"${id("earth")}","type":"fill","source":"$sourceId","source-layer":"earth","paint":{"fill-color":"#2c2924"}}""")
                add("""{"id":"${id("landcover")}","type":"fill","source":"$sourceId","source-layer":"landcover","paint":{"fill-color":"#243028","fill-opacity":0.45}}""")
                add("""{"id":"${id("landuse")}","type":"fill","source":"$sourceId","source-layer":"landuse","paint":{"fill-color":"#243028","fill-opacity":0.35}}""")
                add("""{"id":"${id("water-fill")}","type":"fill","source":"$sourceId","source-layer":"water","filter":["==","${'$'}type","Polygon"],"paint":{"fill-color":"#3f86b0"}}""")
                add("""{"id":"${id("water-line")}","type":"line","source":"$sourceId","source-layer":"water","filter":["==","${'$'}type","LineString"],"paint":{"line-color":"#3f86b0","line-width":1.4}}""")
                add("""{"id":"${id("road-path")}","type":"line","source":"$sourceId","source-layer":"roads","filter":["==","kind","path"],"paint":{"line-color":"#6e675d","line-width":["interpolate",["linear"],["zoom"],6,0.3,14,1.4]}}""")
                add("""{"id":"${id("road-minor")}","type":"line","source":"$sourceId","source-layer":"roads","filter":["==","kind","minor_road"],"paint":{"line-color":"#9a9186","line-width":["interpolate",["linear"],["zoom"],5,0.4,12,1.4,15,3]}}""")
                add("""{"id":"${id("road-major")}","type":"line","source":"$sourceId","source-layer":"roads","filter":["==","kind","major_road"],"paint":{"line-color":"#d9c7a4","line-width":["interpolate",["linear"],["zoom"],5,0.6,12,1.8,15,4]}}""")
                add("""{"id":"${id("road-highway")}","type":"line","source":"$sourceId","source-layer":"roads","filter":["==","kind","highway"],"paint":{"line-color":"#e7a15a","line-width":["interpolate",["linear"],["zoom"],4,0.8,12,2.4,15,5]}}""")
                add("""{"id":"${id("rail")}","type":"line","source":"$sourceId","source-layer":"roads","filter":["==","kind","rail"],"paint":{"line-color":"#c4a46a","line-width":1.2,"line-dasharray":[2,2]}}""")
                add("""{"id":"${id("buildings")}","type":"fill","source":"$sourceId","source-layer":"buildings","minzoom":13,"paint":{"fill-color":"#4c483f","fill-opacity":0.9}}""")
                add("""{"id":"${id("places")}","type":"symbol","source":"$sourceId","source-layer":"places","layout":{"text-field":["get","name"],"text-font":["Noto Sans Regular"],"text-size":["interpolate",["linear"],["zoom"],4,10,12,14]},"paint":{"text-color":"#e6e0d4","text-halo-color":"#1c1a17","text-halo-width":1.2}}""")
            }
        }.joinToString(",")
        return """
            {
              "version": 8,
              "name": "Ark",
              "sources": {$sources},
              "glyphs": "https://protomaps.github.io/basemaps-assets/fonts/{fontstack}/{range}.pbf",
              "layers": [$layers]
            }
        """.trimIndent()
    }
}
