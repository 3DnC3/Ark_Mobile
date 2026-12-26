package com.example.arkmobile.map

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.round
import kotlin.math.sinh
import kotlin.math.tan

/**
 * PMTiles v3 header, Hilbert tile ids, directory codec, and a bbox extract writer.
 * Directory bytes follow spec section 4.2: entry count, then delta tile ids,
 * run lengths, lengths, and offsets. A stored offset of 0 means the blob
 * continues the previous entry. Any other stored offset is the real offset plus one.
 */
internal data class LonLatBounds(
    val west: Double,
    val south: Double,
    val east: Double,
    val north: Double,
)

internal data class PmHeader(
    val rootOffset: Long,
    val rootLength: Long,
    val metadataOffset: Long,
    val metadataLength: Long,
    val leafOffset: Long,
    val leafLength: Long,
    val tileOffset: Long,
    val tileLength: Long,
    val addressedTiles: Long,
    val tileEntries: Long,
    val tileContents: Long,
    val clustered: Boolean,
    val internalCompression: Int,
    val tileCompression: Int,
    val tileType: Int,
    val minZoom: Int,
    val maxZoom: Int,
    val minLon: Double,
    val minLat: Double,
    val maxLon: Double,
    val maxLat: Double,
    val centerZoom: Int,
    val centerLon: Double,
    val centerLat: Double,
)

internal data class TileSpan(
    val tileId: Long,
    val runLength: Int,
    val sourceOffset: Long,
    val length: Int,
)

internal data class PmEntry(
    val tileId: Long,
    val offset: Long,
    val length: Int,
    val runLength: Int,
)

/** One already-compressed tile blob, addressed by its Hilbert tile id. */
internal data class EncodedTile(
    val tileId: Long,
    val bytes: ByteArray,
)

internal object PmTiles {
    const val HEADER_BYTES = 127
    const val MAX_ROOT_BYTES = 16_384
    const val COMPRESSION_NONE = 1
    const val COMPRESSION_GZIP = 2
    const val TILE_MVT = 1
    private const val LEAF_TARGET = 8_000

    fun zoomBase(zoom: Int): Long {
        if (zoom <= 0) return 0L
        return ((1L shl (zoom * 2)) - 1L) / 3L
    }

    fun zxyToTileId(zoom: Int, x: Int, y: Int): Long {
        var acc = ((1L shl zoom) * (1L shl zoom) - 1L) / 3L
        var shift = zoom - 1
        var tx = x.toLong()
        var ty = y.toLong()
        var bit = if (shift >= 0) 1L shl shift else 0L
        while (bit > 0L) {
            val rx = tx and bit
            val ry = ty and bit
            acc += ((3L * rx) xor ry) * bit
            val turned = rotate(bit, tx, ty, rx, ry)
            tx = turned.first
            ty = turned.second
            shift -= 1
            bit = bit ushr 1
        }
        return acc
    }

    fun tileIdToZxy(tileId: Long): Triple<Int, Int, Int> {
        val zoom = tileIdToZoom(tileId)
        val acc = ((1L shl zoom) * (1L shl zoom) - 1L) / 3L
        var t = tileId - acc
        var x = 0L
        var y = 0L
        val limit = 1L shl zoom
        var bit = 1L
        while (bit < limit) {
            val rx = bit and (t / 2L)
            val ry = bit and (t xor rx)
            val turned = rotate(bit, x, y, rx, ry)
            x = turned.first
            y = turned.second
            t /= 2L
            x += rx
            y += ry
            bit = bit shl 1
        }
        return Triple(zoom, x.toInt(), y.toInt())
    }

    fun tileIdToZoom(tileId: Long): Int {
        val coded = 3L * tileId + 1L
        val log = 63 - coded.countLeadingZeroBits()
        return log shr 1
    }

