package com.example.arkmobile

import com.example.arkmobile.map.ProtomapsStyle
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ProtomapsStyleTest {

    @Test
    fun namesToggleIncludesStreetWaterAndPoiLabels() {
        val style = ProtomapsStyle.forFile(File("protomaps-us-md.pmtiles"))
        JSONObject(style)
        assertEquals(
            listOf(
                "places",
                "road-name-major",
                "road-name-minor",
                "road-ref",
                "water-name-line",
                "water-name-area",
                "poi-peak",
                "poi-label",
                "boundaries",
            ),
            ProtomapsStyle.NAMES,
        )
        for (id in ProtomapsStyle.NAMES) {
            assertTrue(style.contains("\"id\":\"$id\""))
        }
        assertTrue(style.contains("\"source-layer\":\"roads\""))
        assertTrue(style.contains("\"source-layer\":\"water\""))
        assertTrue(style.contains("\"source-layer\":\"pois\""))
        assertTrue(style.contains("\"symbol-placement\":\"line\""))
        assertTrue(style.contains("\"text-field\":[\"get\",\"name\"]"))
        assertTrue(style.contains("\"text-field\":[\"get\",\"ref\"]"))
        assertTrue(style.contains("\"text-font\":[\"Noto Sans Regular\"]"))
        assertTrue(style.contains("\"minzoom\":11"))
        assertTrue(style.contains("\"minzoom\":15"))
        assertTrue(style.contains("\"minzoom\":10"))
        assertTrue(style.contains("\"minzoom\":13"))
        assertTrue(style.contains("\"minzoom\":6"))
        assertTrue(style.contains("\"minzoom\":14"))
        assertTrue(style.contains("[\"get\",\"kind\"],\"peak\""))
        assertTrue(style.contains("minor_road"))
        assertTrue(style.contains("asset://fonts/{fontstack}/{range}.pbf"))
        assertFalse(style.contains("protomaps.github.io"))
        val glyphs = findProjectFile("src/main/assets/fonts/Noto Sans Regular/0-255.pbf").parentFile
            ?: error("glyph directory missing")
        val glyphCount = glyphs.listFiles()?.count { it.extension == "pbf" }
        assertEquals(256, glyphCount)
        assertTrue(findProjectFile("src/main/assets/fonts/OFL.txt").readText().contains("SIL Open Font License"))
        assertTrue(style.contains("\"id\":\"road-highway\""))
        assertTrue(style.contains("\"id\":\"water-fill\""))
        assertTrue(style.contains("\"id\":\"buildings\""))
        assertTrue(style.contains("\"visibility\":\"none\""))
        assertFalse(style.contains("\"id\":\"opt-hospital\""))
        assertFalse(style.contains("\"survival\""))
        assertFalse(style.contains("memory-pins"))
        assertFalse(style.contains("opt-food"))
        assertFalse(style.contains("opt-fuel"))
        assertFalse(style.contains("\"well\""))
        assertTrue(style.contains("social_facility"))
        assertFalse(style.contains("\"Hospital\""))
        val boundaries = style.substringAfter("\"id\":\"boundaries\"").substringBefore("\"id\":\"places\"")
        assertFalse(boundaries.contains("visibility"))
        assertEquals(
            listOf("road-highway", "road-major", "road-minor"),
            ProtomapsStyle.STREETS,
        )
    }

    @Test
    fun survivalMarkersUseTheAgreedColorsWhenTheStateFileIsPresent() {
        val dir = java.nio.file.Files.createTempDirectory("ark-style").toFile()
        val base = java.io.File(dir, "protomaps-us-md.pmtiles")
        val side = java.io.File(dir, "protomaps-us-md.pois.pmtiles")
        val neighbor = java.io.File(dir, "protomaps-us-pa.pmtiles")
        val neighborSide = java.io.File(dir, "protomaps-us-pa.pois.pmtiles")
        base.writeBytes(ByteArray(200))
        side.writeBytes(ByteArray(200))
        val style = ProtomapsStyle.forFile(base)
        JSONObject(style)
        assertTrue(style.contains("\"survival\""))
        assertFalse(style.contains("\"US-PA\""))
        val markerColors = mapOf(
            "opt-emergency" to "#D99A1E",
            "opt-hut" to "#6A1B9A",
            "opt-water" to "#38BDF8",
            "opt-spring" to "#9fd4ea",
            "opt-camp" to "#d7c4a1",
            "opt-hospital" to "#0D9488",
            "opt-fire" to "#D32F2F",
            "opt-police" to "#4169E1",
        )
        for ((id, color) in markerColors) {
            assertTrue(style.contains("\"id\":\"$id\",\"type\":\"circle\""))
            assertTrue(style.contains("\"circle-color\":\"$color\""))
            assertTrue(style.contains("\"id\":\"$id-label\",\"type\":\"symbol\""))
            assertTrue(style.contains("\"id\":\"$id-count\",\"type\":\"symbol\""))
            assertFalse(ProtomapsStyle.NAMES.contains("$id-label"))
            assertFalse(ProtomapsStyle.NAMES.contains("$id-count"))
        }
        val markerIcons = mapOf(
            "opt-emergency" to "ark-emergency-shelter",
            "opt-water" to "ark-emergency-water",
            "opt-hospital" to "ark-emergency-hospital",
            "opt-fire" to "ark-emergency-fire",
            "opt-police" to "ark-emergency-police",
        )
        for ((id, image) in markerIcons) {
            assertTrue(style.contains("\"id\":\"$id-icon\",\"type\":\"symbol\""))
            assertTrue(style.contains("\"icon-image\":\"$image\""))
        }
        assertFalse(style.contains("\"id\":\"opt-hut-icon\""))
        assertFalse(style.contains("\"id\":\"opt-spring-icon\""))
        assertFalse(style.contains("\"id\":\"opt-camp-icon\""))
        assertTrue(style.contains("\"circle-radius\":[\"interpolate\",[\"exponential\",1.4],[\"zoom\"],10,4,14,7,16,9,18,12]"))
        assertTrue(style.contains("\"minzoom\":16"))
        assertTrue(style.contains("\"maxzoom\":12"))
        assertTrue(style.contains("\"text-optional\":true"))
        assertTrue(style.contains("\"text-anchor\":\"left\""))
        assertTrue(style.contains("\"text-offset\":[0.8,0]"))
        assertFalse(style.contains("\"Hospital\""))
        assertTrue(style.contains("[\"==\",[\"get\",\"c\"],\"hospital\"]"))
        assertTrue(style.contains("[\"==\",[\"get\",\"n\"],1]"))
        neighbor.writeBytes(ByteArray(200))
        neighborSide.writeBytes(ByteArray(200))
        val both = ProtomapsStyle.forFiles(listOf(base, neighbor))
        JSONObject(both)
        assertTrue(both.contains("\"survival-0\""))
        assertTrue(both.contains("\"survival-1\""))
        assertTrue(both.contains("\"id\":\"opt-hospital@0\""))
        assertTrue(both.contains("\"id\":\"opt-hospital-icon@0\""))
        assertTrue(both.contains("\"id\":\"opt-hospital-icon@1\""))
        assertTrue(both.contains("\"id\":\"opt-hospital-count@1\""))
        assertTrue(both.contains("\"US-MD\""))
        assertTrue(both.contains("\"US-PA\""))
        dir.deleteRecursively()
    }

    @Test
    fun optionalWaterFiltersAndForestFillAreValidAndVisible() {
        val style = ProtomapsStyle.forFile(File("protomaps-us-md.pmtiles"))
        val layers = JSONObject(style).getJSONArray("layers")
        val byId = (0 until layers.length())
            .map { layers.getJSONObject(it) }
            .associateBy { it.getString("id") }
        for (id in listOf("opt-lakes", "opt-rivers")) {
            val filter = byId.getValue(id).getJSONArray("filter").toString()
            assertTrue("$id filter must use geometry-type", filter.contains("[\"geometry-type\"]"))
            assertFalse("$id filter must not mix legacy type", filter.contains("\"\$type\""))
        }
        val forest = byId.getValue("opt-forest").getJSONObject("paint")
        assertEquals(0.58, forest.getDouble("fill-opacity"), 1e-9)
        assertEquals("#2f7a3f", forest.getString("fill-color"))
    }

    private fun findProjectFile(relative: String): File {
        val candidates = listOf(File(relative), File("app/$relative"))
        return candidates.firstOrNull { it.isFile } ?: error("$relative not found from ${File(".").absolutePath}")
    }
}
