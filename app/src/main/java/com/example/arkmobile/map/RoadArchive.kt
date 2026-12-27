package com.example.arkmobile.map

import java.io.File
import java.io.RandomAccessFile

/**
 * Reads road lines and named places out of a Protomaps PMTiles extract.
 * Roads are taken from one zoom so low-zoom generalizations are not mixed in.
 */
internal object RoadArchive {
    const val ROAD_ZOOM = 14

    data class HeaderBox(val bounds: LonLatBounds, val maxZoom: Int)

    fun header(file: File): HeaderBox? {
        return runCatching {
            RandomAccessFile(file, "r").use { raf ->
                val bytes = ByteArray(PmTiles.HEADER_BYTES)
                raf.readFully(bytes)
                val header = PmTiles.readHeader(bytes)
                HeaderBox(
                    LonLatBounds(header.minLon, header.minLat, header.maxLon, header.maxLat),
                    header.maxZoom,
                )
            }
        }.getOrNull()
    }

    fun scan(
        file: File,
        cancelled: () -> Boolean = { false },
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
        onSegment: (RoadSegment) -> Unit,
        onPlace: (PlaceRecord) -> Unit,
    ) {
        RandomAccessFile(file, "r").use { raf ->
            val headerBytes = ByteArray(PmTiles.HEADER_BYTES)
            raf.readFully(headerBytes)
            val header = PmTiles.readHeader(headerBytes)
            if (header.tileType != PmTiles.TILE_MVT) error("This map is not a vector Protomaps archive.")
            val zoom = ROAD_ZOOM.coerceAtMost(header.maxZoom)
            val bounds = LonLatBounds(header.minLon, header.minLat, header.maxLon, header.maxLat)
            val spans = PmTiles.collect(
                read = { offset, length -> readAt(raf, offset, length) },
                header = header,
                bounds = bounds,
                maxZoom = zoom,
                cancelled = cancelled,
            )
            var done = 0
            for (span in spans) {
                if (cancelled()) return
                val raw = readAt(raf, header.tileOffset + span.sourceOffset, span.length)
                val tileBytes = runCatching { PmTiles.decompress(raw, header.tileCompression) }.getOrNull()
                if (tileBytes != null) {
                    val features = runCatching { MvtDecoder.decode(tileBytes) }.getOrDefault(emptyList())
                    var tileId = span.tileId
                    repeat(span.runLength) {
                        val (z, x, y) = PmTiles.tileIdToZxy(tileId)
                        if (z == zoom || z < zoom) {
                            val box = WebMercator.tileBounds(x, y, z)
                            emit(features, box, z == zoom, onSegment, onPlace)
                        }
                        tileId += 1
                    }
                }
                done += 1
                if (done % 25 == 0 || done == spans.size) onProgress(done, spans.size)
            }
        }
    }

    private fun emit(
        features: List<MvtDecoder.Feature>,
        bounds: BoundingBoxData,
        includeRoads: Boolean,
        onSegment: (RoadSegment) -> Unit,
        onPlace: (PlaceRecord) -> Unit,
    ) {
        for (feature in features) {
            when (feature.layer) {
                "roads" -> if (includeRoads && feature.type == MvtDecoder.LINE) emitRoad(feature, bounds, onSegment)
                "pois", "places" -> emitPlace(feature, bounds, onPlace)
                "buildings" -> if (feature.properties["housenumber"].orEmpty().isNotBlank() ||
                    feature.properties["addr_housenumber"].orEmpty().isNotBlank()
                ) {
                    emitPlace(feature, bounds, onPlace)
                }
            }
        }
    }

    private fun emitRoad(
        feature: MvtDecoder.Feature,
        bounds: BoundingBoxData,
        onSegment: (RoadSegment) -> Unit,
    ) {
        val kind = feature.properties["kind"].orEmpty()
        if (kind == "rail") return
        val detail = feature.properties["kind_detail"].orEmpty()
        val name = feature.properties["name"].orEmpty().ifBlank { feature.properties["ref"].orEmpty() }
        val oneway = onewayOf(feature.properties["oneway"])
        for (ring in feature.rings) {
            if (ring.size < 2) continue
            val points = ring.map { MvtDecoder.project(feature.extent, it, bounds) }
            val simplified = RoadRouter.simplify(points, 12.0)
            if (simplified.size < 2) continue
            onSegment(RoadSegment(simplified, kind, detail, name, oneway))
        }
    }

    private fun emitPlace(
        feature: MvtDecoder.Feature,
        bounds: BoundingBoxData,
        onPlace: (PlaceRecord) -> Unit,
    ) {
        val pixels = feature.rings.flatten()
        if (pixels.isEmpty()) return
        val projected = pixels.map { MvtDecoder.project(feature.extent, it, bounds) }
        val lon = projected.sumOf { it.lon } / projected.size
        val lat = projected.sumOf { it.lat } / projected.size
        val housenumber = feature.properties["housenumber"].orEmpty()
            .ifBlank { feature.properties["addr_housenumber"].orEmpty() }
        val street = feature.properties["street"].orEmpty().ifBlank { feature.properties["addr_street"].orEmpty() }
        val address = listOf(housenumber, street).filter { it.isNotBlank() }.joinToString(" ")
        val name = feature.properties["name"].orEmpty().ifBlank { address }
        if (name.isBlank()) return
        val kind = feature.properties["kind"].orEmpty().ifBlank { feature.properties["kind_detail"].orEmpty() }
        val phone = feature.properties["phone"].orEmpty()
        onPlace(PlaceRecord(name, kind, lat, lon, address, phone))
    }

    fun onewayOf(raw: String?): Int = when (raw?.lowercase()) {
        "yes", "true", "1" -> 1
        "-1", "reverse" -> -1
        else -> 0
    }

    private fun readAt(raf: RandomAccessFile, offset: Long, length: Int): ByteArray {
        if (length <= 0 || length > 8_000_000) error("A map tile was an unexpected size.")
        val bytes = ByteArray(length)
        raf.seek(offset)
        raf.readFully(bytes)
        return bytes
    }
}