    fun readHeader(bytes: ByteArray): PmHeader {
        if (bytes.size < HEADER_BYTES) error("PMTiles header is short.")
        val magic = bytes.copyOfRange(0, 7).toString(Charsets.US_ASCII)
        if (magic != "PMTiles" || bytes[7].toInt() != 3) error("This file is not a PMTiles v3 archive.")
        val buffer = ByteBuffer.wrap(bytes, 0, HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        buffer.position(8)
        return PmHeader(
            rootOffset = buffer.long,
            rootLength = buffer.long,
            metadataOffset = buffer.long,
            metadataLength = buffer.long,
            leafOffset = buffer.long,
            leafLength = buffer.long,
            tileOffset = buffer.long,
            tileLength = buffer.long,
            addressedTiles = buffer.long,
            tileEntries = buffer.long,
            tileContents = buffer.long,
            clustered = buffer.get().toInt() == 1,
            internalCompression = buffer.get().toInt() and 0xFF,
            tileCompression = buffer.get().toInt() and 0xFF,
            tileType = buffer.get().toInt() and 0xFF,
            minZoom = buffer.get().toInt() and 0xFF,
            maxZoom = buffer.get().toInt() and 0xFF,
            minLon = buffer.int / 10_000_000.0,
            minLat = buffer.int / 10_000_000.0,
            maxLon = buffer.int / 10_000_000.0,
            maxLat = buffer.int / 10_000_000.0,
            centerZoom = buffer.get().toInt() and 0xFF,
            centerLon = buffer.int / 10_000_000.0,
            centerLat = buffer.int / 10_000_000.0,
        )
    }

    fun encodeDirectory(entries: List<PmEntry>): ByteArray {
        val out = ByteArrayOutputStream()
        writeVarint(out, entries.size.toLong())
        var lastId = 0L
        for (entry in entries) {
            writeVarint(out, entry.tileId - lastId)
            lastId = entry.tileId
        }
        for (entry in entries) writeVarint(out, entry.runLength.toLong())
        for (entry in entries) writeVarint(out, entry.length.toLong())
        var next = 0L
        for ((index, entry) in entries.withIndex()) {
            if (index > 0 && entry.offset == next) writeVarint(out, 0L)
            else writeVarint(out, entry.offset + 1L)
            next = entry.offset + entry.length
        }
        return out.toByteArray()
    }

    fun decodeDirectory(bytes: ByteArray): List<PmEntry> {
        val cursor = Cursor(bytes)
        val count = cursor.readVarint().toInt()
        val entries = ArrayList<PmEntry>(count)
        var lastId = 0L
        repeat(count) {
            lastId += cursor.readVarint()
            entries += PmEntry(lastId, 0L, 0, 0)
        }
        for (index in entries.indices) {
            entries[index] = entries[index].copy(runLength = cursor.readVarint().toInt())
        }
        for (index in entries.indices) {
            entries[index] = entries[index].copy(length = cursor.readVarint().toInt())
        }
        for (index in entries.indices) {
            val value = cursor.readVarint()
            val offset = if (value == 0L && index > 0) {
                val previous = entries[index - 1]
                previous.offset + previous.length
            } else {
                value - 1L
            }
            entries[index] = entries[index].copy(offset = offset)
        }
        return entries
    }

    fun gzip(bytes: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(bytes) }
        return out.toByteArray()
    }

    fun gunzip(bytes: ByteArray): ByteArray {
        return GZIPInputStream(ByteArrayInputStream(bytes)).use { it.readBytes() }
    }

    fun decompress(bytes: ByteArray, compression: Int): ByteArray {
        return when (compression) {
            COMPRESSION_NONE -> bytes
            COMPRESSION_GZIP -> gunzip(bytes)
            else -> error("This Protomaps archive uses a compression Ark cannot read.")
        }
    }

