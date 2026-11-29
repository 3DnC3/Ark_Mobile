package com.example.arkmobile

import com.example.arkmobile.map.BoundingBoxData
import com.example.arkmobile.map.GeoPointData
import com.example.arkmobile.map.HydrographyFlow
import com.example.arkmobile.map.MapLayer
import com.example.arkmobile.map.MapLayers
import com.example.arkmobile.map.MapProjection
import com.example.arkmobile.map.MapRegion
import com.example.arkmobile.map.MapRegionCatalog
import com.example.arkmobile.map.MapRegionDownloads
import com.example.arkmobile.map.TrackData
import com.example.arkmobile.map.VectorOverlayParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File

class MapOfflineTest {

    @Test
    fun projectionRoundTripsAndInvertsPanZoom() {
        val bounds = BoundingBoxData(0.0, 10.0, 0.0, 10.0)
        val width = 1000f
        val height = 1000f
        val center = MapProjection.viewToGeo(500f, 500f, width, height, 0f, 0f, 1f, bounds)
        assertEquals(5.0, center.latitude, 0.0001)
        assertEquals(5.0, center.longitude, 0.0001)

        val northwest = MapProjection.contentToGeo(150f, 150f, width, height, bounds)
        assertEquals(10.0, northwest.latitude, 0.0001)
        assertEquals(0.0, northwest.longitude, 0.0001)

        val southeast = MapProjection.contentToGeo(850f, 850f, width, height, bounds)
        assertEquals(0.0, southeast.latitude, 0.0001)
        assertEquals(10.0, southeast.longitude, 0.0001)

        val zoomed = MapProjection.viewToGeo(600f, 500f, width, height, 0f, 0f, 2f, bounds)
        assertEquals(5.0, zoomed.latitude, 0.0001)
        assertEquals(5.714286, zoomed.longitude, 0.0001)

        val corner = GeoPointData(0.0, 10.0)
        val (offsetX, offsetY) = MapProjection.offsetToCenter(corner, width, height, bounds, 1f)
        val centered = MapProjection.viewToGeo(500f, 500f, width, height, offsetX, offsetY, 1f, bounds)
        assertEquals(0.0, centered.latitude, 0.0001)
        assertEquals(10.0, centered.longitude, 0.0001)

        val annapolis = GeoPointData(38.9784, -76.4922)
        val maryland = BoundingBoxData(37.911717, 39.723043, -79.487651, -75.048939)
        val (contentX, contentY) = MapProjection.geoToContent(annapolis, width, height, maryland)
        val back = MapProjection.contentToGeo(contentX, contentY, width, height, maryland)
        assertEquals(annapolis.latitude, back.latitude, 0.000001)
        assertEquals(annapolis.longitude, back.longitude, 0.000001)
    }

    @Test
    fun flowArrowsFollowUsgsFlowDir() {
        val points = listOf(
            GeoPointData(39.0, -76.7),
            GeoPointData(39.1, -76.6),
            GeoPointData(39.2, -76.5),
        )
        assertNull(HydrographyFlow.arrowVector(points, null))
        assertNull(HydrographyFlow.arrowVector(points, HydrographyFlow.UNKNOWN))
        val withDigitized = HydrographyFlow.arrowVector(points, HydrographyFlow.WITH_DIGITIZED)
        assertEquals(39.1, withDigitized!!.first.latitude, 0.0001)
        assertEquals(39.2, withDigitized.second.latitude, 0.0001)
        val counter = HydrographyFlow.arrowVector(points, HydrographyFlow.COUNTER_DIGITIZED)
        assertEquals(39.1, counter!!.first.latitude, 0.0001)
        assertEquals(39.0, counter.second.latitude, 0.0001)
    }

    @Test
    fun layerNamesDoNotTreatTrailsAsRail() {
        assertEquals(MapLayer.STREETS, MapLayers.classify("Appalachian Trail"))
        assertEquals(MapLayer.RAILROAD, MapLayers.classify("B&O Railroad"))
        assertEquals(MapLayer.WATERWAYS, MapLayers.classify("Patapsco River"))
        assertEquals(MapLayer.POWER, MapLayers.classify("Transmission Line"))
        assertEquals(MapLayer.BUILDINGS, MapLayers.classify("Warehouse", explicit = "buildings"))
        assertEquals(MapLayer.NAMES, MapLayers.classify("Camp", fallback = MapLayer.NAMES))
        assertEquals(MapLayer.WATERWAYS, MapLayers.classify("Unknown Run", explicit = "waterways"))
        val tracks = listOf(
            TrackData("1", "Road", emptyList(), layer = MapLayer.STREETS),
            TrackData("2", "River", listOf(GeoPointData(1.0, 2.0)), layer = MapLayer.WATERWAYS, flowDir = 1),
        )
        val visible = MapLayers.filterTracks(tracks, setOf(MapLayer.STREETS))
        assertEquals(listOf(MapLayer.STREETS), visible.map { it.layer })
    }

