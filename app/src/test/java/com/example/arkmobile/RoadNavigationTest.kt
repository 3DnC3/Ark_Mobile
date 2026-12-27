package com.example.arkmobile

import com.example.arkmobile.map.LonLat
import com.example.arkmobile.map.LonLatBounds
import com.example.arkmobile.map.MvtDecoder
import com.example.arkmobile.map.PlaceQuery
import com.example.arkmobile.map.PlaceRecord
import com.example.arkmobile.map.PmTiles
import com.example.arkmobile.map.PointBlob
import com.example.arkmobile.map.RoadArchive
import com.example.arkmobile.map.RoadRouter
import com.example.arkmobile.map.RoadSegment
import com.example.arkmobile.map.Skadi
import com.example.arkmobile.map.TileSpan
import com.example.arkmobile.map.TravelMode
import com.example.arkmobile.map.WebMercator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import kotlin.math.abs

class RoadNavigationTest {

    @Test
    fun roadRouteFollowsTheCornerInsteadOfTheStraightLine() {
        val corner = LonLat(0.0, 0.01)
        val segments = listOf(
            road(LonLat(0.0, 0.0), corner, "Oak"),
            road(corner, LonLat(0.01, 0.01), "Oak"),
        )
        val route = RoadRouter.route(segments, LonLat(0.0, 0.0), LonLat(0.01, 0.01), TravelMode.DRIVE)
        assertNotNull(route)
        val path = route!!
        assertTrue(path.points.size >= 3)
        assertTrue(path.points.any { kotlin.math.abs(it.lon) < 1e-4 && kotlin.math.abs(it.lat - 0.01) < 1e-4 })
        val straight = com.example.arkmobile.map.Geo.meters(LonLat(0.0, 0.0), LonLat(0.01, 0.01))
        assertTrue(path.meters > straight * 1.2)
        assertTrue(path.maneuvers.any { it.instruction.contains("right", ignoreCase = true) })
        assertEquals("Arrive", path.maneuvers.last().instruction)
    }

    @Test
    fun driveRefusesAFootpathAndDoesNotInventALine() {
        val trail = RoadSegment(
            points = listOf(LonLat(0.0, 0.0), LonLat(0.0, 0.01)),
            kind = "path",
            kindDetail = "footway",
            name = "Trail",
            oneway = 0,
        )
        assertNull(RoadRouter.route(listOf(trail), LonLat(0.0, 0.0), LonLat(0.0, 0.01), TravelMode.DRIVE))
        assertNotNull(RoadRouter.route(listOf(trail), LonLat(0.0, 0.0), LonLat(0.0, 0.01), TravelMode.WALK))
        assertNotNull(RoadRouter.route(listOf(trail), LonLat(0.0, 0.0), LonLat(0.0, 0.01), TravelMode.BICYCLE))
    }

    @Test
    fun crossingRoadsJoinWhereTheSharedVertexWasDropped() {
        val east = road(LonLat(0.0, 0.0), LonLat(0.02, 0.0), "Main")
        val north = road(LonLat(0.01, -0.01), LonLat(0.01, 0.01), "Cross")
        val route = RoadRouter.route(
            listOf(east, north),
            LonLat(0.0, 0.0),
            LonLat(0.01, 0.01),
            TravelMode.DRIVE,
        )
        assertNotNull(route)
        assertTrue(route!!.points.size >= 3)
        val straight = com.example.arkmobile.map.Geo.meters(LonLat(0.0, 0.0), LonLat(0.01, 0.01))
        assertTrue(route.meters > straight)
    }

    @Test
    fun streetBesideARoadJoinsWithoutASharedVertex() {
        val main = road(LonLat(0.0, 0.0), LonLat(0.02, 0.0), "Main")
        val beside = listOf(
            road(LonLat(0.005, 0.0001), LonLat(0.01, 0.0001), "Lane"),
            road(LonLat(0.01, 0.0001), LonLat(0.015, 0.0001), "Lane"),
        )
        val route = RoadRouter.route(
            listOf(main) + beside,
            LonLat(0.005, 0.0001),
            LonLat(0.02, 0.0),
            TravelMode.DRIVE,
        )
        assertNotNull(route)
        assertTrue(route!!.meters > 1_000.0)
    }

    @Test
    fun shortGapBetweenTileClipsStillConnects() {
        val route = RoadRouter.route(
            listOf(
                road(LonLat(0.0, 0.0), LonLat(0.01, 0.0), "Main"),
                road(LonLat(0.0101, 0.0), LonLat(0.02, 0.0), "Main"),
            ),
            LonLat(0.0, 0.0),
            LonLat(0.02, 0.0),
            TravelMode.DRIVE,
        )
        assertNotNull(route)
        assertTrue(route!!.meters > 2_000.0)
    }