    fun collect(
        read: (offset: Long, length: Int) -> ByteArray,
        header: PmHeader,
        bounds: LonLatBounds,
        maxZoom: Int,
        cancelled: () -> Boolean = { false },
    ): List<TileSpan> {
        val found = ArrayList<TileSpan>()
        val stack = ArrayDeque<Pair<Long, Int>>()
        stack.add(header.rootOffset to header.rootLength.toInt())
        var depthGuard = 0
        while (stack.isNotEmpty()) {
            if (cancelled()) error("The map download was stopped.")
            if (depthGuard++ > 100_000) error("The Protomaps directory was too deep.")
            val (offset, length) = stack.removeAt(0)
            if (length <= 0 || length > 32 * 1024 * 1024) error("A Protomaps directory was an unexpected size.")
            val entries = decodeDirectory(decompress(read(offset, length), header.internalCompression))
            val limit = zoomBase(maxZoom + 1)
            for ((index, entry) in entries.withIndex()) {
                val endId = if (index + 1 < entries.size) entries[index + 1].tileId else limit
                if (entry.runLength == 0) {
                    if (entry.tileId < limit && rangeHits(entry.tileId, endId, maxZoom, bounds)) {
                        stack.add(header.leafOffset + entry.offset to entry.length)
                    }
                } else if (entry.tileId < limit && entry.length > 0 && entry.runLength > 0) {
                    clipRun(entry.tileId, entry.runLength, entry.offset, entry.length, maxZoom, bounds, found)
                }
            }
        }
        return mergeSpans(found)
    }

    fun writeArchive(
        spans: List<TileSpan>,
        readTile: (sourceOffset: Long, length: Int) -> ByteArray,
        bounds: LonLatBounds,
        metadata: ByteArray,
        tileCompression: Int,
        output: OutputStream,
        entriesPerLeaf: Int = LEAF_TARGET,
    ) {
        val merged = mergeSpans(spans)
        if (merged.isEmpty()) error("No map tiles were found for this area.")
        val placement = LinkedHashMap<Long, Long>()
        val lengths = HashMap<Long, Int>()
        var cursor = 0L
        for (span in merged) {
            if (span.sourceOffset !in placement) {
                placement[span.sourceOffset] = cursor
                lengths[span.sourceOffset] = span.length
                cursor += span.length
            }
        }
        val entries = merged.map { span ->
            PmEntry(
                tileId = span.tileId,
                offset = placement.getValue(span.sourceOffset),
                length = span.length,
                runLength = span.runLength,
            )
        }
        var perLeaf = entriesPerLeaf.coerceAtLeast(1)
        var directories = buildDirectories(entries, perLeaf)
        while (directories.root.size > MAX_ROOT_BYTES - HEADER_BYTES && perLeaf < entries.size) {
            perLeaf = (perLeaf * 2).coerceAtMost(entries.size)
            directories = buildDirectories(entries, perLeaf)
        }
        if (127 + directories.root.size > MAX_ROOT_BYTES) error("The map index does not fit in a PMTiles header.")
        val meta = gzip(metadata)
        val rootOffset = HEADER_BYTES.toLong()
        val metadataOffset = rootOffset + directories.root.size
        val leafOffset = metadataOffset + meta.size
        val tileOffset = leafOffset + directories.leaves.size
        val zooms = entries.map { tileIdToZoom(it.tileId) }
        val header = headerBytes(
            PmHeader(
                rootOffset = rootOffset,
                rootLength = directories.root.size.toLong(),
                metadataOffset = metadataOffset,
                metadataLength = meta.size.toLong(),
                leafOffset = leafOffset,
                leafLength = directories.leaves.size.toLong(),
                tileOffset = tileOffset,
                tileLength = cursor,
                addressedTiles = entries.sumOf { it.runLength.toLong() },
                tileEntries = entries.size.toLong(),
                tileContents = placement.size.toLong(),
                clustered = true,
                internalCompression = COMPRESSION_GZIP,
                tileCompression = tileCompression,
                tileType = TILE_MVT,
                minZoom = zooms.minOrNull() ?: 0,
                maxZoom = zooms.maxOrNull() ?: 0,
                minLon = bounds.west,
                minLat = bounds.south,
                maxLon = bounds.east,
                maxLat = bounds.north,
                centerZoom = 6.coerceIn(zooms.minOrNull() ?: 0, zooms.maxOrNull() ?: 6),
                centerLon = (bounds.west + bounds.east) / 2.0,
                centerLat = (bounds.south + bounds.north) / 2.0,
            ),
        )
        output.write(header)
        output.write(directories.root)
        output.write(meta)
        output.write(directories.leaves)
        for ((sourceOffset, _) in placement.entries.sortedBy { it.value }) {
            output.write(readTile(sourceOffset, lengths.getValue(sourceOffset)))
        }
    }

