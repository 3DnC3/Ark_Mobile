package com.example.arkmobile.map

import java.io.File
import java.io.RandomAccessFile
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.tan

/**
 * One small PMTiles file of survival places for each state map.
 * Points are read from the zoom-15 pois layer, which is where Protomaps
 * stores them, then written again at zooms 4 through 14 so the dots still
 * exist when the map is zoomed out. Below zoom 12 each tile keeps one
 * marker per category. From zoom 12 every place is its own marker.
 * MapLibre overzooms zoom 14 for the closer name labels.
 * The file is {state}.pois.pmtiles beside the basemap and is not itself a basemap.
 */
internal object SurvivalPois {
    const val MIN_ZOOM = 4
    const val MAX_ZOOM = 14
    const val INDIVIDUAL_ZOOM = 12
    private const val SOURCE_ZOOM = 15
    private const val EXTENT = 4096
    private const val LAYER = "pois"
    /** Bumped when the generated tiles or metadata need replacing on already-installed maps. */
    private const val SCHEMA = 2

    private val CATEGORIES = mapOf(
        "hospital" to "hospital",
        "clinic" to "hospital",
        "doctors" to "hospital",
        "dentist" to "hospital",
        "fire_station" to "fire",
        "police" to "police",
        "shelter" to "shelter",
        "social_facility" to "shelter",
        "alpine_hut" to "hut",
        "wilderness_hut" to "hut",
        "drinking_water" to "water",
        "water_point" to "water",
        "spring" to "spring",
        "watering_place" to "spring",
        "camp_site" to "camp",
    )

    fun categoryOf(kind: String): String? = CATEGORIES[kind]

    fun sidecar(basemap: File): File {
        val stem = basemap.name.removeSuffix(".pmtiles")
        return File(basemap.parentFile, "$stem.pois.pmtiles")
    }

    fun building(basemap: File): File = File(sidecar(basemap).path + ".building")

    fun isReady(file: File): Boolean = file.isFile && file.length() > PmTiles.HEADER_BYTES

    /** True when the sidecar was built from this exact basemap length and current tile schema. */
    fun isFresh(basemap: File, side: File = sidecar(basemap)): Boolean {
        if (!basemap.isFile || !isReady(side)) return false
        val info = sidecarInfo(side) ?: return false
        return info.first == basemap.length() && info.second == SCHEMA
    }

    fun regionIdOf(basemap: File): String {
        val stem = basemap.name.removeSuffix(".pmtiles").removePrefix("protomaps-")
        return stem.uppercase(Locale.US)
    }

    /**
     * Builds the sidecar next to [basemap]. Returns null when [cancelled] becomes
     * true. A basemap that cannot be read throws, and the caller keeps the map.
     */
    fun build(
        basemap: File,
        regions: List<MapRegion>,
        cancelled: () -> Boolean = { false },
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): File? {
        synchronized(gate) {
            if (cancelled()) return null
            if (isFresh(basemap)) return sidecar(basemap)
            val dest = sidecar(basemap)
            val work = building(basemap)
            try {
                val header = readBounds(basemap)
                val places = extract(basemap, regions, regionIdOf(basemap), cancelled, onProgress) ?: run {
                    work.delete()
                    return null
                }
                if (cancelled()) {
                    work.delete()
                    return null
                }
                dest.parentFile?.mkdirs()
                work.outputStream().buffered().use { output ->
                    PmTiles.writeGenerated(
                        tiles = encodePlaces(places),
                        bounds = header,
                        metadata = metadata(basemap.length()),
                        output = output,
                        minZoom = MIN_ZOOM,
                        maxZoom = MAX_ZOOM,
                    )
                }
                if (cancelled()) {
                    work.delete()
                    return null
                }
                replace(work, dest)
                return dest
            } catch (error: Exception) {
                work.delete()
                throw error
            }
        }
    }

    private val gate = Any()

    private data class Place(
        val lon: Double,
        val lat: Double,
        val category: String,
        val name: String?,
        val sourceId: Long,
        val state: String,
    )

