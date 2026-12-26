package com.example.arkmobile

import com.example.arkmobile.map.MapAvailability
import com.example.arkmobile.map.MapDataCatalog
import com.example.arkmobile.map.MapDownloadPlan
import com.example.arkmobile.map.MapNavigation
import com.example.arkmobile.map.MapRegionCatalog
import com.example.arkmobile.map.ProtomapsStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

class MapNorthAmericaTest {

    @Test
    fun catalogCoversNinetySixRegions() {
        val regions = MapRegionCatalog.parse(catalog().readText())
        val downloadable = MapRegionCatalog.downloadable(regions)
        assertEquals(96, downloadable.size)
        assertEquals(51, downloadable.count { it.countryCode == "US" })
        assertEquals(13, downloadable.count { it.countryCode == "CA" })
        assertEquals(32, downloadable.count { it.countryCode == "MX" })
        assertEquals(10, regions.count { it.kind == "province" })
        assertEquals(3, regions.count { it.kind == "territory" })
        assertEquals(1, regions.count { it.kind == "capital" && it.id == "MX-CMX" })
        assertEquals(regions.size, regions.map { it.id }.toSet().size)
        for (region in downloadable) {
            val box = region.bounds
            assertTrue(region.id, box.minLatitude < box.maxLatitude)
            assertTrue(region.id, box.minLongitude < box.maxLongitude)
            assertTrue(box.minLatitude >= -85.0 && box.maxLatitude <= 85.0)
            assertTrue(box.minLongitude >= -180.0 && box.maxLongitude <= 180.0)
        }
        val mexicoCity = regions.single { it.id == "MX-CMX" }
        assertTrue(mexicoCity.bounds.contains(19.4326, -99.1332))
        assertEquals("MX-CMX", MapRegionCatalog.containingState(regions, 19.4326, -99.1332)?.id)
        val britishColumbia = regions.single { it.id == "CA-BC" }
        assertTrue(britishColumbia.bounds.contains(49.2827, -123.1207))
        assertEquals("CA-BC", MapRegionCatalog.containingState(regions, 49.2827, -123.1207)?.id)
    }

    @Test
    fun optionalLayersDoNotInventSizes() {
        val layers = MapDataCatalog.layers
        assertEquals(layers.size, layers.map { it.id }.toSet().size)
        assertEquals(
            listOf(
                "elevation",
                "hillshade",
                "slope",
                "forest",
                "rivers",
                "lakes",
                "springs",
                "wetlands",
                "public-lands",
                "campsites",
                "shelters",
                "farmland",
                "hospitals",
                "fire-stations",
                "emergency-shelters",
                "drinking-water",
                "police",
            ),
            layers.map { it.id },
        )
        assertEquals(
            listOf(
                "Terrain and Navigation",
                "Water",
                "Shelter and Resources",
                "Emergency Services",
            ),
            MapDataCatalog.categories(),
        )
        assertTrue(layers.none { it.availability == MapAvailability.UNAVAILABLE })
        assertTrue(layers.any { it.availability == MapAvailability.PARTIAL })
        assertEquals(listOf("opt-hut"), layers.single { it.id == "shelters" }.styleIds)
        assertEquals(listOf("opt-emergency"), layers.single { it.id == "emergency-shelters" }.styleIds)
        assertEquals(listOf("opt-police"), layers.single { it.id == "police" }.styleIds)
        assertTrue(layers.none { it.id == "watersheds" || it.id == "food" || it.id == "declination" || it.id == "aspect" })
        for (layer in layers) {
            if (layer.downloadUrl != null) {
                assertTrue(layer.extraDownloadBytes != null && layer.extraDownloadBytes > 0L)
                assertTrue(!layer.checksum.isNullOrBlank())
            }
            if (layer.availability == MapAvailability.UNAVAILABLE) {
                assertNull(layer.downloadUrl)
                assertNull(layer.extraDownloadBytes)
                assertNull(layer.checksum)
            }
            if (layer.styleIds.isNotEmpty()) {
                assertEquals(0L, layer.extraDownloadBytes)
            }
        }
        val style = ProtomapsStyle.forFile(File("protomaps-us-md.pmtiles"))
        val onBasemap = setOf(
            "opt-forest",
            "opt-rivers",
            "opt-lakes",
            "opt-wetland",
            "opt-protected",
            "opt-farmland",
        )
        for (id in ProtomapsStyle.OPTIONAL_IDS) {
            if (id in onBasemap) {
                assertTrue(style.contains("\"id\":\"$id\""))
                assertTrue(style.contains("\"visibility\":\"none\""))
            } else {
                assertFalse(style.contains("\"id\":\"$id\""))
            }
        }
        assertFalse(style.contains("\"id\":\"road-highway@"))
        val both = ProtomapsStyle.forFiles(listOf(File("a.pmtiles"), File("b.pmtiles")))
        assertTrue(both.contains("\"basemap-0\""))
        assertTrue(both.contains("\"basemap-1\""))
        assertTrue(both.contains("\"id\":\"road-highway@0\""))
        assertTrue(both.contains("\"id\":\"road-highway@1\""))
        assertEquals(1, both.split("\"id\":\"background\"").size - 1)
    }