    /**
     * Writes a PMTiles archive from tiles this app encoded.
     * An empty list still writes a header so a finished scan is not repeated.
     */
    fun writeGenerated(
        tiles: List<EncodedTile>,
        bounds: LonLatBounds,
        metadata: ByteArray,
        output: OutputStream,
        minZoom: Int,
        maxZoom: Int,
    ) {
        if (tiles.isEmpty()) {
            writeEmpty(bounds, metadata, output, minZoom, maxZoom)
            return
        }
        val sorted = tiles.sortedBy { it.tileId }
        val blob = ByteArrayOutputStream()
        val spans = ArrayList<TileSpan>(sorted.size)
        for (tile in sorted) {
            val offset = blob.size().toLong()
            blob.write(tile.bytes)
            spans += TileSpan(tile.tileId, 1, offset, tile.bytes.size)
        }
        val all = blob.toByteArray()
        writeArchive(
            spans = spans,
            readTile = { offset, length -> all.copyOfRange(offset.toInt(), offset.toInt() + length) },
            bounds = bounds,
            metadata = metadata,
            tileCompression = COMPRESSION_GZIP,
            output = output,
        )
    }

    private fun writeEmpty(
        bounds: LonLatBounds,
        metadata: ByteArray,
        output: OutputStream,
        minZoom: Int,
        maxZoom: Int,
    ) {
        val root = gzip(encodeDirectory(emptyList()))
        val meta = gzip(metadata)
        val rootOffset = HEADER_BYTES.toLong()
        val metadataOffset = rootOffset + root.size
        val leafOffset = metadataOffset + meta.size
        output.write(
            headerBytes(
                PmHeader(
                    rootOffset = rootOffset,
                    rootLength = root.size.toLong(),
                    metadataOffset = metadataOffset,
                    metadataLength = meta.size.toLong(),
                    leafOffset = leafOffset,
                    leafLength = 0L,
                    tileOffset = leafOffset,
                    tileLength = 0L,
                    addressedTiles = 0L,
                    tileEntries = 0L,
                    tileContents = 0L,
                    clustered = true,
                    internalCompression = COMPRESSION_GZIP,
                    tileCompression = COMPRESSION_GZIP,
                    tileType = TILE_MVT,
                    minZoom = minZoom,
                    maxZoom = maxZoom,
                    minLon = bounds.west,
                    minLat = bounds.south,
                    maxLon = bounds.east,
                    maxLat = bounds.north,
                    centerZoom = 6.coerceIn(minZoom, maxZoom),
                    centerLon = (bounds.west + bounds.east) / 2.0,
                    centerLat = (bounds.south + bounds.north) / 2.0,
                ),
            ),
        )
        output.write(root)
        output.write(meta)
    }

    fun defaultMetadata(): ByteArray {
        return """
            {"name":"Protomaps","attribution":"© OpenStreetMap","vector_layers":[{"id":"earth"},{"id":"landcover"},{"id":"landuse"},{"id":"water"},{"id":"roads"},{"id":"buildings"},{"id":"places"}]}
        """.trimIndent().toByteArray(Charsets.UTF_8)
    }

    private fun clipRun(
        startId: Long,
        runLength: Int,
        sourceOffset: Long,
        length: Int,
        maxZoom: Int,
        bounds: LonLatBounds,
        out: MutableList<TileSpan>,
    ) {
        var id = startId
        val end = startId + runLength.toLong()
        while (id < end) {
            val zoom = tileIdToZoom(id)
            if (zoom > maxZoom) return
            val zoomEnd = minOf(end, zoomBase(zoom + 1))
            clipZoom(zoom, id - zoomBase(zoom), zoomEnd - zoomBase(zoom), sourceOffset, length, bounds, out)
            id = zoomEnd
        }
    }

