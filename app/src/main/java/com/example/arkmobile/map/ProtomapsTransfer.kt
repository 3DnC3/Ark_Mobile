package com.example.arkmobile.map

import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL

/**
 * Copies one state out of the public Protomaps daily build.
 * The planet file stays on build.protomaps.com. Only the tiles inside the
 * state bounds are written into the maps folder.
 * The name of the newest build comes from the JSON list the builds page loads.
 * The page itself is an empty HTML shell and does not contain a file name.
 */
internal object ProtomapsTransfer {
    const val MAX_ZOOM = 15
    private const val MAX_STORE_BYTES = 1_500_000_000L
    private const val MAX_DOWNLOAD_BYTES = 2_000_000_000L
    private const val GAP_BYTES = 65_536L
    private const val METADATA_URL = "https://build-metadata.protomaps.dev/builds.json"
    private val BUILD_NAME = Regex("""20\d{6}\.pmtiles""")

    fun latestArchiveUrl(): String {
        val listing = httpText(METADATA_URL)
        return "https://build.protomaps.com/${latestArchiveName(listing)}"
    }

    internal fun latestArchiveName(listing: String): String {
        return BUILD_NAME.findAll(listing).map { it.value }.maxOrNull()
            ?: error("Protomaps did not list a daily map build.")
    }

    fun extract(
        url: String,
        bounds: LonLatBounds,
        destination: File,
        cancelled: () -> Boolean,
        onProgress: (stage: String, written: Long, total: Long) -> Unit,
    ) {
        if (!url.startsWith("https://build.protomaps.com/") || BUILD_NAME.find(url)?.value == null) {
            error("The map download address was not a Protomaps build.")
        }
        onProgress("Reading the map index", 0L, 0L)
        val headerBytes = readRange(url, 0L, PmTiles.HEADER_BYTES, cancelled)
        val header = PmTiles.readHeader(headerBytes)
        if (header.tileType != PmTiles.TILE_MVT) error("This Protomaps build is not a vector map.")
        if (header.internalCompression != PmTiles.COMPRESSION_GZIP &&
            header.internalCompression != PmTiles.COMPRESSION_NONE
        ) {
            error("This Protomaps archive uses a compression Ark cannot read.")
        }
        val maxZoom = minOf(MAX_ZOOM, header.maxZoom)
        var directories = 0
        val spans = PmTiles.collect(
            read = { offset, length ->
                directories += 1
                onProgress("Reading the map index", directories.toLong(), 0L)
                readRange(url, offset, length, cancelled)
            },
            header = header,
            bounds = bounds,
            maxZoom = maxZoom,
            cancelled = cancelled,
        )
        if (spans.isEmpty()) error("No map tiles were found for this area.")
        val unique = LinkedHashMap<Long, Int>()
        for (span in spans) unique.putIfAbsent(span.sourceOffset, span.length)
        val stored = unique.values.sumOf { it.toLong() }
        if (stored <= 0L || stored > MAX_STORE_BYTES) {
            error("This state map is larger than Ark will store on the phone.")
        }
        val ranges = coalesce(
            unique.map { (offset, length) ->
                ByteRange(header.tileOffset + offset, length.toLong())
            },
            GAP_BYTES,
        )
        val downloadBytes = ranges.sumOf { it.length }
        if (downloadBytes > MAX_DOWNLOAD_BYTES) error("This state map is larger than Ark will download.")
        val cache = File(destination.parentFile, destination.name + ".tiles")
        val partial = File(destination.parentFile, destination.name + ".partial")
        cache.delete()
        partial.delete()
        val segments = ArrayList<Segment>(ranges.size)
        RandomAccessFile(cache, "rw").use { temp ->
            var written = 0L
            for (range in ranges) {
                if (cancelled()) error("The map download was stopped.")
                val tempStart = temp.filePointer
                streamRange(url, range.start, range.length, temp, cancelled) { chunk ->
                    written += chunk
                    onProgress("Downloading", written, downloadBytes)
                }
                segments += Segment(range.start, tempStart, range.length)
            }
            segments.sortBy { it.sourceStart }
            onProgress("Saving the map", 0L, stored)
            FileOutputStream(partial).use { out ->
                PmTiles.writeArchive(
                    spans = spans,
                    readTile = { sourceOffset, length ->
                        readCached(temp, segments, header.tileOffset + sourceOffset, length)
                    },
                    bounds = bounds,
                    metadata = metadata(url, header, cancelled),
                    tileCompression = header.tileCompression,
                    output = out,
                )
            }
        }
        if (!partial.renameTo(destination)) {
            partial.copyTo(destination, overwrite = true)
            partial.delete()
        }
        cache.delete()
        if (!destination.isFile || destination.length() <= PmTiles.HEADER_BYTES) {
            destination.delete()
            error("The map file was not saved.")
        }
    }

