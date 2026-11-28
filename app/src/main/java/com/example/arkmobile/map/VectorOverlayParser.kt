package com.example.arkmobile.map

import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler
import java.io.InputStream
import javax.xml.XMLConstants
import javax.xml.parsers.SAXParserFactory

/**
 * Streaming GPX and KML readers. Points are capped so a huge track cannot be held all at once.
 */
object VectorOverlayParser {

    const val MAX_POINTS = 25_000

    fun parseGpx(input: InputStream): Result<MapOverlayData> = parse(input, MapFileType.GPX, GpxHandler())

    fun parseKml(input: InputStream): Result<MapOverlayData> = parse(input, MapFileType.KML, KmlHandler())

    private fun parse(
        input: InputStream,
        type: MapFileType,
        handler: OverlayHandler,
    ): Result<MapOverlayData> {
        return try {
            val factory = SAXParserFactory.newInstance()
            factory.isNamespaceAware = true
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false)
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false)
            val reader = factory.newSAXParser().xmlReader
            reader.contentHandler = handler
            reader.parse(InputSource(input))
            Result.success(handler.finish())
        } catch (e: Exception) {
            Result.failure(
                MapException(
                    "Could not read ${type.displayName}: ${e.message ?: "the file is corrupted"}",
                    type,
                    e,
                ),
            )
        }
    }

    internal abstract class OverlayHandler : DefaultHandler() {
        protected val waypoints = mutableListOf<WaypointData>()
        protected val tracks = mutableListOf<TrackData>()
        protected var truncated = false
        protected var storedPoints = 0
        protected val characters = StringBuilder()

        abstract fun finish(): MapOverlayData

        override fun characters(ch: CharArray, start: Int, length: Int) {
            characters.append(ch, start, length)
        }

        protected fun resetText() {
            characters.setLength(0)
        }

        protected fun text(): String = characters.toString().trim()

        protected fun remember(point: GeoPointData): Boolean {
            if (storedPoints >= MAX_POINTS) {
                truncated = true
                return false
            }
            storedPoints += 1
            return true
        }

        protected fun local(localName: String, qName: String): String {
            return localName.ifBlank { qName.substringAfter(':') }
        }

        protected fun attr(attributes: Attributes, name: String): String? {
            attributes.getValue(name)?.let { return it }
            for (index in 0 until attributes.length) {
                val localName = attributes.getLocalName(index).ifBlank {
                    attributes.getQName(index).substringAfter(':')
                }
                if (localName == name) return attributes.getValue(index)
            }
            return null
        }

        protected fun boundsOf(): BoundingBoxData? {
            val points = waypoints.map { it.position } + tracks.flatMap { it.points }
            if (points.isEmpty()) return null
            var minLat = 90.0
            var maxLat = -90.0
            var minLon = 180.0
            var maxLon = -180.0
            for (point in points) {
                if (point.latitude < minLat) minLat = point.latitude
                if (point.latitude > maxLat) maxLat = point.latitude
                if (point.longitude < minLon) minLon = point.longitude
                if (point.longitude > maxLon) maxLon = point.longitude
            }
            return BoundingBoxData(minLat, maxLat, minLon, maxLon)
        }
    }

    private class GpxHandler : OverlayHandler() {
        private var inWpt = false
        private var inTrack = false
        private var inPoint = false
        private var lat = 0.0
        private var lon = 0.0
        private var hasPoint = false
        private var name: String? = null
        private var description: String? = null
        private var trackName: String? = null
        private val trackPoints = mutableListOf<GeoPointData>()

        override fun startElement(uri: String, localName: String, qName: String, attributes: Attributes) {
            resetText()
            when (local(localName, qName)) {
                "wpt" -> {
                    inWpt = true
                    name = null
                    description = null
                    hasPoint = readLatLon(attributes)
                }
                "trk", "rte" -> {
                    inTrack = true
                    trackName = null
                    trackPoints.clear()
                }
                "trkpt", "rtept" -> {
                    inPoint = true
                    hasPoint = readLatLon(attributes)
                }
            }
        }

        override fun endElement(uri: String, localName: String, qName: String) {
            when (local(localName, qName)) {
                "name" -> {
                    val value = text()
                    if (inWpt) name = value else if (inTrack && !inPoint) trackName = value
                }
                "desc" -> if (inWpt) description = text()
                "wpt" -> {
                    if (hasPoint && remember(GeoPointData(lat, lon))) {
                        waypoints += WaypointData(
                            id = "wpt_${waypoints.size + 1}",
                            name = name?.ifBlank { null } ?: "Waypoint ${waypoints.size + 1}",
                            description = description,
                            position = GeoPointData(lat, lon),
                        )
                    }
                    inWpt = false
                }
                "trkpt", "rtept" -> {
                    if (hasPoint && remember(GeoPointData(lat, lon))) {
                        trackPoints += GeoPointData(lat, lon)
                    }
                    inPoint = false
                }
                "trk", "rte" -> {
                    if (trackPoints.isNotEmpty()) {
                        tracks += TrackData(
                            id = "trk_${tracks.size + 1}",
                            name = trackName?.ifBlank { null } ?: "Track ${tracks.size + 1}",
                            points = trackPoints.toList(),
                        )
                    }
                    trackPoints.clear()
                    inTrack = false
                }
            }
        }

        override fun finish(): MapOverlayData {
            return MapOverlayData(waypoints.toList(), tracks.toList(), boundsOf(), truncated)
        }

        private fun readLatLon(attributes: Attributes): Boolean {
            lat = attr(attributes, "lat")?.toDoubleOrNull() ?: return false
            lon = attr(attributes, "lon")?.toDoubleOrNull() ?: return false
            return true
        }
    }

    private class KmlHandler : OverlayHandler() {
        private var inPlacemark = false
        private var name: String? = null
        private var coordinates: String? = null

        override fun startElement(uri: String, localName: String, qName: String, attributes: Attributes) {
            resetText()
            if (local(localName, qName) == "Placemark") {
                inPlacemark = true
                name = null
                coordinates = null
            }
        }

        override fun endElement(uri: String, localName: String, qName: String) {
            when (local(localName, qName)) {
                "name" -> if (inPlacemark && name == null) name = text()
                "coordinates" -> if (inPlacemark) coordinates = text()
                "Placemark" -> {
                    consumePlacemark()
                    inPlacemark = false
                }
            }
        }

        override fun finish(): MapOverlayData {
            return MapOverlayData(waypoints.toList(), tracks.toList(), boundsOf(), truncated)
        }

        private fun consumePlacemark() {
            val raw = coordinates ?: return
            val tokens = raw.split(Regex("\\s+")).filter { it.isNotBlank() }
            val points = tokens.mapNotNull { token ->
                val parts = token.split(',')
                if (parts.size < 2) return@mapNotNull null
                val lon = parts[0].toDoubleOrNull() ?: return@mapNotNull null
                val lat = parts[1].toDoubleOrNull() ?: return@mapNotNull null
                val alt = parts.getOrNull(2)?.toDoubleOrNull()
                GeoPointData(lat, lon, alt)
            }
            if (points.isEmpty()) return
            if (points.size == 1) {
                val point = points[0]
                if (remember(point)) {
                    waypoints += WaypointData(
                        id = "kml_wpt_${waypoints.size + 1}",
                        name = name?.ifBlank { null } ?: "Placemark ${waypoints.size + 1}",
                        position = point,
                    )
                }
            } else {
                val kept = ArrayList<GeoPointData>(points.size)
                for (point in points) {
                    if (!remember(point)) break
                    kept += point
                }
                if (kept.isNotEmpty()) {
                    tracks += TrackData(
                        id = "kml_trk_${tracks.size + 1}",
                        name = name?.ifBlank { null } ?: "KML Track ${tracks.size + 1}",
                        points = kept,
                    )
                }
            }
        }
    }
}