    @Test
    fun parallelRoadsDoNotBecomeAShortcut() {
        val route = RoadRouter.route(
            listOf(
                road(LonLat(0.0, 0.0), LonLat(0.02, 0.0), "South"),
                road(LonLat(0.0, 0.0004), LonLat(0.02, 0.0004), "North"),
            ),
            LonLat(0.0, 0.0),
            LonLat(0.0, 0.0004),
            TravelMode.DRIVE,
        )
        assertNull(route)
    }

    @Test
    fun joiningASideStreetDoesNotReverseAOneWay() {
        val main = road(LonLat(0.0, 0.0), LonLat(0.02, 0.0), "Main").copy(oneway = 1)
        val side = road(LonLat(0.01, 0.0001), LonLat(0.01, 0.01), "Side")
        val forward = RoadRouter.route(
            listOf(main, side),
            LonLat(0.01, 0.01),
            LonLat(0.02, 0.0),
            TravelMode.DRIVE,
        )
        assertNotNull(forward)
        assertNull(
            RoadRouter.route(
                listOf(main, side),
                LonLat(0.01, 0.01),
                LonLat(0.0, 0.0),
                TravelMode.DRIVE,
            ),
        )
    }

    @Test
    fun oneWayIsHonoredOnlyWhenTheTileSaysSo() {
        val oneWay = road(LonLat(0.0, 0.0), LonLat(0.02, 0.0), "Main").copy(oneway = 1)
        assertNotNull(RoadRouter.route(listOf(oneWay), LonLat(0.0, 0.0), LonLat(0.02, 0.0), TravelMode.DRIVE))
        assertNull(RoadRouter.route(listOf(oneWay), LonLat(0.02, 0.0), LonLat(0.0, 0.0), TravelMode.DRIVE))
        assertEquals(0, RoadArchive.onewayOf(null))
        assertEquals(1, RoadArchive.onewayOf("yes"))
        assertEquals(-1, RoadArchive.onewayOf("-1"))
    }

    @Test
    fun progressDetectsLeavingTheRoute() {
        val route = RoadRouter.route(
            listOf(road(LonLat(0.0, 0.0), LonLat(0.0, 0.02), "North")),
            LonLat(0.0, 0.0),
            LonLat(0.0, 0.02),
            TravelMode.WALK,
        )!!
        val onRoad = RoadRouter.progress(route, LonLat(0.0, 0.01))
        assertTrue(onRoad.distanceToRouteMeters < 20.0)
        assertTrue(!onRoad.offRoute)
        assertTrue(onRoad.remainingMeters > 500.0)
        val away = RoadRouter.progress(route, LonLat(0.003, 0.01))
        assertTrue(away.offRoute)
        assertTrue(away.distanceToRouteMeters > RoadRouter.OFF_ROUTE_METERS)
    }

    @Test
    fun vectorTileLineProjectsAndRoundTripsThroughPmtiles() {
        val xy = WebMercator.tileXY(0.0, 0.0, 14)
        val bounds = WebMercator.tileBounds(xy.first, xy.second, 14)
        val tile = sampleTile()
        val features = MvtDecoder.decode(tile)
        val road = features.single { it.layer == "roads" }
        assertEquals(3, road.rings.single().size)
        val projected = road.rings.single().map { MvtDecoder.project(road.extent, it, bounds) }
        assertTrue(projected[1].lon > projected[0].lon)
        assertTrue(projected[2].lat < projected[1].lat)
        val place = features.single { it.layer == "pois" }
        assertEquals("Clinic", place.properties["name"])

        val gzipped = PmTiles.gzip(tile)
        val tileId = PmTiles.zxyToTileId(14, xy.first, xy.second)
        val box = LonLatBounds(
            bounds.minLongitude - 0.2,
            bounds.minLatitude - 0.2,
            bounds.maxLongitude + 0.2,
            bounds.maxLatitude + 0.2,
        )
        val file = Files.createTempFile("ark-road", ".pmtiles").toFile()
        try {
            file.outputStream().use { output ->
                PmTiles.writeArchive(
                    spans = listOf(TileSpan(tileId, 1, 0L, gzipped.size)),
                    readTile = { _, _ -> gzipped },
                    bounds = box,
                    metadata = PmTiles.defaultMetadata(),
                    tileCompression = PmTiles.COMPRESSION_GZIP,
                    output = output,
                )
            }
            val segments = ArrayList<com.example.arkmobile.map.RoadSegment>()
            val places = ArrayList<PlaceRecord>()
            RoadArchive.scan(file, onSegment = { segments += it }, onPlace = { places += it })
            assertTrue(segments.isNotEmpty())
            assertTrue(places.any { it.name == "Clinic" })
            val from = segments.first().points.first()
            val to = segments.first().points.last()
            val route = RoadRouter.route(segments, from, to, TravelMode.DRIVE)
            assertNotNull(route)
            assertTrue(route!!.points.size >= 3)
            val straight = com.example.arkmobile.map.Geo.meters(from, to)
            assertTrue(route.meters > straight * 1.05)
        } finally {
            file.delete()
        }
    }

