package com.example.arkmobile.map

import java.io.InputStream
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Mapzen skadi HGT tiles. A tile is named by its southwest corner.
 * [UNCOMPRESSED_BYTES] is the exact 3601 by 3601 big-endian int16 size.
 */
internal object Skadi {
    const val FULL_WIDTH = 3601
    const val UNCOMPRESSED_BYTES = 3601L * 3601L * 2L
    const val SAMPLE_STEP = 14
    private const val HILLSHADE_GAIN = 3.0
    private const val BASE = "https://elevation-tiles-prod.s3.amazonaws.com/skadi/"

    data class Cell(val lat: Int, val lon: Int) {
        val name: String
            get() = latPart(lat) + lonPart(lon)
        val folder: String
            get() = latPart(lat)
        val url: String
            get() = "$BASE$folder/$name.hgt.gz"
        val south: Double get() = lat.toDouble()
        val west: Double get() = lon.toDouble()
        val north: Double get() = lat + 1.0
        val east: Double get() = lon + 1.0
    }

    data class TileMeasure(val name: String, val bytes: Long?)

    data class Offer(
        val downloadBytes: Long?,
        val tileCount: Int,
        val skipped: List<String>,
    )

    fun cellsCovering(boxes: List<LonLatBounds>): List<Cell> {
        val found = LinkedHashSet<Cell>()
        for (box in boxes) {
            if (box.south > box.north || box.west > box.east) continue
            val lat0 = floor(box.south).toInt()
            val lat1 = ceil(box.north - 1e-9).toInt() - 1
            val lon0 = floor(box.west).toInt()
            val lon1 = ceil(box.east - 1e-9).toInt() - 1
            for (lat in lat0..lat1) {
                for (lon in lon0..lon1) found += Cell(lat, lon)
            }
        }
        return found.toList()
    }

    /**
     * The sum of Content-Lengths that will actually be downloaded.
     * Tiles with a missing length are listed in [Offer.skipped] and are not part of the sum.
     * Null means nothing has a verified size, so the download must not start.
     */
    fun offer(measures: List<TileMeasure>): Offer {
        val ready = measures.mapNotNull { measure -> measure.bytes?.let { measure.name to it } }
        val skipped = measures.filter { it.bytes == null }.map { it.name }
        if (ready.isEmpty()) return Offer(null, 0, skipped)
        return Offer(ready.sumOf { it.second }, ready.size, skipped)
    }

    fun remainingBytes(usableBytes: Long, downloadBytes: Long, temporaryExtraBytes: Long): Long {
        return usableBytes - downloadBytes - temporaryExtraBytes
    }

