package com.example.arkmobile.map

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
    val NAMES = listOf(
        "places",
        "road-name-major",
        "road-name-minor",
        "road-ref",
        "water-name-line",
        "water-name-area",
        "poi-peak",
        "poi-label",
    )

    fun empty(): String {
        return """
            {"version":8,"name":"Ark","sources":{},"layers":[{"id":"background","type":"background","paint":{"background-color":"#1c1a17"}}]}
        """.trimIndent()
    }

    fun forFile(file: File): String {
        val url = JSONObject.quote("pmtiles://file://${file.absolutePath}")
        return """
            {
              "version": 8,
              "name": "Ark",
              "sources": {
                "$SOURCE": {
                  "type": "vector",
                  "url": $url,
                  "attribution": "© OpenStreetMap"
                }
              },
              "glyphs": "https://protomaps.github.io/basemaps-assets/fonts/{fontstack}/{range}.pbf",
              "layers": [
                {"id":"background","type":"background","paint":{"background-color":"#163044"}},
                {"id":"earth","type":"fill","source":"$SOURCE","source-layer":"earth","paint":{"fill-color":"#2c2924"}},
                {"id":"landcover","type":"fill","source":"$SOURCE","source-layer":"landcover","paint":{"fill-color":"#243028","fill-opacity":0.45}},
                {"id":"landuse","type":"fill","source":"$SOURCE","source-layer":"landuse","paint":{"fill-color":"#243028","fill-opacity":0.35}},
                {"id":"water-fill","type":"fill","source":"$SOURCE","source-layer":"water","filter":["==","${'$'}type","Polygon"],"paint":{"fill-color":"#3f86b0"}},
                {"id":"water-line","type":"line","source":"$SOURCE","source-layer":"water","filter":["==","${'$'}type","LineString"],"paint":{"line-color":"#3f86b0","line-width":1.4}},
                {"id":"road-path","type":"line","source":"$SOURCE","source-layer":"roads","filter":["==","kind","path"],"paint":{"line-color":"#6e675d","line-width":["interpolate",["linear"],["zoom"],6,0.3,14,1.4]}},
                {"id":"road-minor","type":"line","source":"$SOURCE","source-layer":"roads","filter":["==","kind","minor_road"],"paint":{"line-color":"#9a9186","line-width":["interpolate",["linear"],["zoom"],5,0.4,12,1.4,15,3]}},
                {"id":"road-major","type":"line","source":"$SOURCE","source-layer":"roads","filter":["==","kind","major_road"],"paint":{"line-color":"#d9c7a4","line-width":["interpolate",["linear"],["zoom"],5,0.6,12,1.8,15,4]}},
                {"id":"road-highway","type":"line","source":"$SOURCE","source-layer":"roads","filter":["==","kind","highway"],"paint":{"line-color":"#e7a15a","line-width":["interpolate",["linear"],["zoom"],4,0.8,12,2.4,15,5]}},
                {"id":"rail","type":"line","source":"$SOURCE","source-layer":"roads","filter":["==","kind","rail"],"paint":{"line-color":"#c4a46a","line-width":1.2,"line-dasharray":[2,2]}},
                {"id":"buildings","type":"fill","source":"$SOURCE","source-layer":"buildings","minzoom":13,"paint":{"fill-color":"#4c483f","fill-opacity":0.9}},
                {"id":"places","type":"symbol","source":"$SOURCE","source-layer":"places","layout":{"text-field":["get","name"],"text-font":["Noto Sans Regular"],"text-size":["interpolate",["linear"],["zoom"],4,10,12,14]},"paint":{"text-color":"#e6e0d4","text-halo-color":"#1c1a17","text-halo-width":1.2}},
                {"id":"water-name-area","type":"symbol","source":"$SOURCE","source-layer":"water","minzoom":6,"filter":["in",["get","kind"],["literal",["lake","water","ocean","sea","bay"]]],"layout":{"text-field":["get","name"],"text-font":["Noto Sans Regular"],"text-size":["interpolate",["linear"],["zoom"],6,11,12,14],"text-max-width":9},"paint":{"text-color":"#d5ebf7","text-halo-color":"#143044","text-halo-width":1.2}},
                {"id":"water-name-line","type":"symbol","source":"$SOURCE","source-layer":"water","minzoom":13,"filter":["in",["get","kind"],["literal",["river","stream"]]],"layout":{"symbol-placement":"line","text-field":["get","name"],"text-font":["Noto Sans Regular"],"text-size":12},"paint":{"text-color":"#d5ebf7","text-halo-color":"#143044","text-halo-width":1.2}},
                {"id":"road-ref","type":"symbol","source":"$SOURCE","source-layer":"roads","minzoom":10,"filter":["all",["in",["get","kind"],["literal",["highway","major_road"]]],["has","ref"]],"layout":{"symbol-placement":"line","text-field":["get","ref"],"text-font":["Noto Sans Regular"],"text-size":11},"paint":{"text-color":"#f0d7b0","text-halo-color":"#1c1a17","text-halo-width":1.2}},
                {"id":"road-name-major","type":"symbol","source":"$SOURCE","source-layer":"roads","minzoom":11,"filter":["in",["get","kind"],["literal",["highway","major_road"]]],"layout":{"symbol-placement":"line","text-field":["get","name"],"text-font":["Noto Sans Regular"],"text-size":12},"paint":{"text-color":"#e6e0d4","text-halo-color":"#1c1a17","text-halo-width":1.2}},
                {"id":"road-name-minor","type":"symbol","source":"$SOURCE","source-layer":"roads","minzoom":15,"filter":["==",["get","kind"],"minor_road"],"layout":{"symbol-placement":"line","text-field":["get","name"],"text-font":["Noto Sans Regular"],"text-size":11},"paint":{"text-color":"#e6e0d4","text-halo-color":"#1c1a17","text-halo-width":1.2}},
                {"id":"poi-peak","type":"symbol","source":"$SOURCE","source-layer":"pois","minzoom":11,"filter":["==",["get","kind"],"peak"],"layout":{"text-field":["get","name"],"text-font":["Noto Sans Regular"],"text-size":12},"paint":{"text-color":"#e6e0d4","text-halo-color":"#1c1a17","text-halo-width":1.2}},
                {"id":"poi-label","type":"symbol","source":"$SOURCE","source-layer":"pois","minzoom":14,"filter":["all",["has","name"],["!=",["get","kind"],"peak"],[">=",["zoom"],["get","min_zoom"]]],"layout":{"text-field":["get","name"],"text-font":["Noto Sans Regular"],"text-size":11,"text-max-width":8},"paint":{"text-color":"#e6e0d4","text-halo-color":"#1c1a17","text-halo-width":1.2}}
              ]
            }
        """.trimIndent()
    }
}