    @Test
    fun placeSearchSortsNearbyHospitalsByDistance() {
        val here = LonLat(0.0, 0.0)
        val places = listOf(
            PlaceRecord("Far Hospital", "hospital", 0.2, 0.2, "2 Main", "555-0100"),
            PlaceRecord("Near Hospital", "hospital", 0.01, 0.0, "1 Oak", "555-0199"),
            PlaceRecord("Market", "supermarket", 0.001, 0.0),
        )
        val found = PlaceQuery.search(places, "hosp", here, 10)
        assertEquals("Near Hospital", found.first().name)
        assertEquals("555-0199", found.first().phone)
        assertTrue(found.first().direction.isNotBlank())
        val help = PlaceQuery.nearby(places, here, setOf("hospital"), 10)
        assertEquals(listOf("Near Hospital", "Far Hospital"), help.map { it.name })
        assertTrue(help.first().distanceMeters < help.last().distanceMeters)
    }

    @Test
    fun elevationSizeIsTheMeasuredSumAndMissingTilesStayOut() {
        val full = Skadi.offer(
            listOf(Skadi.TileMeasure("N38W077", 4_373_989L), Skadi.TileMeasure("N38W078", 1_000L)),
        )
        assertEquals(4_374_989L, full.downloadBytes)
        assertTrue(full.skipped.isEmpty())
        val partial = Skadi.offer(
            listOf(Skadi.TileMeasure("N38W077", 4_373_989L), Skadi.TileMeasure("N70W100", null)),
        )
        assertEquals(4_373_989L, partial.downloadBytes)
        assertEquals(listOf("N70W100"), partial.skipped)
        val unknown = Skadi.offer(listOf(Skadi.TileMeasure("N70W100", null)))
        assertNull(unknown.downloadBytes)
        val text = Skadi.describeOffer(unknown, 1_000L, 0L) { "$it bytes" }
        assertTrue(text.contains("Download size: unavailable"))
        assertTrue(text.contains("cannot start"))
        val known = Skadi.describeOffer(partial, 20_000_000L, 4_373_989L) { "$it bytes" }
        assertTrue(known.contains("4373989 bytes"))
        assertTrue(known.contains("N70W100"))
        assertTrue(known.contains("Size unavailable"))
        assertTrue(Skadi.remainingBytes(20_000_000L, 4_373_989L, 4_373_989L) < 20_000_000L)
        assertTrue(Skadi.isCompleteHgt(Skadi.UNCOMPRESSED_BYTES))
        assertTrue(!Skadi.etagIsMd5("\"abc-1\""))
        assertTrue(Skadi.etagIsMd5("\"0123456789abcdef0123456789abcdef\""))
    }

    @Test
    fun skadiCellsCoverInstalledBoundsAndNorthernNames() {
        val cells = Skadi.cellsCovering(
            listOf(LonLatBounds(-77.4, 38.2, -76.2, 39.1)),
        )
        assertEquals(
            setOf("N38W078", "N38W077", "N39W078", "N39W077"),
            cells.map { it.name }.toSet(),
        )
        val sample = cells.single { it.name == "N38W077" }
        assertEquals("N38", sample.folder)
        assertTrue(sample.url.endsWith("/skadi/N38/N38W077.hgt.gz"))
        val north = Skadi.Cell(70, -100)
        assertEquals("N70W100", north.name)
    }

