package com.example.arkmobile

import com.example.arkmobile.map.BoundingBoxData
import com.example.arkmobile.map.EncodedTile
import com.example.arkmobile.map.LonLatBounds
import com.example.arkmobile.map.MapRegion
import com.example.arkmobile.map.MvtDecoder
import com.example.arkmobile.map.MvtPoint
import com.example.arkmobile.map.MvtValue
import com.example.arkmobile.map.PmTiles
import com.example.arkmobile.map.ProtomapsFiles
import com.example.arkmobile.map.ProtomapsStyle
import com.example.arkmobile.map.SurvivalPois
import com.example.arkmobile.map.WebMercator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile

class SurvivalPoisTest {

    @Test
    fun pointCodecKeepsTheFeatureIdAndCanSkipOtherLayers() {
        val roads = MvtPoint(1, 1, 0, mapOf("kind" to MvtValue.Text("highway"), "name" to MvtValue.Text("Road")))
        val hospital = MvtPoint(
            20,
            30,
            7,
            mapOf("kind" to MvtValue.Text("hospital"), "name" to MvtValue.Text("General")),
        )
        val tile = MvtDecoder.encodeTile(listOf("roads" to listOf(roads), "pois" to listOf(hospital)))
        assertEquals(MvtDecoder.LAYER_VERSION, firstLayerVersion(tile))
        assertEquals(2, MvtDecoder.LAYER_VERSION)
        assertEquals(2, MvtDecoder.decode(tile).size)
        val only = MvtDecoder.decode(tile, "pois")
        assertEquals(1, only.size)
        assertEquals("pois", only[0].layer)
        assertEquals(7L, only[0].id)
        assertEquals("General", only[0].properties["name"])
        assertEquals(MvtDecoder.POINT, only[0].type)
    }

    @Test
    fun stateFileKeepsLowerZoomPlacesClustersAndDropsDuplicates() {
        val dir = java.nio.file.Files.createTempDirectory("ark-pois").toFile()
        val basemap = File(dir, "protomaps-us-md.pmtiles")
        plant(
            basemap,
            listOf(
                Plant(-76.600, 39.200, "hospital", "General", 99),
                Plant(-76.600, 39.200, "hospital", null, 99),
                Plant(-76.604, 39.204, "hospital", null, 11),
                Plant(-76.596, 39.196, "hospital", "City", 12),
                Plant(-76.602, 39.198, "spring", null, 0),
                Plant(-76.602, 39.198, "spring", "Cold Spring", 0),
                Plant(-76.598, 39.202, "social_facility", "Shelter A", 40),
                Plant(-76.606, 39.194, "alpine_hut", "Cabin", 41),
                Plant(-76.594, 39.206, "well", "Old Well", 42),
                Plant(-76.608, 39.192, "hut", "Plain Hut", 43),
                Plant(-76.592, 39.208, "camp_site", "Camp", 44),
                Plant(-76.610, 39.190, "drinking_water", "Fountain", 45),
                Plant(-76.590, 39.210, "fire_station", "Station 1", 46),
                Plant(-75.900, 40.400, "police", "Border Post", 77),
            ),
        )
        val regions = listOf(
            region("US-MD", -79.5, 37.9, -75.0, 39.7),
            region("US-PA", -80.6, 39.7, -74.7, 42.3),
        )
        val side = SurvivalPois.build(basemap, regions)
        assertTrue(side != null && side.isFile)
        assertTrue(SurvivalPois.isFresh(basemap))
        assertEquals("protomaps-us-md.pois.pmtiles", side!!.name)
        assertTrue(ProtomapsFiles.isBasemap(basemap))
        assertFalse(ProtomapsFiles.isBasemap(side))
        assertTrue(ProtomapsFiles.sidecars(basemap).any { it.name == side.name })
        val stamped = side.lastModified()
        assertEquals(side.absolutePath, SurvivalPois.build(basemap, regions)!!.absolutePath)
        assertEquals(stamped, side.lastModified())
        val header = headerOf(side)
        assertEquals(4, header.minZoom)
        assertEquals(14, header.maxZoom)
        assertEquals(basemap.length(), sourceBytes(side))
        assertTrue(side.length() > PmTiles.HEADER_BYTES)
        assertTrue(side.length() < basemap.length() * 20 + 200_000)

        for (zoom in listOf(5, 8, 10)) {
            val features = featuresAt(side, zoom)
            val hospitals = features.filter { it.properties["c"] == "hospital" }
            assertEquals("zoom $zoom", 1, hospitals.size)
            assertEquals("3", hospitals[0].properties["n"])
            assertFalse(hospitals[0].properties.containsKey("name"))
            assertEquals("US-MD", hospitals[0].properties["s"])
            val spring = features.single { it.properties["c"] == "spring" }
            assertEquals("1", spring.properties["n"])
            assertEquals("Cold Spring", spring.properties["name"])
            assertEquals("US-MD", spring.properties["s"])
        }
        for (zoom in listOf(12, 14)) {
            val features = featuresAt(side, zoom)
            val hospitals = features.filter { it.properties["c"] == "hospital" }
            assertEquals("zoom $zoom", 3, hospitals.size)
            assertTrue(hospitals.all { it.properties["n"] == "1" })
            assertEquals(setOf("General", "City"), hospitals.mapNotNull { it.properties["name"] }.toSet())
            assertEquals(1, hospitals.count { !it.properties.containsKey("name") })
            assertTrue(hospitals.all { it.properties["s"] == "US-MD" })
            val spring = features.single { it.properties["c"] == "spring" }
            assertEquals("Cold Spring", spring.properties["name"])
        }
        val close = featuresAt(side, 14)
        assertEquals("Shelter A", close.single { it.properties["c"] == "shelter" }.properties["name"])
        assertEquals("Cabin", close.single { it.properties["c"] == "hut" }.properties["name"])
        assertEquals("Camp", close.single { it.properties["c"] == "camp" }.properties["name"])
        assertEquals("Fountain", close.single { it.properties["c"] == "water" }.properties["name"])
        assertEquals("Station 1", close.single { it.properties["c"] == "fire" }.properties["name"])
        val police = close.single { it.properties["c"] == "police" }
        assertEquals("Border Post", police.properties["name"])
        assertEquals("US-PA", police.properties["s"])
        assertEquals("77", police.properties["id"])
        assertTrue(close.none { it.properties["name"] == "Old Well" || it.properties["name"] == "Plain Hut" })
        val wide = featuresAt(side, 5)
        assertTrue(wide.any { it.properties["c"] == "police" && it.properties["s"] == "US-PA" })

        val style = ProtomapsStyle.forFiles(listOf(basemap))
        assertTrue(style.contains("\"survival\""))
        assertFalse(style.contains("\"US-PA\""))
        ProtomapsFiles.deleteSidecars(basemap)
        assertFalse(side.exists())
        dir.deleteRecursively()
    }