    private fun metadata(url: String, header: PmHeader, cancelled: () -> Boolean): ByteArray {
        if (header.metadataLength <= 0L || header.metadataLength > 256L * 1024L) return PmTiles.defaultMetadata()
        return runCatching {
            val raw = readRange(url, header.metadataOffset, header.metadataLength.toInt(), cancelled)
            val text = PmTiles.decompress(raw, header.internalCompression).toString(Charsets.UTF_8).trim()
            if (!text.startsWith("{") || !text.endsWith("}")) PmTiles.defaultMetadata()
            else text.toByteArray(Charsets.UTF_8)
        }.getOrDefault(PmTiles.defaultMetadata())
    }

    internal fun coalesce(ranges: List<ByteRange>, gap: Long): List<ByteRange> {
        if (ranges.isEmpty()) return emptyList()
        val sorted = ranges.sortedBy { it.start }
        val out = ArrayList<ByteRange>(sorted.size)
        for (range in sorted) {
            val last = out.lastOrNull()
            if (last != null && range.start <= last.start + last.length + gap) {
                val end = maxOf(last.start + last.length, range.start + range.length)
                out[out.lastIndex] = ByteRange(last.start, end - last.start)
            } else {
                out += range
            }
        }
        return out
    }

    private fun readCached(temp: RandomAccessFile, segments: List<Segment>, source: Long, length: Int): ByteArray {
        var low = 0
        var high = segments.lastIndex
        var found = -1
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (segments[mid].sourceStart <= source) {
                found = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        val segment = segments.getOrNull(found) ?: error("A map tile was missing from the download.")
        val inner = source - segment.sourceStart
        if (inner < 0L || inner + length > segment.length) error("A map tile was missing from the download.")
        val bytes = ByteArray(length)
        temp.seek(segment.tempStart + inner)
        temp.readFully(bytes)
        return bytes
    }

    private fun streamRange(
        url: String,
        start: Long,
        length: Long,
        temp: RandomAccessFile,
        cancelled: () -> Boolean,
        onBytes: (Long) -> Unit,
    ) {
        val conn = open(url, "bytes=$start-${start + length - 1}")
        try {
            val code = conn.responseCode
            if (code != 206 && code != 200) error("The map server returned HTTP $code.")
            if (code == 200 && conn.contentLengthLong > length + 1024L) {
                error("The map server did not return a byte range.")
            }
            conn.inputStream.use { input ->
                val buffer = ByteArray(64 * 1024)
                var remaining = length
                while (remaining > 0L) {
                    if (cancelled()) error("The map download was stopped.")
                    val ask = minOf(buffer.size.toLong(), remaining).toInt()
                    val read = input.read(buffer, 0, ask)
                    if (read < 0) error("The map server closed the download early.")
                    temp.write(buffer, 0, read)
                    remaining -= read
                    onBytes(read.toLong())
                }
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun readRange(url: String, offset: Long, length: Int, cancelled: () -> Boolean): ByteArray {
        var last: Exception? = null
        repeat(2) {
            try {
                val conn = open(url, "bytes=$offset-${offset + length - 1}")
                try {
                    val code = conn.responseCode
                    if (code != 206 && code != 200) error("The map server returned HTTP $code.")
                    if (code == 200 && conn.contentLengthLong > length.toLong() + 1024L) {
                        error("The map server did not return a byte range.")
                    }
                    val out = ByteArray(length)
                    conn.inputStream.use { input ->
                        var filled = 0
                        while (filled < length) {
                            if (cancelled()) error("The map download was stopped.")
                            val read = input.read(out, filled, length - filled)
                            if (read < 0) break
                            filled += read
                        }
                        if (filled != length) error("The map server closed the download early.")
                    }
                    return out
                } finally {
                    conn.disconnect()
                }
            } catch (error: Exception) {
                last = error
            }
        }
        throw last ?: IllegalStateException("The map server could not be read.")
    }

    private fun httpText(url: String): String {
        val conn = open(url, null)
        try {
            if (conn.responseCode !in 200..299) error("Could not reach Protomaps (${conn.responseCode}).")
            val bytes = conn.inputStream.use { input ->
                val out = ByteArray(1024 * 1024)
                var filled = 0
                while (filled < out.size) {
                    val read = input.read(out, filled, out.size - filled)
                    if (read < 0) break
                    filled += read
                }
                if (filled == out.size && input.read() >= 0) {
                    error("Protomaps did not list a daily map build.")
                }
                out.copyOf(filled)
            }
            return bytes.toString(Charsets.UTF_8)
        } finally {
            conn.disconnect()
        }
    }

    private fun open(url: String, range: String?): HttpURLConnection {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.instanceFollowRedirects = true
        conn.connectTimeout = 20_000
        conn.readTimeout = 60_000
        conn.setRequestProperty("User-Agent", "ArkMobile/1.0")
        conn.setRequestProperty("Accept-Encoding", "identity")
        if (range != null) conn.setRequestProperty("Range", range)
        return conn
    }

    internal data class ByteRange(val start: Long, val length: Long)

    private data class Segment(val sourceStart: Long, val tempStart: Long, val length: Long)
}