    @Test
    fun downloadPlanSkipsInstalledRegionsAndUnknownSizes() {
        val selected = listOf(
            MapDownloadPlan.Choice("US-MD", installed = true, installedBytes = 100L),
            MapDownloadPlan.Choice("CA-BC", installed = false, installedBytes = 0L),
        )
        assertEquals(listOf("CA-BC"), MapDownloadPlan.toDownload(selected))
        assertEquals(listOf("US-MD"), MapDownloadPlan.toUpdate(selected))
        assertNull(MapDownloadPlan.additionalDownloadBytes(selected))
        assertEquals(100L, MapDownloadPlan.installedBytes(selected))
        assertEquals(
            0L,
            MapDownloadPlan.additionalDownloadBytes(listOf(MapDownloadPlan.Choice("US-MD", true, 100L))),
        )
        assertEquals(setOf("CA-BC"), MapDownloadPlan.missingCoverage(setOf("US-MD", "CA-BC"), setOf("US-MD")))
    }

    @Test
    fun straightLineIsNotTurnByTurn() {
        assertFalse(MapNavigation.ROAD_ROUTING)
        val north = MapNavigation.straightLine(0.0, 0.0, 1.0, 0.0)
        val east = MapNavigation.straightLine(0.0, 0.0, 0.0, 1.0)
        assertTrue(north.meters > 100_000.0)
        assertTrue(abs(north.bearingDegrees) < 1.0 || abs(north.bearingDegrees - 360.0) < 1.0)
        assertTrue(abs(east.bearingDegrees - 90.0) < 1.0)
        assertEquals("N", MapNavigation.compassPoint(0.0))
        assertEquals("E", MapNavigation.compassPoint(90.0))
    }

    @Test
    fun optionalLayerIsOnThePhoneOnlyWhenItsDataIsAlreadyThere() {
        val forest = MapDataCatalog.layers.single { it.id == "forest" }
        val elevation = MapDataCatalog.layers.single { it.id == "elevation" }
        val slope = MapDataCatalog.layers.single { it.id == "slope" }
        assertFalse(MapDataCatalog.onPhone(forest, hasBasicMap = false))
        assertTrue(MapDataCatalog.onPhone(forest, hasBasicMap = true))
        assertFalse(MapDataCatalog.onPhone(elevation, hasBasicMap = true))
        assertTrue(MapDataCatalog.onPhone(elevation, hasBasicMap = true, hasElevation = true))
        assertTrue(MapDataCatalog.onPhone(slope, hasBasicMap = false, hasElevation = true))
        assertFalse(MapDataCatalog.onPhone(slope, hasBasicMap = true, hasElevation = false))
        assertNull(elevation.extraDownloadBytes)
        assertNull(elevation.downloadUrl)
        assertEquals(0L, forest.extraDownloadBytes)
    }

    @Test
    fun installedElevationIsEnabledByDefaultUntilUserChoosesOtherwise() {
        assertEquals(emptySet<String>(), MapDataCatalog.defaultOptionalIds(hasElevation = false))
        assertEquals(
            setOf(MapDataCatalog.ELEVATION_ID),
            MapDataCatalog.defaultOptionalIds(hasElevation = true),
        )
        assertTrue(MapDataCatalog.layers.none { it.defaultOn })
    }

    private fun catalog(): File {
        val candidates = listOf(File("src/main/assets/map_regions.json"), File("app/src/main/assets/map_regions.json"))
        return candidates.firstOrNull { it.isFile } ?: error("map_regions.json not found")
    }
}
