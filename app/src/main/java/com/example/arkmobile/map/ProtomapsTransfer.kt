package com.example.arkmobile.map

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL

/**
 * Copies one region out of the public Protomaps daily build.
 * The planet file stays on build.protomaps.com. Only the tiles inside the
 * state bounds are written into the maps folder.
 * The name of the newest build comes from the JSON list the builds page loads.
 * The page itself is an empty HTML shell and does not contain a file name.
 */
internal class MapStorageShortfall(
    val workingBytes: Long,
    val downloadBytes: Long,
    val installedBytes: Long,
    val usableBytes: Long,
) : Exception("Not enough free space.")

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
        usableBytes: Long = Long.MAX_VALUE,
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
            error("This regional map is larger than Ark will store on the phone.")
        }
        val ranges = coalesce(
            unique.map { (offset, length) ->
                ByteRange(header.tileOffset + offset, length.toLong())
            },
            GAP_BYTES,
        )
        val downloadBytes = ranges.sumOf { it.length }
        if (downloadBytes > MAX_DOWNLOAD_BYTES) error("This regional map is larger than Ark will download.")
        val installedBytes = stored
        val workingBytes = downloadBytes + installedBytes
        if (workingBytes > usableBytes) {
            throw MapStorageShortfall(workingBytes, downloadBytes, installedBytes, usableBytes)
        }
        val cache = File(destination.parentFile, destination.name + ".tiles")
        val manifestFile = File(destination.parentFile, destination.name + ".tiles.manifest.json")
        val partial = File(destination.parentFile, destination.name + ".partial")
        partial.delete()
        // Resume state: ranges are downloaded sequentially into the cache, so each
        // range's cache offset is the cumulative length of the ranges before it.
        // A sidecar manifest records per-range completed bytes; the cache length
        // itself refines the in-progress range after a crash between persists.
        val tempStarts = LongArray(ranges.size)
        run {
            var acc = 0L
            ranges.forEachIndexed { index, range ->
                tempStarts[index] = acc
                acc += range.length
            }
        }
        val resumedManifest = if (manifestFile.isFile && cache.isFile) {
            parseManifest(runCatching { manifestFile.readText() }.getOrNull().orEmpty())
        } else {
            null
        }
        val resumedHaves = resumedManifest?.let {
            resumedHaves(it, url, bounds, ranges, cache.length())
        }
        if (resumedHaves == null) {
            cache.delete()
            manifestFile.delete()
        }
        val haves = LongArray(ranges.size) { resumedHaves?.getOrNull(it) ?: 0L }
        fun persistManifest() {
            val tmp = File(destination.parentFile, destination.name + ".tiles.manifest.json.tmp")
            tmp.writeText(buildManifestJson(url, bounds, ranges, haves.toList()))
            if (!tmp.renameTo(manifestFile)) {
                manifestFile.delete()
                tmp.renameTo(manifestFile)
            }
        }
        if (resumedHaves == null) persistManifest()
        var written = haves.sum()
        var lastPersistWritten = written
        if (written > 0L) onProgress("Downloading", written, downloadBytes)
        val segments = ArrayList<Segment>(ranges.size)
        RandomAccessFile(cache, "rw").use { temp ->
            temp.setLength(written)
            for ((index, range) in ranges.withIndex()) {
                if (cancelled()) error("The map download was stopped.")
                val tempStart = tempStarts[index]
                var have = haves[index]
                if (have >= range.length) {
                    segments += Segment(range.start, tempStart, range.length)
                    continue
                }
                temp.seek(tempStart + have)
                var restarted = false
                while (true) {
                    try {
                        streamRange(url, range.start + have, range.length - have, temp, cancelled, have) { chunk ->
                            have += chunk
                            haves[index] = have
                            written += chunk
                            onProgress("Downloading", written, downloadBytes)
                            if (written - lastPersistWritten >= 4L * 1024L * 1024L) {
                                lastPersistWritten = written
                                persistManifest()
                            }
                        }
                        break
                    } catch (ignored: RangeIgnoredException) {
                        // Server ignored the Range header: restart this one range.
                        if (restarted) throw ignored
                        restarted = true
                        written -= have
                        have = 0L
                        haves[index] = 0L
                        temp.seek(tempStart)
                        persistManifest()
                        lastPersistWritten = written
                        onProgress("Downloading", written, downloadBytes)
                    }
                }
                segments += Segment(range.start, tempStart, range.length)
                persistManifest()
                lastPersistWritten = written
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
        manifestFile.delete()
        if (!destination.isFile || destination.length() <= PmTiles.HEADER_BYTES) {
            destination.delete()
            error("The map file was not saved.")
        }
        val readable = runCatching {
            destination.inputStream().use { input ->
                val bytes = ByteArray(PmTiles.HEADER_BYTES)
                if (input.read(bytes) < PmTiles.HEADER_BYTES) error("short header")
                val written = PmTiles.readHeader(bytes)
                if (written.tileType != PmTiles.TILE_MVT) error("not a vector map")
            }
        }
        if (readable.isFailure) {
            destination.delete()
            error("The saved map could not be read back.")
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

    internal data class ResumeManifest(
        val url: String,
        val bounds: LonLatBounds,
        val ranges: List<ByteRange>,
        val haves: List<Long>,
    )

    internal fun buildManifestJson(
        url: String,
        bounds: LonLatBounds,
        ranges: List<ByteRange>,
        haves: List<Long>,
    ): String {
        val rangeArray = JSONArray()
        ranges.forEachIndexed { index, range ->
            rangeArray.put(
                JSONObject()
                    .put("s", range.start)
                    .put("l", range.length)
                    .put("h", haves.getOrElse(index) { 0L }),
            )
        }
        return JSONObject()
            .put("url", url)
            .put("west", bounds.west)
            .put("south", bounds.south)
            .put("east", bounds.east)
            .put("north", bounds.north)
            .put("ranges", rangeArray)
            .toString()
    }

    internal fun parseManifest(text: String): ResumeManifest? = runCatching {
        val root = JSONObject(text)
        val array = root.getJSONArray("ranges")
        val ranges = mutableListOf<ByteRange>()
        val haves = mutableListOf<Long>()
        for (i in 0 until array.length()) {
            val entry = array.getJSONObject(i)
            ranges += ByteRange(entry.getLong("s"), entry.getLong("l"))
            haves += entry.getLong("h")
        }
        ResumeManifest(
            url = root.getString("url"),
            bounds = LonLatBounds(
                west = root.getDouble("west"),
                south = root.getDouble("south"),
                east = root.getDouble("east"),
                north = root.getDouble("north"),
            ),
            ranges = ranges,
            haves = haves,
        )
    }.getOrNull()

    /**
     * Per-range completed bytes reusable from an interrupted download, or null
     * when the manifest cannot describe the current request/cache. The cache
     * length refines the in-progress range beyond the last persisted value,
     * because ranges are written sequentially.
     */
    internal fun resumedHaves(
        manifest: ResumeManifest,
        url: String,
        bounds: LonLatBounds,
        ranges: List<ByteRange>,
        cacheLength: Long,
    ): List<Long>? {
        if (manifest.url != url || manifest.bounds != bounds || manifest.ranges != ranges) return null
        if (manifest.haves.size != ranges.size || cacheLength < 0L) return null
        // Manifest writes are sequential: a partial range may not follow later data.
        var seenPartial = false
        for (index in ranges.indices) {
            if (seenPartial && manifest.haves[index] > 0L) return null
            if (manifest.haves[index] < ranges[index].length) seenPartial = true
        }
        val haves = LongArray(ranges.size)
        var offset = 0L
        for (index in ranges.indices) {
            val range = ranges[index]
            val recorded = manifest.haves[index].coerceIn(0L, range.length)
            val available = (cacheLength - offset).coerceIn(0L, range.length)
            // Cache shorter than bytes the manifest insists are complete: unusable.
            if (recorded == range.length && available < range.length) return null
            haves[index] = available
            offset += range.length
        }
        return haves.toList()
    }

    /** Bytes of an interrupted extract still reusable for [destination], or 0. */
    fun resumableWritten(destination: File): Long {
        val parent = destination.parentFile ?: return 0L
        val manifestFile = File(parent, destination.name + ".tiles.manifest.json")
        val cache = File(parent, destination.name + ".tiles")
        if (!manifestFile.isFile || !cache.isFile) return 0L
        val manifest = parseManifest(runCatching { manifestFile.readText() }.getOrNull().orEmpty()) ?: return 0L
        return resumedHaves(manifest, manifest.url, manifest.bounds, manifest.ranges, cache.length())
            ?.sum() ?: 0L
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

    private class RangeIgnoredException : Exception("The map server ignored the byte range.")

    private fun streamRange(
        url: String,
        start: Long,
        length: Long,
        temp: RandomAccessFile,
        cancelled: () -> Boolean,
        resumeOffset: Long = 0L,
        onBytes: (Long) -> Unit,
    ) {
        val conn = open(url, "bytes=$start-${start + length - 1}")
        try {
            val code = conn.responseCode
            if (code != 206 && code != 200) error("The map server returned HTTP $code.")
            if (code == 206 && resumeOffset > 0L) {
                val returnedStart = conn.getHeaderField("Content-Range")
                    ?.substringAfter("bytes ", "")?.substringBefore('-')?.toLongOrNull()
                if (returnedStart != null && returnedStart != start) {
                    error("The map server returned an unexpected byte range.")
                }
            }
            if (code == 200 && conn.contentLengthLong > length + 1024L) {
                if (resumeOffset > 0L) throw RangeIgnoredException()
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