    private fun extract(
        basemap: File,
        regions: List<MapRegion>,
        fileRegion: String,
        cancelled: () -> Boolean,
        onProgress: (Int, Int) -> Unit,
    ): List<Place>? {
        RandomAccessFile(basemap, "r").use { raf ->
            val headerBytes = ByteArray(PmTiles.HEADER_BYTES)
            raf.readFully(headerBytes)
            val header = PmTiles.readHeader(headerBytes)
            if (header.tileType != PmTiles.TILE_MVT) error("This map is not a vector Protomaps archive.")
            val bounds = LonLatBounds(header.minLon, header.minLat, header.maxLon, header.maxLat)
            val spans = PmTiles.collect(
                read = { offset, length -> readAt(raf, offset, length) },
                header = header,
                bounds = bounds,
                maxZoom = SOURCE_ZOOM,
                cancelled = cancelled,
            )
            if (cancelled()) return null
            val zoomSpans = spans.filter { spanIncludes(it, SOURCE_ZOOM) }
            val found = LinkedHashMap<String, Place>()
            var done = 0
            val total = zoomSpans.size
            for (span in zoomSpans) {
                if (cancelled()) return null
                val raw = readAt(raf, header.tileOffset + span.sourceOffset, span.length)
                val tileBytes = runCatching { PmTiles.decompress(raw, header.tileCompression) }.getOrNull()
                if (tileBytes != null) {
                    val features = runCatching { MvtDecoder.decode(tileBytes, LAYER) }.getOrDefault(emptyList())
                    var tileId = span.tileId
                    repeat(span.runLength) {
                        val (zoom, x, y) = PmTiles.tileIdToZxy(tileId)
                        if (zoom == SOURCE_ZOOM) absorb(features, x, y, zoom, regions, fileRegion, found)
                        tileId += 1
                    }
                }
                done += 1
                if (done == total || done % 25 == 0) onProgress(done, total)
            }
            if (total == 0) onProgress(0, 0)
            return found.values.toList()
        }
    }

    private fun absorb(
        features: List<MvtDecoder.Feature>,
        x: Int,
        y: Int,
        zoom: Int,
        regions: List<MapRegion>,
        fileRegion: String,
        found: LinkedHashMap<String, Place>,
    ) {
        val box = WebMercator.tileBounds(x, y, zoom)
        for (feature in features) {
            if (feature.type != MvtDecoder.POINT) continue
            val category = categoryOf(feature.properties["kind"].orEmpty()) ?: continue
            val pixel = feature.rings.firstOrNull()?.firstOrNull() ?: continue
            val point = MvtDecoder.project(feature.extent, pixel, box)
            val name = feature.properties["name"]?.trim()?.ifBlank { null }
            val sourceId = feature.id
            val state = MapRegionCatalog.containingState(regions, point.lat, point.lon)?.id ?: fileRegion
            val place = Place(point.lon, point.lat, category, name, sourceId, state)
            val key = if (sourceId != 0L) {
                "id:$sourceId"
            } else {
                val lon = Math.round(point.lon * 1e5)
                val lat = Math.round(point.lat * 1e5)
                "xy:$category:$lon:$lat"
            }
            val current = found[key]
            val preferNext = current == null || (current.name.isNullOrBlank() && !name.isNullOrBlank())
            if (preferNext) found[key] = place
        }
    }

    private fun encodePlaces(places: List<Place>): List<EncodedTile> {
        if (places.isEmpty()) return emptyList()
        val tiles = ArrayList<EncodedTile>()
        for (zoom in MIN_ZOOM..MAX_ZOOM) {
            val buckets = LinkedHashMap<Long, MutableList<Place>>()
            for (place in places) {
                val (x, y) = WebMercator.tileXY(place.lon, place.lat, zoom)
                val id = PmTiles.zxyToTileId(zoom, x, y)
                buckets.getOrPut(id) { ArrayList() }.add(place)
            }
            for ((tileId, group) in buckets) {
                val (z, x, y) = PmTiles.tileIdToZxy(tileId)
                val points = if (z < INDIVIDUAL_ZOOM) clustered(group, z, x, y) else individuals(group, z, x, y)
                if (points.isEmpty()) continue
                val raw = MvtDecoder.encodeTile(listOf(LAYER to points))
                tiles += EncodedTile(tileId, PmTiles.gzip(raw))
            }
        }
        return tiles
    }

    private fun individuals(group: List<Place>, zoom: Int, tileX: Int, tileY: Int): List<MvtPoint> {
        return group.map { place ->
            val (px, py) = pixelInTile(place.lon, place.lat, zoom, tileX, tileY)
            marker(place, px, py, 1L)
        }
    }

    private fun clustered(group: List<Place>, zoom: Int, tileX: Int, tileY: Int): List<MvtPoint> {
        return group.groupBy { it.category }.map { (_, members) ->
            if (members.size == 1) {
                val place = members[0]
                val (px, py) = pixelInTile(place.lon, place.lat, zoom, tileX, tileY)
                marker(place, px, py, 1L)
            } else {
                val (px, py) = centroid(members, zoom, tileX, tileY)
                marker(members[0].copy(name = null, sourceId = 0L), px, py, members.size.toLong())
            }
        }
    }

    private fun marker(place: Place, x: Int, y: Int, count: Long): MvtPoint {
        val props = LinkedHashMap<String, MvtValue>()
        props["c"] = MvtValue.Text(place.category)
        props["n"] = MvtValue.Number(count)
        if (count == 1L && !place.name.isNullOrBlank()) props["name"] = MvtValue.Text(place.name)
        props["s"] = MvtValue.Text(place.state)
        if (count == 1L && place.sourceId != 0L) props["id"] = MvtValue.Text(place.sourceId.toString())
        return MvtPoint(x, y, if (count == 1L) place.sourceId else 0L, props)
    }

