package com.example.arkmobile

import com.example.arkmobile.map.ProtomapsStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ProtomapsStyleTest {

    @Test
    fun namesToggleIncludesStreetWaterAndPoiLabels() {
        val style = ProtomapsStyle.forFile(File("protomaps-us-md.pmtiles"))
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
        assertFalse(style.contains("memory-pins"))
        assertEquals(
            listOf("road-highway", "road-major", "road-minor"),
            ProtomapsStyle.STREETS,
        )
    }

    private fun findProjectFile(relative: String): File {
        val candidates = listOf(File(relative), File("app/$relative"))
        return candidates.firstOrNull { it.isFile } ?: error("$relative not found from ${File(".").absolutePath}")
    }
}