    private fun clipZoom(
        zoom: Int,
        localStart: Long,
        localEnd: Long,
        sourceOffset: Long,
        length: Int,
        bounds: LonLatBounds,
        out: MutableList<TileSpan>,
    ) {
        var local = localStart
        while (local < localEnd) {
            val span = nextPowerOfFour(local, localEnd)
            val square = alignedSquare(zoom, local, span)
            if (!squareHits(zoom, square, bounds)) {
                local += span
                continue
            }
            if (span == 1L || squareInside(zoom, square, bounds)) {
                out += TileSpan(zoomBase(zoom) + local, span.toInt(), sourceOffset, length)
                local += span
            } else {
                val child = span / 4L
                repeat(4) { part ->
                    val childStart = local + part * child
                    clipZoom(zoom, childStart, childStart + child, sourceOffset, length, bounds, out)
                }
                local += span
            }
        }
    }

    internal fun rangeHits(startId: Long, endId: Long, maxZoom: Int, bounds: LonLatBounds): Boolean {
        if (startId >= endId) return false
        for (zoom in 0..maxZoom) {
            val base = zoomBase(zoom)
            val next = zoomBase(zoom + 1)
            val from = maxOf(startId, base)
            val to = minOf(endId, next)
            if (from < to && localHits(zoom, from - base, to - base, bounds)) return true
        }
        return false
    }

    private fun localHits(zoom: Int, localStart: Long, localEnd: Long, bounds: LonLatBounds): Boolean {
        var local = localStart
        while (local < localEnd) {
            val span = nextPowerOfFour(local, localEnd)
            if (squareHits(zoom, alignedSquare(zoom, local, span), bounds)) return true
            local += span
        }
        return false
    }

    internal fun alignedSquare(zoom: Int, localStart: Long, span: Long): TileSquare {
        val k = span.countTrailingZeroBits() / 2
        var state = 0
        var x = 0
        var y = 0
        val pairs = zoom - k
        for (pair in pairs - 1 downTo 0) {
            val bits = ((localStart shr (2 * (pair + k))) and 3L).toInt()
            val row = 4 * state or bits
            x = (x shl 1) or ((0x936C shr row) and 1)
            y = (y shl 1) or ((0x39C6 shr row) and 1)
            state = (0x3E6B94C1 ushr (2 * row)) and 3
        }
        return TileSquare(x shl k, y shl k, 1 shl k)
    }

    private fun nextPowerOfFour(local: Long, localEnd: Long): Long {
        var span = 1L
        while (true) {
            val next = span * 4L
            if (next > localEnd - local || local % next != 0L) return span
            span = next
        }
    }

    private fun squareHits(zoom: Int, square: TileSquare, bounds: LonLatBounds): Boolean {
        val west = lon(zoom, square.x)
        val east = lon(zoom, square.x + square.size)
        val north = lat(zoom, square.y)
        val south = lat(zoom, square.y + square.size)
        return west < bounds.east && east > bounds.west && south < bounds.north && north > bounds.south
    }

    private fun squareInside(zoom: Int, square: TileSquare, bounds: LonLatBounds): Boolean {
        val west = lon(zoom, square.x)
        val east = lon(zoom, square.x + square.size)
        val north = lat(zoom, square.y)
        val south = lat(zoom, square.y + square.size)
        return west >= bounds.west && east <= bounds.east && south >= bounds.south && north <= bounds.north
    }

    private fun lon(zoom: Int, x: Int): Double {
        val world = 1 shl zoom
        return x.toDouble() / world * 360.0 - 180.0
    }

    private fun lat(zoom: Int, y: Int): Double {
        val world = 1 shl zoom
        val mercator = Math.PI * (1.0 - 2.0 * y / world)
        return Math.toDegrees(atan(sinh(mercator)))
    }

