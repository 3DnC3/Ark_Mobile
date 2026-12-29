package com.example.arkmobile

import com.example.arkmobile.map.ElevationFiles
import com.example.arkmobile.map.ElevationTileRecord
import com.example.arkmobile.map.MapDataCatalog
import com.example.arkmobile.map.Skadi
import com.example.arkmobile.map.TerrainOverlay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import kotlin.math.abs
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.zip.GZIPOutputStream

class TerrainOverlayTest {

    @Test
    fun prepareBuildsVisibleRastersForEveryDemMode() {
        val directory = Files.createTempDirectory("ark-terrain").toFile()
        try {
            val name = "N38W077"
            val file = ElevationFiles.fileFor(directory, name)
            writeTestHeightTile(file, HGT_WIDTH)
            ElevationFiles.writeRecords(
                directory,
                listOf(ElevationTileRecord(name, file.length(), "", "2026-01-01", "https://example.invalid/$name")),
            )

            val elevationOnly = TerrainOverlay.prepare(directory, setOf(MapDataCatalog.ELEVATION_ID))
            assertEquals(1, elevationOnly.rasters.size)
            assertVisibleRaster(elevationOnly.rasters.single(), "ark-dem-elevation-$name")

            val all = TerrainOverlay.prepare(
                directory,
                setOf(MapDataCatalog.ELEVATION_ID, "hillshade", "slope"),
            )
            assertEquals(
                setOf("ark-dem-elevation-$name", "ark-dem-hillshade-$name", "ark-dem-slope-$name"),
                all.rasters.map { it.id }.toSet(),
            )
            for (raster in all.rasters) {
                assertVisibleRaster(raster, raster.id)
                assertEquals(-77.0, raster.west, 0.0)
                assertEquals(38.0, raster.south, 0.0)
                assertEquals(-76.0, raster.east, 0.0)
                assertEquals(39.0, raster.north, 0.0)
            }
            assertTrue(all.contours.isEmpty())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun prepareDoesNothingWhenNoModeIsEnabledOrNoTileIsInstalled() {
        val directory = Files.createTempDirectory("ark-terrain-empty").toFile()
        try {
            assertTrue(TerrainOverlay.prepare(directory, setOf(MapDataCatalog.ELEVATION_ID)).rasters.isEmpty())
            assertTrue(TerrainOverlay.prepare(directory, emptySet()).rasters.isEmpty())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun elevationAndSlopeRastersUseVisibleColorRamps() {
        val low = Skadi.Grid(5, 5, 0.0, 0.0, 0.01, IntArray(25) { 5 })
        val high = Skadi.Grid(5, 5, 0.0, 0.0, 0.01, IntArray(25) { 80 })
        val lowColor = Skadi.elevationArgb(low).first()
        val highColor = Skadi.elevationArgb(high).first()
        assertTrue(channelDiff(lowColor, highColor) > 40)

        val flatSlope = Skadi.slopeArgb(low).first()
        val ramp = IntArray(25) { index -> 100 + (index % 5) * (index % 5) * 20 }
        val tilted = Skadi.slopeArgb(Skadi.Grid(5, 5, 0.0, 0.0, 0.01, ramp)).filter { it != 0 }
        assertTrue(tilted.distinct().size > 1)
        assertTrue(channelDiff(flatSlope, tilted.first()) > 20)
    }

    private fun channelDiff(a: Int, b: Int): Int = maxOf(
        abs((a shr 16 and 0xFF) - (b shr 16 and 0xFF)),
        abs((a shr 8 and 0xFF) - (b shr 8 and 0xFF)),
        abs((a and 0xFF) - (b and 0xFF)),
    )

    private fun assertVisibleRaster(raster: TerrainOverlay.Raster, expectedId: String) {
        assertEquals(expectedId, raster.id)
        assertEquals(GRID_WIDTH, raster.width)
        assertEquals(GRID_WIDTH, raster.height)
        assertEquals(GRID_WIDTH * GRID_WIDTH, raster.pixels.size)
        assertTrue(raster.opacity in 0f..1f)
        assertTrue(raster.pixels.any { (it ushr 24) != 0 })
    }

    private fun writeTestHeightTile(file: File, fullWidth: Int) {
        val row = ByteArray(fullWidth * 2)
        GZIPOutputStream(file.outputStream().buffered()).use { output ->
            for (y in 0 until fullWidth) {
                for (x in 0 until fullWidth) {
                    val dx = (x % 400) - 200
                    val dy = (y % 300) - 150
                    val height = 800 + (dx * dx) / 40 + (dy * dy) / 25
                    row[x * 2] = (height ushr 8).toByte()
                    row[x * 2 + 1] = (height and 0xFF).toByte()
                }
                output.write(row)
            }
        }
    }

    private companion object {
        const val HGT_WIDTH = 3601
        const val GRID_WIDTH = 258
    }
}