    private fun centroid(members: List<Place>, zoom: Int, tileX: Int, tileY: Int): Pair<Int, Int> {
        var sx = 0.0
        var sy = 0.0
        for (place in members) {
            val (x, y) = worldPoint(place.lon, place.lat, zoom)
            sx += x
            sy += y
        }
        val n = members.size.toDouble()
        val px = ((sx / n - tileX) * EXTENT).toInt().coerceIn(0, EXTENT - 1)
        val py = ((sy / n - tileY) * EXTENT).toInt().coerceIn(0, EXTENT - 1)
        return px to py
    }

    internal fun pixelInTile(longitude: Double, latitude: Double, zoom: Int, tileX: Int, tileY: Int): Pair<Int, Int> {
        val (x, y) = worldPoint(longitude, latitude, zoom)
        val px = ((x - tileX) * EXTENT).toInt().coerceIn(0, EXTENT - 1)
        val py = ((y - tileY) * EXTENT).toInt().coerceIn(0, EXTENT - 1)
        return px to py
    }

    private fun worldPoint(longitude: Double, latitude: Double, zoom: Int): Pair<Double, Double> {
        val n = WebMercator.tileCount(zoom).toDouble()
        val x = (longitude + 180.0) / 360.0 * n
        val clamped = latitude.coerceIn(-WebMercator.MAX_LATITUDE, WebMercator.MAX_LATITUDE)
        val latRad = clamped * PI / 180.0
        val y = (1.0 - ln(tan(latRad) + 1.0 / cos(latRad)) / PI) / 2.0 * n
        return x to y
    }

    private fun metadata(sourceBytes: Long): ByteArray {
        return """{"name":"Ark survival places","schema":$SCHEMA,"sourceBytes":$sourceBytes,"vector_layers":[{"id":"pois","fields":{"c":"String","n":"Number","name":"String","s":"String","id":"String"},"minzoom":$MIN_ZOOM,"maxzoom":$MAX_ZOOM}]}"""
            .toByteArray(Charsets.UTF_8)
    }

    private fun sidecarInfo(file: File): Pair<Long, Int>? {
        val text = runCatching {
            RandomAccessFile(file, "r").use { raf ->
                val headerBytes = ByteArray(PmTiles.HEADER_BYTES)
                raf.readFully(headerBytes)
                val header = PmTiles.readHeader(headerBytes)
                if (header.metadataLength <= 0L || header.metadataLength > 1_000_000L) return null
                val raw = ByteArray(header.metadataLength.toInt())
                raf.seek(header.metadataOffset)
                raf.readFully(raw)
                PmTiles.decompress(raw, header.internalCompression).toString(Charsets.UTF_8)
            }
        }.getOrNull() ?: return null
        val sourceBytes = text.numberAfter("\"sourceBytes\":") ?: return null
        val schema = text.numberAfter("\"schema\":")?.toInt() ?: return null
        return sourceBytes to schema
    }

    private fun String.numberAfter(marker: String): Long? {
        val at = indexOf(marker)
        if (at < 0) return null
        return substring(at + marker.length).takeWhile { it.isDigit() }.toLongOrNull()
    }

    private fun readBounds(file: File): LonLatBounds {
        RandomAccessFile(file, "r").use { raf ->
            val bytes = ByteArray(PmTiles.HEADER_BYTES)
            raf.readFully(bytes)
            val header = PmTiles.readHeader(bytes)
            return LonLatBounds(header.minLon, header.minLat, header.maxLon, header.maxLat)
        }
    }

    private fun spanIncludes(span: TileSpan, zoom: Int): Boolean {
        if (span.runLength <= 0) return false
        val first = PmTiles.tileIdToZoom(span.tileId)
        val last = PmTiles.tileIdToZoom(span.tileId + span.runLength - 1)
        return first <= zoom && last >= zoom
    }

    private fun replace(work: File, dest: File) {
        val backup = File(dest.path + ".previous")
        if (backup.exists()) backup.delete()
        if (dest.exists() && !dest.renameTo(backup)) {
            work.delete()
            error("The previous survival places could not be moved aside.")
        }
        val moved = work.renameTo(dest) || run {
            work.copyTo(dest, overwrite = true)
            work.delete()
            dest.isFile && dest.length() > PmTiles.HEADER_BYTES
        }
        if (!moved) {
            if (backup.isFile && !dest.isFile) backup.renameTo(dest)
            error("Survival places were not saved.")
        }
        backup.delete()
    }

    private fun readAt(raf: RandomAccessFile, offset: Long, length: Int): ByteArray {
        if (length <= 0 || length > 8_000_000) error("A map tile was an unexpected size.")
        val bytes = ByteArray(length)
        raf.seek(offset)
        raf.readFully(bytes)
        return bytes
    }
}