    fun etagIsMd5(etag: String?): Boolean {
        val bare = etag?.trim()?.trim('"') ?: return false
        if (bare.length != 32 || bare.contains('-')) return false
        return bare.all { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' }
    }

    fun isCompleteHgt(uncompressedBytes: Long): Boolean = uncompressedBytes == UNCOMPRESSED_BYTES

    fun describeOffer(
        offer: Offer,
        usableBytes: Long?,
        replacingBytes: Long,
        formatBytes: (Long) -> String,
    ): String {
        if (offer.downloadBytes == null) {
            return "Download size: unavailable. The download cannot start."
        }
        val download = offer.downloadBytes
        val temporary = replacingBytes.coerceAtLeast(0L)
        val installed = download
        val lines = ArrayList<String>()
        lines += "Download size: ${formatBytes(download)} for ${offer.tileCount} tile(s)."
        lines += "Installed size: ${formatBytes(installed)}. The phone keeps the gzip file."
        lines += if (temporary == 0L) {
            "Extra temporary space: none. A new tile is the file that gets installed."
        } else {
            "Extra temporary space: ${formatBytes(temporary)}. The current file stays until the replacement checks out."
        }
        if (usableBytes == null) {
            lines += "Free space: unavailable."
        } else {
            val remaining = remainingBytes(usableBytes, download, temporary)
            lines += "Available storage: ${formatBytes(usableBytes)}."
            lines += "Remaining after this download: ${formatBytes(remaining)}."
        }
        if (offer.skipped.isNotEmpty()) {
            lines += "Size unavailable, not downloaded: ${offer.skipped.joinToString(", ")}."
        }
        lines += "Source: Mapzen terrain tiles on AWS, mostly NASA SRTM. Northern tiles often have no file."
        lines += "Shared download: Elevation and Topography, Hillshade and Terrain Relief, and Slope and Steepness all use these tiles. They are not downloaded again for each switch."
        return lines.joinToString("\n")
    }

    data class Grid(
        val width: Int,
        val height: Int,
        val west: Double,
        val south: Double,
        val stepDegrees: Double,
        val heights: IntArray,
    ) {
        fun heightAt(x: Int, y: Int): Int = heights[y * width + x]
        fun void(x: Int, y: Int): Boolean = heightAt(x, y) <= VOID
    }

    fun sample(input: InputStream, fullWidth: Int, step: Int): IntArray {
        val stride = step.coerceAtLeast(1)
        val outWidth = (fullWidth + stride - 1) / stride
        val out = IntArray(outWidth * outWidth)
        val row = ByteArray(fullWidth * 2)
        var outRow = 0
        for (y in 0 until fullWidth) {
            readFully(input, row)
            if (y % stride != 0) continue
            var outCol = 0
            var x = 0
            while (x < fullWidth && outCol < outWidth) {
                val offset = x * 2
                val high = row[offset].toInt() and 0xFF
                val low = row[offset + 1].toInt() and 0xFF
                var value = (high shl 8) or low
                if (value >= 32768) value -= 65536
                out[outRow * outWidth + outCol] = if (value == -32768) VOID else value
                outCol += 1
                x += stride
            }
            outRow += 1
        }
        return out
    }

    fun gridForCell(cell: Cell, heights: IntArray, step: Int): Grid {
        val width = (FULL_WIDTH + step - 1) / step
        val degrees = if (width > 1) 1.0 / (width - 1) else 1.0
        return Grid(width, width, cell.west, cell.south, degrees, heights)
    }

    /**
     * Hypsometric tint on absolute height. Fixed breaks keep local relief
     * visible on coastal plains where one 1-degree tile can span hundreds
     * of metres and a tile-relative stretch would flatten the view.
     */
    fun elevationArgb(grid: Grid): IntArray = colorize(grid) { height, _, _ ->
        val (r, g, b) = elevationRgb(height.toDouble())
        argb(225, r, g, b)
    }

    private data class RampStop(val height: Double, val red: Int, val green: Int, val blue: Int)

    private fun elevationRgb(height: Double): Triple<Int, Int, Int> {
        val first = ELEVATION_RAMP.first()
        if (height <= first.height) return Triple(first.red, first.green, first.blue)
        val last = ELEVATION_RAMP.last()
        if (height >= last.height) return Triple(last.red, last.green, last.blue)
        for (index in 1 until ELEVATION_RAMP.size) {
            val low = ELEVATION_RAMP[index - 1]
            val high = ELEVATION_RAMP[index]
            if (height > high.height) continue
            val t = ((height - low.height) / (high.height - low.height)).coerceIn(0.0, 1.0)
            return Triple(
                (low.red + (high.red - low.red) * t).roundToInt(),
                (low.green + (high.green - low.green) * t).roundToInt(),
                (low.blue + (high.blue - low.blue) * t).roundToInt(),
            )
        }
        return Triple(last.red, last.green, last.blue)
    }

    private val ELEVATION_RAMP = listOf(
        RampStop(0.0, 31, 111, 120),
        RampStop(5.0, 47, 138, 122),
        RampStop(15.0, 88, 163, 95),
        RampStop(30.0, 157, 182, 92),
        RampStop(60.0, 208, 180, 95),
        RampStop(100.0, 201, 138, 85),
        RampStop(200.0, 168, 100, 79),
        RampStop(400.0, 191, 165, 142),
        RampStop(800.0, 221, 210, 194),
        RampStop(1500.0, 244, 239, 230),
    )

    fun hillshadeArgb(grid: Grid): IntArray {
        val zenith = Math.toRadians(45.0)
        val azimuth = Math.toRadians(315.0)
        val flat = cos(zenith)
        return shade(grid) { dzdx, dzdy ->
            val slope = atan(sqrt(dzdx * dzdx + dzdy * dzdy))
            val aspect = atan2(dzdx, dzdy)
            val value = cos(zenith) * cos(slope) + sin(zenith) * sin(slope) * cos(azimuth - aspect)
            // Lowlands give only a few degrees of variation; stretch around
            // the flat-ground value so gentle relief still reads as shading.
            val stretched = (flat + (value - flat) * HILLSHADE_GAIN).coerceIn(0.0, 1.0)
            val shade = (stretched * 255).roundToInt()
            argb(170, shade, shade, shade)
        }
    }

    fun slopeArgb(grid: Grid): IntArray = shade(grid) { dzdx, dzdy ->
        val degrees = Math.toDegrees(atan(sqrt(dzdx * dzdx + dzdy * dzdy)))
        when {
            degrees < 0.5 -> argb(215, 44, 132, 126)
            degrees < 1.5 -> argb(215, 70, 150, 86)
            degrees < 3.0 -> argb(215, 158, 176, 72)
            degrees < 6.0 -> argb(215, 214, 158, 56)
            degrees < 12.0 -> argb(215, 208, 98, 52)
            else -> argb(215, 188, 48, 54)
        }
    }

    fun aspectArgb(grid: Grid): IntArray = shade(grid) { dzdx, dzdy ->
        val degrees = (Math.toDegrees(atan2(dzdx, dzdy)) + 360.0) % 360.0
        val rgb = hsv(degrees.toFloat(), 0.65f, 0.85f)
        argb(160, rgb shr 16 and 0xFF, rgb shr 8 and 0xFF, rgb and 0xFF)
    }

    fun contours(grid: Grid, intervalMeters: Int): List<List<LonLat>> {
        val interval = intervalMeters.coerceAtLeast(1)
        val lines = ArrayList<List<LonLat>>()
        var min = Int.MAX_VALUE
        var max = Int.MIN_VALUE
        for (height in grid.heights) {
            if (height == VOID) continue
            if (height < min) min = height
            if (height > max) max = height
        }
        if (min == Int.MAX_VALUE) return emptyList()
        var level = (min / interval) * interval
        if (level < min) level += interval
        while (level < max && lines.size < 4000) {
            for (y in 0 until grid.height - 1) {
                for (x in 0 until grid.width - 1) {
                    val corners = intArrayOf(
                        grid.heightAt(x, y),
                        grid.heightAt(x + 1, y),
                        grid.heightAt(x + 1, y + 1),
                        grid.heightAt(x, y + 1),
                    )
                    if (corners.any { it == VOID }) continue
                    val segment = march(grid, x, y, corners, level)
                    if (segment != null) lines += segment
                }
            }
            level += interval
        }
        return lines
    }

    private fun march(grid: Grid, x: Int, y: Int, corners: IntArray, level: Int): List<LonLat>? {
        val above = corners.map { if (it >= level) 1 else 0 }
        val mask = above[0] or (above[1] shl 1) or (above[2] shl 2) or (above[3] shl 3)
        if (mask == 0 || mask == 15) return null
        fun edge(a: Int, b: Int, ax: Double, ay: Double, bx: Double, by: Double): LonLat {
            val span = (corners[b] - corners[a]).toDouble()
            val t = if (span == 0.0) 0.5 else ((level - corners[a]) / span).coerceIn(0.0, 1.0)
            val px = ax + (bx - ax) * t
            val py = ay + (by - ay) * t
            val lon = grid.west + px * grid.stepDegrees
            val lat = grid.north() - py * grid.stepDegrees
            return LonLat(lon, lat)
        }
        val north = edge(0, 1, x.toDouble(), y.toDouble(), (x + 1).toDouble(), y.toDouble())
        val east = edge(1, 2, (x + 1).toDouble(), y.toDouble(), (x + 1).toDouble(), (y + 1).toDouble())
        val south = edge(3, 2, x.toDouble(), (y + 1).toDouble(), (x + 1).toDouble(), (y + 1).toDouble())
        val west = edge(0, 3, x.toDouble(), y.toDouble(), x.toDouble(), (y + 1).toDouble())
        val pair = when (mask) {
            1, 14 -> west to north
            2, 13 -> north to east
            4, 11 -> east to south
            8, 7 -> south to west
            3, 12 -> west to east
            6, 9 -> north to south
            5 -> west to north
            10 -> north to east
            else -> return null
        }
        return listOf(pair.first, pair.second)
    }

    private fun Grid.north(): Double = south + (height - 1) * stepDegrees

    private fun colorize(grid: Grid, paint: (height: Int, min: Int, span: Double) -> Int): IntArray {
        var min = Int.MAX_VALUE
        var max = Int.MIN_VALUE
        for (height in grid.heights) {
            if (height == VOID) continue
            if (height < min) min = height
            if (height > max) max = height
        }
        val span = (max - min).coerceAtLeast(1).toDouble()
        val pixels = IntArray(grid.heights.size)
        for (index in grid.heights.indices) {
            val height = grid.heights[index]
            pixels[index] = if (height == VOID || min == Int.MAX_VALUE) 0 else paint(height, min, span)
        }
        return pixels
    }

    private fun shade(grid: Grid, paint: (dzdx: Double, dzdy: Double) -> Int): IntArray {
        val pixels = IntArray(grid.heights.size)
        if (grid.width < 2 || grid.height < 2) return pixels
        val cell = (grid.stepDegrees * 111_320.0).coerceAtLeast(1.0)
        for (y in 0 until grid.height) {
            for (x in 0 until grid.width) {
                val index = y * grid.width + x
                if (grid.void(x, y)) {
                    pixels[index] = 0
                    continue
                }
                // Clamp at the tile edge so neighboring tiles meet without a
                // transparent border between their rasters.
                val xl = (x - 1).coerceAtLeast(0)
                val xr = (x + 1).coerceAtMost(grid.width - 1)
                val yt = (y - 1).coerceAtLeast(0)
                val yb = (y + 1).coerceAtMost(grid.height - 1)
                val west = grid.heightAt(xl, y)
                val east = grid.heightAt(xr, y)
                val north = grid.heightAt(x, yt)
                val south = grid.heightAt(x, yb)
                if (west == VOID || east == VOID || north == VOID || south == VOID) {
                    pixels[index] = 0
                    continue
                }
                val dzdx = (east - west) / ((xr - xl) * cell)
                val dzdy = (north - south) / ((yb - yt) * cell)
                pixels[index] = paint(dzdx, dzdy)
            }
        }
        return pixels
    }

    private fun hsv(hue: Float, saturation: Float, value: Float): Int {
        val h = ((hue % 360f) + 360f) % 360f
        val c = value * saturation
        val sector = (h / 60f) % 2f
        val x = c * (1f - kotlin.math.abs(sector - 1f))
        val m = value - c
        val (r, g, b) = when {
            h < 60f -> Triple(c, x, 0f)
            h < 120f -> Triple(x, c, 0f)
            h < 180f -> Triple(0f, c, x)
            h < 240f -> Triple(0f, x, c)
            h < 300f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        return ((r + m) * 255).roundToInt().coerceIn(0, 255) shl 16 or
            ((g + m) * 255).roundToInt().coerceIn(0, 255) shl 8 or
            ((b + m) * 255).roundToInt().coerceIn(0, 255)
    }

    private fun argb(a: Int, r: Int, g: Int, b: Int): Int = (a shl 24) or (r shl 16) or (g shl 8) or b

    private fun latPart(lat: Int): String = if (lat >= 0) "N%02d".format(lat) else "S%02d".format(-lat)

    private fun lonPart(lon: Int): String = if (lon >= 0) "E%03d".format(lon) else "W%03d".format(-lon)

    private fun readFully(input: InputStream, buffer: ByteArray) {
        var offset = 0
        while (offset < buffer.size) {
            val read = input.read(buffer, offset, buffer.size - offset)
            if (read < 0) error("The height file ended early.")
            offset += read
        }
    }

    private const val VOID = Int.MIN_VALUE
}