    @Test
    fun parsersReadFlowDirAndLayers() {
        val gpx = """
            <gpx version="1.1">
              <wpt lat="38.9784" lon="-76.4922"><name>Annapolis</name><layer>names</layer></wpt>
              <trk><name>Patapsco River</name><flowDir>1</flowDir><trkseg>
                <trkpt lat="39.22" lon="-76.70"/><trkpt lat="39.19" lon="-76.52"/>
              </trkseg></trk>
              <trk><name>Unknown Run</name><layer>waterways</layer><flowDir>0</flowDir><trkseg>
                <trkpt lat="39.10" lon="-76.80"/><trkpt lat="39.08" lon="-76.76"/>
              </trkseg></trk>
            </gpx>
        """.trimIndent()
        val parsed = VectorOverlayParser.parseGpx(ByteArrayInputStream(gpx.toByteArray())).getOrThrow()
        assertEquals(MapLayer.NAMES, parsed.waypoints.single().layer)
        assertEquals(MapLayer.WATERWAYS, parsed.tracks[0].layer)
        assertEquals(1, parsed.tracks[0].flowDir)
        assertNotNull(HydrographyFlow.arrowVector(parsed.tracks[0].points, parsed.tracks[0].flowDir))
        assertEquals(0, parsed.tracks[1].flowDir)
        assertNull(HydrographyFlow.arrowVector(parsed.tracks[1].points, parsed.tracks[1].flowDir))

        val kml = """
            <kml><Document><Placemark><name>Herring Creek</name>
              <ExtendedData><Data name="FlowDir"><value>2</value></Data>
              <Data name="layer"><value>waterways</value></Data></ExtendedData>
              <LineString><coordinates>-76.58,39.25 -76.54,39.29</coordinates></LineString>
            </Placemark></Document></kml>
        """.trimIndent()
        val line = VectorOverlayParser.parseKml(ByteArrayInputStream(kml.toByteArray())).getOrThrow().tracks.single()
        assertEquals(MapLayer.WATERWAYS, line.layer)
        assertEquals(2, line.flowDir)
        val arrow = HydrographyFlow.arrowVector(line.points, line.flowDir)
        assertEquals(39.25, arrow!!.second.latitude, 0.0001)
    }

    @Test
    fun catalogListsStatesAndMarylandSample() {
        val regions = MapRegionCatalog.parse(catalogFile().readText())
        assertEquals(states, regions.filter { it.kind == "state" }.map { it.id.removePrefix("US-") }.toSet())
        assertEquals(1, regions.count { it.kind == "district" && it.id == "US-DC" })
        assertEquals(
            setOf("US-NORTHEAST", "US-MID-ATLANTIC", "US-SOUTHEAST", "US-MIDWEST", "US-SOUTHWEST", "US-WEST"),
            regions.filter { it.kind == "multi" }.map { it.id }.toSet(),
        )
        assertEquals(regions.size, regions.map { it.id }.toSet().size)
        val maryland = regions.single { it.id == "US-MD" }
        assertTrue(maryland.poc)
        assertEquals("maryland_poc.gpx", maryland.sampleAsset)
        assertNull(MapRegionDownloads.spec(maryland))
        assertTrue(maryland.bounds.contains(38.9784, -76.4922))
        assertEquals("US-MD", MapRegionCatalog.containingState(regions, 38.9784, -76.4922)?.id)
        assertEquals("US-DC", MapRegionCatalog.containingState(regions, 38.9072, -77.0369)?.id)

        val sample = VectorOverlayParser.parseGpx(sampleFile().inputStream()).getOrThrow()
        val layers = sample.tracks.map { it.layer }.toSet() + sample.waypoints.map { it.layer }.toSet()
        assertEquals(MapLayer.entries.toSet(), layers)
        assertTrue(sample.tracks.any { it.flowDir == 1 })
        assertTrue(sample.tracks.any { it.flowDir == 0 })
        assertTrue(sample.tracks.any { it.flowDir == 2 })
        val points = sample.waypoints.map { it.position } + sample.tracks.flatMap { it.points }
        assertTrue(points.all { maryland.bounds.contains(it.latitude, it.longitude) })
    }

    @Test
    fun downloadSpecRequiresAnHttpsMapPackage() {
        val region = MapRegion(
            id = "US-MD",
            name = "Maryland",
            kind = "state",
            poc = true,
            bounds = BoundingBoxData(37.9, 39.7, -79.5, -75.0),
            sampleAsset = null,
            downloadUrl = "https://maps.example.com/maryland.mbtiles",
            fileName = "maryland.mbtiles",
            sizeBytes = 42L,
            layers = emptyList(),
        )
        val spec = MapRegionDownloads.spec(region)
        assertEquals("mbtiles", spec!!.extension)
        assertEquals("06_Nature_Outdoor_Geography", spec.category)
        assertEquals("04_MAPS", com.example.arkmobile.library.LibraryPaths.topFolder(spec.extension))
        assertEquals("https://maps.example.com/maryland.mbtiles", spec.url)
        assertNull(MapRegionDownloads.spec(region.copy(downloadUrl = "http://maps.example.com/maryland.mbtiles")))
        assertNull(
            MapRegionDownloads.spec(
                region.copy(fileName = "notes.pdf", downloadUrl = "https://maps.example.com/notes.pdf"),
            ),
        )
    }

    private fun catalogFile(): File = findProjectFile("src/main/assets/map_regions.json")

    private fun sampleFile(): File = findProjectFile("src/main/assets/map_samples/maryland_poc.gpx")

    private fun findProjectFile(relative: String): File {
        val candidates = listOf(File(relative), File("app/$relative"))
        return candidates.firstOrNull { it.isFile } ?: error("$relative not found from ${File(".").absolutePath}")
    }

    private val states = setOf(
        "AL", "AK", "AZ", "AR", "CA", "CO", "CT", "DE", "FL", "GA",
        "HI", "ID", "IL", "IN", "IA", "KS", "KY", "LA", "ME", "MD",
        "MA", "MI", "MN", "MS", "MO", "MT", "NE", "NV", "NH", "NJ",
        "NM", "NY", "NC", "ND", "OH", "OK", "OR", "PA", "RI", "SC",
        "SD", "TN", "TX", "UT", "VT", "VA", "WA", "WV", "WI", "WY",
    )
}