    @Test
    fun hillshadeAndContoursComeFromTheHeightGrid() {
        val flat = IntArray(25) { 10 }
        val flatGrid = Skadi.Grid(5, 5, 0.0, 0.0, 0.01, flat)
        val flatShade = Skadi.hillshadeArgb(flatGrid).filter { it != 0 }.distinct()
        assertEquals(1, flatShade.size)
        val ramp = IntArray(25) { index ->
            val x = index % 5
            val y = index / 5
            80 - ((x - 2) * (x - 2) + (y - 2) * (y - 2)) * 12
        }
        val rampGrid = Skadi.Grid(5, 5, 0.0, 0.0, 0.01, ramp)
        val rampShade = Skadi.hillshadeArgb(rampGrid).filter { it != 0 }.distinct()
        assertTrue(rampShade.size > 1)
        val bump = IntArray(9)
        bump[4] = 30
        val lines = Skadi.contours(Skadi.Grid(3, 3, 0.0, 0.0, 1.0, bump), 10)
        assertTrue(lines.isNotEmpty())
        val raw = ByteArrayOutputStream()
        val values = intArrayOf(1, -2, 3, 4, 5, 6, 7, 8, 9)
        for (value in values) {
            val unsigned = if (value < 0) value + 65536 else value
            raw.write(unsigned shr 8)
            raw.write(unsigned and 0xFF)
        }
        val sampled = Skadi.sample(ByteArrayInputStream(raw.toByteArray()), 3, 2)
        assertEquals(1, sampled[0])
        assertEquals(3, sampled[1])
        assertEquals(7, sampled[2])
        assertEquals(9, sampled[3])
    }

    @Test
    fun pointBlobRoundTrips() {
        val points = listOf(LonLat(-76.5, 39.25), LonLat(-76.4, 39.3))
        assertEquals(points, PointBlob.decode(PointBlob.encode(points)))
        val simplified = RoadRouter.simplify(
            listOf(LonLat(0.0, 0.0), LonLat(0.0, 0.00001), LonLat(0.0, 0.01), LonLat(0.01, 0.01)),
            12.0,
        )
        assertTrue(simplified.any { abs(it.lat - 0.01) < 1e-6 && abs(it.lon) < 1e-6 })
        assertEquals(LonLat(0.01, 0.01), simplified.last())
    }

    private fun road(from: LonLat, to: LonLat, name: String): RoadSegment {
        return RoadSegment(listOf(from, to), "minor_road", "residential", name, 0)
    }

    private fun sampleTile(): ByteArray {
        val geometry = packed(
            9, zigzag(100), zigzag(100),
            18, zigzag(1500), zigzag(0), zigzag(0), zigzag(1200),
        )
        val tags = packed(0, 0, 1, 1, 2, 2)
        val feature = message(
            bytesField(2, tags),
            varField(3, 2),
            bytesField(4, geometry),
        )
        val placeGeometry = packed(9, zigzag(200), zigzag(200))
        val placeTags = packed(0, 0, 1, 1)
        val place = message(
            bytesField(2, placeTags),
            varField(3, 1),
            bytesField(4, placeGeometry),
        )
        val roads = message(
            strField(1, "roads"),
            strField(3, "name"),
            strField(3, "kind"),
            strField(3, "kind_detail"),
            bytesField(4, strValue("Oak")),
            bytesField(4, strValue("minor_road")),
            bytesField(4, strValue("residential")),
            varField(5, 4096),
            bytesField(2, feature),
        )
        val pois = message(
            strField(1, "pois"),
            strField(3, "name"),
            strField(3, "kind"),
            bytesField(4, strValue("Clinic")),
            bytesField(4, strValue("clinic")),
            varField(5, 4096),
            bytesField(2, place),
        )
        return message(bytesField(3, roads), bytesField(3, pois))
    }

    private fun zigzag(value: Int): Int = value shl 1

    private fun packed(vararg values: Int): ByteArray {
        val out = ByteArrayOutputStream()
        for (value in values) writeVarint(out, value.toLong())
        return out.toByteArray()
    }

    private fun message(vararg parts: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        parts.forEach { out.write(it) }
        return out.toByteArray()
    }

    private fun strField(field: Int, text: String): ByteArray = bytesField(field, text.toByteArray(Charsets.UTF_8))

    private fun strValue(text: String): ByteArray = bytesField(1, text.toByteArray(Charsets.UTF_8))

    private fun bytesField(field: Int, payload: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        writeVarint(out, ((field shl 3) or 2).toLong())
        writeVarint(out, payload.size.toLong())
        out.write(payload)
        return out.toByteArray()
    }

    private fun varField(field: Int, value: Long): ByteArray {
        val out = ByteArrayOutputStream()
        writeVarint(out, (field shl 3).toLong())
        writeVarint(out, value)
        return out.toByteArray()
    }

    private fun writeVarint(out: ByteArrayOutputStream, value: Long) {
        var rest = value
        while (rest and 0x7FL.inv() != 0L) {
            out.write(((rest and 0x7F) or 0x80).toInt())
            rest = rest ushr 7
        }
        out.write((rest and 0x7F).toInt())
    }
}