    @Test
    fun categoriesStayInsideTheSupportedList() {
        assertEquals("hospital", SurvivalPois.categoryOf("clinic"))
        assertEquals("hospital", SurvivalPois.categoryOf("dentist"))
        assertEquals("shelter", SurvivalPois.categoryOf("social_facility"))
        assertEquals("hut", SurvivalPois.categoryOf("wilderness_hut"))
        assertEquals("spring", SurvivalPois.categoryOf("watering_place"))
        assertEquals("water", SurvivalPois.categoryOf("water_point"))
        assertEquals("camp", SurvivalPois.categoryOf("camp_site"))
        assertNull(SurvivalPois.categoryOf("well"))
        assertNull(SurvivalPois.categoryOf("hut"))
        assertNull(SurvivalPois.categoryOf("fuel"))
    }

    @Test
    fun anEmptyScanStillWritesAFreshFile() {
        val dir = java.nio.file.Files.createTempDirectory("ark-pois-empty").toFile()
        val basemap = File(dir, "protomaps-us-de.pmtiles")
        plant(basemap, listOf(Plant(-75.5, 39.0, "peak", "Hill", 3)))
        val side = SurvivalPois.build(basemap, emptyList())
        assertTrue(SurvivalPois.isFresh(basemap))
        assertTrue(featuresAt(side!!, 8).isEmpty())
        assertEquals(14, headerOf(side).maxZoom)
        dir.deleteRecursively()
    }

    @Test
    fun anOldSidecarWithoutSchemaIsRebuilt() {
        val dir = java.nio.file.Files.createTempDirectory("ark-pois-old").toFile()
        val basemap = File(dir, "protomaps-us-de.pmtiles")
        plant(basemap, listOf(Plant(-75.5, 39.0, "peak", "Hill", 3)))
        val side = SurvivalPois.sidecar(basemap)
        side.outputStream().use { output ->
            PmTiles.writeGenerated(
                tiles = emptyList(),
                bounds = LonLatBounds(-80.6, 37.5, -74.5, 42.5),
                metadata = """{"sourceBytes":${basemap.length()}}""".toByteArray(),
                output = output,
                minZoom = 4,
                maxZoom = 14,
            )
        }
        assertFalse(SurvivalPois.isFresh(basemap))
        assertTrue(SurvivalPois.build(basemap, emptyList()) != null)
        assertTrue(SurvivalPois.isFresh(basemap))
        dir.deleteRecursively()
    }

