package com.example.arkmobile

import com.example.arkmobile.map.BoundingBoxData
import com.example.arkmobile.map.MbTilesCatalog
import com.example.arkmobile.map.PmTiles
import com.example.arkmobile.map.WebMercator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream

class WebMercatorTest {

    @Test
    fun originTileIsTheNorthwestOfTheWorld() {
        assertEquals(0 to 0, WebMercator.tileXY(0.0, 0.0, 0))
        val world = WebMercator.tileBounds(0, 0, 0)
        assertEquals(-180.0, world.minLongitude, 0.0001)
        assertEquals(180.0, world.maxLongitude, 0.0001)
        assertTrue(world.minLatitude < -80.0)
        assertTrue(world.maxLatitude > 80.0)
        assertTrue(world.contains(0.0, 0.0))
    }

    @Test
    fun aPointRoundTripsIntoItsTile() {
        val latitude = 38.9784
        val longitude = -76.4922
        val zoom = 12
        val (x, y) = WebMercator.tileXY(longitude, latitude, zoom)
        val bounds = WebMercator.tileBounds(x, y, zoom)
        assertTrue(bounds.contains(latitude, longitude))
        assertEquals(x to y, WebMercator.tileXY(bounds.center.longitude, bounds.center.latitude, zoom))
        assertEquals(WebMercator.xyzRowToTms(y, zoom), MbTilesCatalog.xyzRowToTms(y, zoom))
    }

    @Test
    fun coveringStopsAtTheLimit() {
        val state = BoundingBoxData(37.9, 39.7, -79.5, -75.0)
        val tiles = WebMercator.tilesCovering(state, zoom = 8, limit = 4)
        assertEquals(4, tiles.size)
        assertTrue(tiles.all { it.zoom == 8 })
        assertTrue(WebMercator.tilesCovering(state, zoom = 0, limit = 10).size == 1)
    }

    @Test
    fun vectorMetadataListsLayerIds() {
        val layers = MbTilesCatalog.vectorLayerNames(
            mapOf(
                "json" to """{"vector_layers":[{"id":"water"},{"id":"roads"},{"id":" "}]}""",
            ),
        )
        assertEquals(listOf("water", "roads"), layers)
        assertTrue(MbTilesCatalog.vectorLayerNames(mapOf("json" to "not-json")).isEmpty())
    }

    @Test
    fun gzipVectorTilesInflateAndPlainBytesStay() {
        val raw = "roads".toByteArray()
        val gzip = ByteArrayOutputStream().also { output ->
            GZIPOutputStream(output).use { it.write(raw) }
        }.toByteArray()
        assertTrue(gzip[0] == 0x1f.toByte())
        assertEquals("roads", String(PmTiles.decompress(gzip, PmTiles.COMPRESSION_GZIP)))
        assertEquals("roads", String(PmTiles.decompress(raw, PmTiles.COMPRESSION_NONE)))
    }
}
