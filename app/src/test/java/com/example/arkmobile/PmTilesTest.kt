package com.example.arkmobile

import com.example.arkmobile.map.LonLatBounds
import com.example.arkmobile.map.PmEntry
import com.example.arkmobile.map.PmTiles
import com.example.arkmobile.map.ProtomapsTransfer
import com.example.arkmobile.map.TileSpan
import com.example.arkmobile.map.TileSquare
import com.example.arkmobile.map.WebMercator
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class PmTilesTest {
    @Test
    fun hilbertMatchesTheSpecVectors() {
        assertEquals(0L, PmTiles.zxyToTileId(0, 0, 0))
        assertEquals(1L, PmTiles.zxyToTileId(1, 0, 0))
        assertEquals(2L, PmTiles.zxyToTileId(1, 0, 1))
        assertEquals(3L, PmTiles.zxyToTileId(1, 1, 1))
        assertEquals(4L, PmTiles.zxyToTileId(1, 1, 0))
        assertEquals(5L, PmTiles.zxyToTileId(2, 0, 0))
        assertEquals(19_078_479L, PmTiles.zxyToTileId(12, 3423, 1763))
        assertEquals(Triple(12, 3423, 1763), PmTiles.tileIdToZxy(19_078_479L))
        for (zoom in 0..8) {
            val step = if (zoom < 4) 1 else 1 shl (zoom - 3)
            var x = 0
            while (x < (1 shl zoom)) {
                var y = 0
                while (y < (1 shl zoom)) {
                    val id = PmTiles.zxyToTileId(zoom, x, y)
                    assertEquals(Triple(zoom, x, y), PmTiles.tileIdToZxy(id))
                    y += step
                }
                x += step
            }
        }
    }

    @Test
    fun alignedHilbertSquaresMatchAFullScan() {
        for (zoom in 0..6) {
            for (span in listOf(1L, 4L, 16L, 64L)) {
                if (span > (1L shl (zoom * 2))) continue
                var local = 0L
                val limit = 1L shl (zoom * 2)
                while (local + span <= limit) {
                    val fast = PmTiles.alignedSquare(zoom, local, span)
                    val scanned = bruteSquare(zoom, local, span)
                    assertEquals(scanned, fast)
                    local += span
                }
            }
        }
    }

    @Test
    fun directoryRoundTripKeepsContiguousOffsets() {
        val entries = listOf(
            PmEntry(5L, 0L, 10, 1),
            PmEntry(6L, 10L, 5, 1),
            PmEntry(20L, 100L, 7, 0),
        )
        val decoded = PmTiles.decodeDirectory(PmTiles.encodeDirectory(entries))
        assertEquals(entries, decoded)
    }

    @Test
    fun extractKeepsOnlyTilesInsideTheBounds() {
        val maryland = LonLatBounds(-79.5, 37.9, -75.0, 39.7)
        val near = WebMercator.tileXY(-76.6, 39.0, 8)
        val far = WebMercator.tileXY(-122.4, 37.7, 8)
        val blobs = linkedMapOf(
            0L to "world".toByteArray(),
            10L to "northwest".toByteArray(),
            20L to "northeast".toByteArray(),
            30L to "near".toByteArray(),
            40L to "far".toByteArray(),
        )
        val spans = listOf(
            TileSpan(PmTiles.zxyToTileId(0, 0, 0), 1, 0L, blobs.getValue(0L).size),
            TileSpan(PmTiles.zxyToTileId(1, 0, 0), 1, 10L, blobs.getValue(10L).size),
            TileSpan(PmTiles.zxyToTileId(1, 1, 0), 1, 20L, blobs.getValue(20L).size),
            TileSpan(PmTiles.zxyToTileId(8, near.first, near.second), 1, 30L, blobs.getValue(30L).size),
            TileSpan(PmTiles.zxyToTileId(8, far.first, far.second), 1, 40L, blobs.getValue(40L).size),
        )
        val archive = archive(spans, blobs, maryland, entriesPerLeaf = 2)
        val header = PmTiles.readHeader(archive)
        assertEquals(PmTiles.TILE_MVT, header.tileType)
        assertTrue(header.leafLength > 0L)
        val selected = PmTiles.collect(
            read = { offset, length -> archive.copyOfRange(offset.toInt(), offset.toInt() + length) },
            header = header,
            bounds = maryland,
            maxZoom = 15,
        ).map { it.tileId }.toSet()
        assertTrue(selected.contains(PmTiles.zxyToTileId(0, 0, 0)))
        assertTrue(selected.contains(PmTiles.zxyToTileId(1, 0, 0)))
        assertTrue(selected.contains(PmTiles.zxyToTileId(8, near.first, near.second)))
        assertFalse(selected.contains(PmTiles.zxyToTileId(1, 1, 0)))
        assertFalse(selected.contains(PmTiles.zxyToTileId(8, far.first, far.second)))
        val nearId = PmTiles.zxyToTileId(8, near.first, near.second)
        val nearSpan = PmTiles.collect(
            read = { offset, length -> archive.copyOfRange(offset.toInt(), offset.toInt() + length) },
            header = header,
            bounds = maryland,
            maxZoom = 15,
        ).first { it.tileId == nearId }
        val tile = archive.copyOfRange(
            (header.tileOffset + nearSpan.sourceOffset).toInt(),
            (header.tileOffset + nearSpan.sourceOffset + nearSpan.length).toInt(),
        )
        assertArrayEquals(blobs.getValue(30L), tile)
    }

    @Test
    fun coalescedRangesFillSmallGapsOnly() {
        val merged = ProtomapsTransfer.coalesce(
            listOf(
                ProtomapsTransfer.ByteRange(0L, 10L),
                ProtomapsTransfer.ByteRange(20L, 5L),
                ProtomapsTransfer.ByteRange(1000L, 4L),
            ),
            gap = 20L,
        )
        assertEquals(2, merged.size)
        assertEquals(25L, merged[0].length)
        assertEquals(1000L, merged[1].start)
    }

    @Test
    fun resumeManifestRoundTrips() {
        val bounds = LonLatBounds(-75.0, 39.0, -74.0, 40.0)
        val ranges = listOf(ProtomapsTransfer.ByteRange(0L, 100L), ProtomapsTransfer.ByteRange(1000L, 50L))
        val json = ProtomapsTransfer.buildManifestJson(
            "https://build.protomaps.com/20261205.pmtiles", bounds, ranges, listOf(100L, 10L),
        )
        val parsed = ProtomapsTransfer.parseManifest(json)
        assertEquals("https://build.protomaps.com/20261205.pmtiles", parsed?.url)
        assertEquals(bounds, parsed?.bounds)
        assertEquals(ranges, parsed?.ranges)
        assertEquals(listOf(100L, 10L), parsed?.haves)
    }

    @Test
    fun resumedHavesRefineFromCacheLength() {
        val bounds = LonLatBounds(-75.0, 39.0, -74.0, 40.0)
        val url = "https://build.protomaps.com/20261205.pmtiles"
        val ranges = listOf(ProtomapsTransfer.ByteRange(0L, 100L), ProtomapsTransfer.ByteRange(1000L, 100L))
        val manifest = ProtomapsTransfer.ResumeManifest(url, bounds, ranges, listOf(100L, 10L))
        // Cache holds 10 bytes more than the manifest recorded for the partial range.
        assertEquals(listOf(100L, 20L), ProtomapsTransfer.resumedHaves(manifest, url, bounds, ranges, 120L))
        assertEquals(listOf(100L, 100L), ProtomapsTransfer.resumedHaves(manifest, url, bounds, ranges, 250L))
        // A new daily build or different bounds invalidate the cache.
        assertEquals(null, ProtomapsTransfer.resumedHaves(manifest, "https://build.protomaps.com/20261206.pmtiles", bounds, ranges, 250L))
        assertEquals(null, ProtomapsTransfer.resumedHaves(manifest, url, bounds.copy(west = -76.0), ranges, 250L))
        // Later data after a partial range cannot come from a sequential download.
        val corrupt = manifest.copy(haves = listOf(50L, 10L))
        assertEquals(null, ProtomapsTransfer.resumedHaves(corrupt, url, bounds, ranges, 250L))
    }

    @Test
    fun archiveNameUsesTheNewestDailyBuild() {
        val listing = """[{"key":"20230918.pmtiles"},{"key":"20261202.pmtiles"},{"key":"20261205.pmtiles"}]"""
        assertEquals("20261205.pmtiles", ProtomapsTransfer.latestArchiveName(listing))
    }

    @Test
    fun archiveNameRejectsTheEmptyBuildsPage() {
        val page = """<title>Builds | Protomaps Basemaps</title><div id="root"></div>"""
        try {
            ProtomapsTransfer.latestArchiveName(page)
            throw AssertionError("An empty builds page must not name an archive.")
        } catch (error: IllegalStateException) {
            assertEquals("Protomaps did not list a daily map build.", error.message)
        }
    }

    private fun archive(
        spans: List<TileSpan>,
        blobs: Map<Long, ByteArray>,
        bounds: LonLatBounds,
        entriesPerLeaf: Int,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        PmTiles.writeArchive(
            spans = spans,
            readTile = { offset, _ -> blobs.getValue(offset) },
            bounds = bounds,
            metadata = PmTiles.defaultMetadata(),
            tileCompression = PmTiles.COMPRESSION_NONE,
            output = out,
            entriesPerLeaf = entriesPerLeaf,
        )
        return out.toByteArray()
    }

    private fun bruteSquare(zoom: Int, local: Long, span: Long): TileSquare {
        var minX = Int.MAX_VALUE
        var minY = Int.MAX_VALUE
        var maxX = 0
        var maxY = 0
        var index = 0L
        while (index < span) {
            val (_, x, y) = PmTiles.tileIdToZxy(PmTiles.zoomBase(zoom) + local + index)
            minX = minOf(minX, x)
            minY = minOf(minY, y)
            maxX = maxOf(maxX, x)
            maxY = maxOf(maxY, y)
            index += 1
        }
        return TileSquare(minX, minY, maxX - minX + 1)
    }
}