    private fun firstLayerVersion(tile: ByteArray): Int? {
        var pos = 0
        fun varint(): Long {
            var result = 0L
            var shift = 0
            while (true) {
                val bite = tile[pos++].toInt() and 0xFF
                result = result or ((bite and 0x7F).toLong() shl shift)
                if (bite and 0x80 == 0) return result
                shift += 7
            }
        }
        fun skip(wire: Int) {
            when (wire) {
                0 -> varint()
                1 -> pos += 8
                2 -> {
                    val length = varint().toInt()
                    pos += length
                }
                5 -> pos += 4
                else -> error("Unsupported wire type $wire")
            }
        }
        while (pos < tile.size) {
            val tag = varint().toInt()
            val field = tag ushr 3
            val wire = tag and 7
            if (field == 3 && wire == 2) {
                val length = varint().toInt()
                val end = pos + length
                var version: Int? = null
                while (pos < end) {
                    val inner = varint().toInt()
                    val innerField = inner ushr 3
                    val innerWire = inner and 7
                    if (innerField == 15 && innerWire == 0) {
                        version = varint().toInt()
                    } else {
                        skip(innerWire)
                    }
                }
                return version
            }
            skip(wire)
        }
        return null
    }

    private data class Plant(
        val lon: Double,
        val lat: Double,
        val kind: String,
        val name: String?,
        val id: Long,
    )

    private fun plant(file: File, points: List<Plant>) {
        val tiles = LinkedHashMap<Long, MutableList<MvtPoint>>()
        for (point in points) {
            val (x, y) = WebMercator.tileXY(point.lon, point.lat, 15)
            val (px, py) = SurvivalPois.pixelInTile(point.lon, point.lat, 15, x, y)
            val props = linkedMapOf<String, MvtValue>("kind" to MvtValue.Text(point.kind))
            if (point.name != null) props["name"] = MvtValue.Text(point.name)
            val id = PmTiles.zxyToTileId(15, x, y)
            tiles.getOrPut(id) { ArrayList() }.add(MvtPoint(px, py, point.id, props))
        }
        val encoded = tiles.map { (id, pts) ->
            EncodedTile(id, PmTiles.gzip(MvtDecoder.encodeTile(listOf("pois" to pts))))
        }
        file.outputStream().use { output ->
            PmTiles.writeGenerated(
                tiles = encoded,
                bounds = LonLatBounds(-80.6, 37.5, -74.5, 42.5),
                metadata = """{"vector_layers":[{"id":"pois"}]}""".toByteArray(),
                output = output,
                minZoom = 15,
                maxZoom = 15,
            )
        }
    }

    private fun region(id: String, west: Double, south: Double, east: Double, north: Double): MapRegion {
        return MapRegion(
            id = id,
            name = id,
            kind = "state",
            poc = false,
            bounds = BoundingBoxData(south, north, west, east),
            sampleAsset = null,
            downloadUrl = "",
            fileName = "",
            sizeBytes = -1L,
            layers = emptyList(),
        )
    }

    private fun featuresAt(file: File, zoom: Int): List<MvtDecoder.Feature> {
        RandomAccessFile(file, "r").use { raf ->
            val bytes = ByteArray(PmTiles.HEADER_BYTES)
            raf.readFully(bytes)
            val header = PmTiles.readHeader(bytes)
            val bounds = LonLatBounds(header.minLon, header.minLat, header.maxLon, header.maxLat)
            val spans = PmTiles.collect(
                read = { offset, length -> readAt(raf, offset, length) },
                header = header,
                bounds = bounds,
                maxZoom = zoom,
            )
            val out = ArrayList<MvtDecoder.Feature>()
            for (span in spans) {
                var id = span.tileId
                val raw = readAt(raf, header.tileOffset + span.sourceOffset, span.length)
                val tile = PmTiles.decompress(raw, header.tileCompression)
                val features = MvtDecoder.decode(tile, "pois")
                repeat(span.runLength) {
                    if (PmTiles.tileIdToZoom(id) == zoom) out += features
                    id += 1
                }
            }
            return out
        }
    }

    private fun headerOf(file: File): com.example.arkmobile.map.PmHeader {
        RandomAccessFile(file, "r").use { raf ->
            val bytes = ByteArray(PmTiles.HEADER_BYTES)
            raf.readFully(bytes)
            return PmTiles.readHeader(bytes)
        }
    }

    private fun sourceBytes(file: File): Long {
        RandomAccessFile(file, "r").use { raf ->
            val bytes = ByteArray(PmTiles.HEADER_BYTES)
            raf.readFully(bytes)
            val header = PmTiles.readHeader(bytes)
            val raw = ByteArray(header.metadataLength.toInt())
            raf.seek(header.metadataOffset)
            raf.readFully(raw)
            val text = PmTiles.decompress(raw, header.internalCompression).toString(Charsets.UTF_8)
            val marker = "\"sourceBytes\":"
            val at = text.indexOf(marker)
            return text.substring(at + marker.length).takeWhile { it.isDigit() }.toLong()
        }
    }

    private fun readAt(raf: RandomAccessFile, offset: Long, length: Int): ByteArray {
        val bytes = ByteArray(length)
        raf.seek(offset)
        raf.readFully(bytes)
        return bytes
    }
}