    private fun buildDirectories(entries: List<PmEntry>, perLeaf: Int): Directories {
        if (entries.size <= perLeaf) {
            val root = gzip(encodeDirectory(entries))
            if (root.size <= MAX_ROOT_BYTES - HEADER_BYTES) return Directories(root, ByteArray(0))
        }
        val leaves = ByteArrayOutputStream()
        val rootEntries = ArrayList<PmEntry>()
        for (chunk in entries.chunked(perLeaf)) {
            val encoded = gzip(encodeDirectory(chunk))
            val offset = leaves.size().toLong()
            leaves.write(encoded)
            rootEntries += PmEntry(chunk.first().tileId, offset, encoded.size, 0)
        }
        return Directories(gzip(encodeDirectory(rootEntries)), leaves.toByteArray())
    }

    private fun headerBytes(header: PmHeader): ByteArray {
        val buffer = ByteBuffer.allocate(HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN)
        buffer.put("PMTiles".toByteArray(Charsets.US_ASCII))
        buffer.put(3)
        buffer.putLong(header.rootOffset)
        buffer.putLong(header.rootLength)
        buffer.putLong(header.metadataOffset)
        buffer.putLong(header.metadataLength)
        buffer.putLong(header.leafOffset)
        buffer.putLong(header.leafLength)
        buffer.putLong(header.tileOffset)
        buffer.putLong(header.tileLength)
        buffer.putLong(header.addressedTiles)
        buffer.putLong(header.tileEntries)
        buffer.putLong(header.tileContents)
        buffer.put(if (header.clustered) 1 else 0)
        buffer.put(header.internalCompression.toByte())
        buffer.put(header.tileCompression.toByte())
        buffer.put(header.tileType.toByte())
        buffer.put(header.minZoom.toByte())
        buffer.put(header.maxZoom.toByte())
        buffer.putInt(e7(header.minLon))
        buffer.putInt(e7(header.minLat))
        buffer.putInt(e7(header.maxLon))
        buffer.putInt(e7(header.maxLat))
        buffer.put(header.centerZoom.toByte())
        buffer.putInt(e7(header.centerLon))
        buffer.putInt(e7(header.centerLat))
        check(buffer.position() == HEADER_BYTES)
        return buffer.array()
    }

    private fun e7(degrees: Double): Int = round(degrees * 10_000_000.0).toInt()

    private fun mergeSpans(spans: List<TileSpan>): List<TileSpan> {
        if (spans.isEmpty()) return spans
        val sorted = spans.sortedWith(compareBy({ it.tileId }, { it.sourceOffset }))
        val out = ArrayList<TileSpan>(sorted.size)
        for (span in sorted) {
            val last = out.lastOrNull()
            if (
                last != null &&
                last.sourceOffset == span.sourceOffset &&
                last.length == span.length &&
                last.tileId + last.runLength == span.tileId
            ) {
                out[out.lastIndex] = last.copy(runLength = last.runLength + span.runLength)
            } else {
                out += span
            }
        }
        return out
    }

    private fun rotate(n: Long, x: Long, y: Long, rx: Long, ry: Long): Pair<Long, Long> {
        if (ry == 0L) {
            if (rx != 0L) return (n - 1L - y) to (n - 1L - x)
            return y to x
        }
        return x to y
    }

    private fun writeVarint(out: ByteArrayOutputStream, value: Long) {
        var remaining = value
        while (remaining >= 0x80L) {
            out.write(((remaining and 0x7F) or 0x80).toInt())
            remaining = remaining ushr 7
        }
        out.write(remaining.toInt())
    }

    private class Cursor(val data: ByteArray) {
        var pos = 0

        fun readVarint(): Long {
            var result = 0L
            var shift = 0
            while (shift <= 63) {
                if (pos >= data.size) error("A PMTiles directory ended early.")
                val byte = data[pos++].toInt() and 0xFF
                result = result or ((byte and 0x7F).toLong() shl shift)
                if (byte and 0x80 == 0) return result
                shift += 7
            }
            error("A PMTiles directory value is too large.")
        }
    }

    private class Directories(val root: ByteArray, val leaves: ByteArray)
}

internal data class TileSquare(val x: Int, val y: Int, val size: Int)

