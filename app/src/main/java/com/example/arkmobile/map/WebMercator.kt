package com.example.arkmobile.map

import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.sinh
import kotlin.math.tan

/** One Web Mercator tile address. Y is the XYZ row, north to south. */
data class TileAddress(val zoom: Int, val x: Int, val y: Int)

/**
 * The slippy-map grid used by MBTiles. Latitude and longitude stay WGS84.
 * Tile X and Y are only the index of a tile on that grid.
 */
object WebMercator {

    const val MAX_LATITUDE = 85.05112878

    fun tileCount(zoom: Int): Int = 1 shl zoom.coerceIn(0, 30)

    fun tileXY(longitude: Double, latitude: Double, zoom: Int): Pair<Int, Int> {
        val z = zoom.coerceIn(0, 22)
        val n = tileCount(z)
        var x = floor((longitude + 180.0) / 360.0 * n).toInt()
        if (x >= n) x = n - 1
        if (x < 0) x = 0
        val clamped = latitude.coerceIn(-MAX_LATITUDE, MAX_LATITUDE)
        val latRad = clamped * PI / 180.0
        val yFloat = (1.0 - ln(tan(latRad) + 1.0 / kotlin.math.cos(latRad)) / PI) / 2.0 * n
        var y = floor(yFloat).toInt()
        if (y >= n) y = n - 1
        if (y < 0) y = 0
        return x to y
    }

    /** MBTiles stores the row flipped from the XYZ row. */
    fun xyzRowToTms(row: Int, zoom: Int): Int {
        val span = tileCount(zoom)
        return (span - 1 - row).coerceIn(0, span - 1)
    }

    fun tileBounds(x: Int, y: Int, zoom: Int): BoundingBoxData {
        val n = tileCount(zoom).toDouble()
        val west = x / n * 360.0 - 180.0
        val east = (x + 1) / n * 360.0 - 180.0
        return BoundingBoxData(
            minLatitude = latitudeAt(y + 1, n),
            maxLatitude = latitudeAt(y, n),
            minLongitude = west,
            maxLongitude = east,
        )
    }

    /** Tile addresses that intersect [bounds], in row-major order, capped by [limit]. */
    fun tilesCovering(bounds: BoundingBoxData, zoom: Int, limit: Int = 256): List<TileAddress> {
        if (limit <= 0) return emptyList()
        val z = zoom.coerceIn(0, 22)
        val (x0, yNorth) = tileXY(bounds.minLongitude, bounds.maxLatitude, z)
        val (x1, ySouth) = tileXY(bounds.maxLongitude, bounds.minLatitude, z)
        val tiles = ArrayList<TileAddress>()
        for (y in yNorth..ySouth) {
            for (x in x0..x1) {
                tiles += TileAddress(z, x, y)
                if (tiles.size >= limit) return tiles
            }
        }
        return tiles
    }

    private fun latitudeAt(row: Int, tileCount: Double): Double {
        val mercatorY = row / tileCount
        val latRad = atan(sinh(PI * (1.0 - 2.0 * mercatorY)))
        return latRad * 180.0 / PI
    }
}
