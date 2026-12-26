package com.example.arkmobile.map

import java.util.PriorityQueue
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToLong

/**
 * A* on road vertices already stored in a Protomaps extract.
 * A missing path is null. This does not draw a straight line between the endpoints.
 */
internal object RoadRouter {
    const val SNAP_METERS = 75.0
    const val OFF_ROUTE_METERS = 75.0
    // About 5.6 m. Tile edges are clipped independently, so exact 1e-5 degree keys
    // leave the road network in disconnected islands. This grid joins those cuts.
    private const val SCALE = 20_000.0
    private const val MAX_EXPAND = 400_000
    private const val JOIN_METERS = 12.0
    private const val JOIN_CELL = 0.002

    fun allows(mode: TravelMode, segment: RoadSegment): Boolean {
        val kind = segment.kind.lowercase()
        val detail = segment.kindDetail.lowercase()
        if (kind == "rail" || detail.contains("rail")) return false
        val motorway = kind == "highway" || detail == "motorway" || detail == "motorway_link"
        val steps = detail == "steps"
        val footOnly = detail in FOOT_ONLY || (kind == "path" && detail.isEmpty()) || detail == "cycleway"
        return when (mode) {
            TravelMode.DRIVE -> !footOnly && !steps && (
                kind == "highway" || kind == "major_road" || kind == "minor_road" ||
                    detail == "track" || detail == "service"
                )
            TravelMode.WALK -> !motorway && !steps
            TravelMode.BICYCLE -> !motorway && !steps
        }
    }

    fun route(segments: List<RoadSegment>, from: LonLat, to: LonLat, mode: TravelMode): RouteResult? {
        val graph = Graph()
        for (segment in segments) {
            if (segment.points.size < 2 || !allows(mode, segment)) continue
            addSegment(graph, segment, mode)
        }
        if (graph.at.isEmpty()) return null
        joinCrossings(graph)
        val start = graph.nearest(from, SNAP_METERS)
        val goal = graph.nearest(to, SNAP_METERS)
        if (start == null || goal == null) return null
        if (start == goal) {
            val point = graph.at.getValue(start)
            return RouteResult(
                points = listOf(point),
                legNames = emptyList(),
                meters = 0.0,
                seconds = 0.0,
                maneuvers = listOf(Maneuver(0, 0.0, "Arrive", 0.0)),
            )
        }
        val path = astar(graph, start, goal, mode)
        if (path == null) return null
        return assemble(graph, path)
    }

    fun progress(route: RouteResult, at: LonLat): RouteProgress {
        val points = route.points
        if (points.isEmpty()) {
            return RouteProgress(0.0, 0.0, 0.0, 0.0, "Arrive", 0.0, 0, 0.0, true)
        }
        if (points.size == 1) {
            val away = Geo.meters(at, points[0])
            return RouteProgress(away, 0.0, 0.0, 0.0, "Arrive", 0.0, 0, 0.0, away > OFF_ROUTE_METERS)
        }
        var traveledBefore = 0.0
        var bestDistance = Double.POSITIVE_INFINITY
        var bestTraveled = 0.0
        var bestBearing = Geo.bearingDegrees(points[0], points[1])
        for (index in 0 until points.lastIndex) {
            val start = points[index]
            val end = points[index + 1]
            val leg = Geo.meters(start, end)
            val along = alongSegment(at, start, end, leg)
            val closest = pointAlong(start, end, if (leg <= 0.5) 0.0 else along / leg)
            val away = Geo.meters(at, closest)
            if (away < bestDistance) {
                bestDistance = away
                bestTraveled = traveledBefore + along
                bestBearing = Geo.bearingDegrees(start, end)
            }
            traveledBefore += leg
        }
        val remaining = (route.meters - bestTraveled).coerceAtLeast(0.0)
        val fraction = if (route.meters <= 1.0) 0.0 else remaining / route.meters
        val next = route.maneuvers.firstOrNull { it.distanceMeters > bestTraveled + 8.0 }
            ?: route.maneuvers.lastOrNull()
        val nextIndex = if (next == null) 0 else route.maneuvers.indexOf(next)
        val distanceToNext = if (next == null) remaining else (next.distanceMeters - bestTraveled).coerceAtLeast(0.0)
        return RouteProgress(
            distanceToRouteMeters = bestDistance,
            traveledMeters = bestTraveled,
            remainingMeters = remaining,
            remainingSeconds = route.seconds * fraction,
            nextInstruction = next?.instruction ?: "Arrive",
            distanceToNextMeters = distanceToNext,
            maneuverIndex = nextIndex,
            upcomingBearing = next?.bearingDegrees ?: bestBearing,
            offRoute = bestDistance > OFF_ROUTE_METERS,
        )
    }

    fun simplify(points: List<LonLat>, minMeters: Double): List<LonLat> {
        if (points.size < 3) return points
        val kept = ArrayList<LonLat>(points.size)
        kept += points.first()
        var last = points.first()
        for (index in 1 until points.lastIndex) {
            if (Geo.meters(last, points[index]) >= minMeters) {
                kept += points[index]
                last = points[index]
            }
        }
        val end = points.last()
        if (Geo.meters(kept.last(), end) > 0.5) kept += end
        return kept
    }

    private fun addSegment(graph: Graph, segment: RoadSegment, mode: TravelMode) {
        val points = segment.points
        val speed = speedMps(mode, segment)
        for (index in 0 until points.lastIndex) {
            val from = points[index]
            val to = points[index + 1]
            val length = Geo.meters(from, to)
            if (length < 0.5) continue
            val a = pack(from)
            val b = pack(to)
            if (a == b) continue
            graph.at.putIfAbsent(a, unpack(a))
            graph.at.putIfAbsent(b, unpack(b))
            val seconds = length / speed
            if (segment.oneway >= 0) graph.add(a, b, length, seconds, segment.name)
            if (segment.oneway <= 0) graph.add(b, a, length, seconds, segment.name)
        }
    }

    /**
     * Tile clips and the 12 m simplify step leave roads that cross, or that stop a few
     * meters short of each other, as separate components. This splices those roads.
     * A bridge over another road is also spliced, because the stored lines have no bridge flag.
     * Roads farther apart than [JOIN_METERS] stay separate, so a parallel street is not a shortcut.
     */
    private fun joinCrossings(graph: Graph) {
        val links = ArrayList<Link>()
        val indexOf = HashMap<EndKey, Int>()
        for ((from, edges) in graph.out) {
            for (edge in edges) {
                if (from == edge.to || edge.meters < 0.5) continue
                val swapped = from > edge.to
                val a = if (swapped) edge.to else from
                val b = if (swapped) from else edge.to
                val key = EndKey(a, b)
                val existing = indexOf[key]
                if (existing == null) {
                    indexOf[key] = links.size
                    links += Link(
                        a = a,
                        b = b,
                        name = edge.name,
                        aToB = !swapped,
                        bToA = swapped,
                        meters = edge.meters,
                        seconds = edge.seconds,
                    )
                } else {
                    val link = links[existing]
                    if (swapped) link.bToA = true else link.aToB = true
                    if (link.name.isBlank() && edge.name.isNotBlank()) link.name = edge.name
                    if (edge.meters > link.meters) {
                        link.meters = edge.meters
                        link.seconds = edge.seconds
                    }
                }
            }
        }
        if (links.isEmpty()) return
        val buckets = HashMap<Long, ArrayList<Int>>()
        for (index in links.indices) {
            val link = links[index]
            for (cell in cellsOf(graph.at.getValue(link.a), graph.at.getValue(link.b))) {
                buckets.getOrPut(cell) { ArrayList() }.add(index)
            }
        }
        val cuts = Array(links.size) { ArrayList<Cut>() }
        val seen = HashSet<Long>()
        for (bucket in buckets.values) {
            if (bucket.size > 2_500) continue
            for (i in bucket.indices) {
                val left = bucket[i]
                for (j in i + 1 until bucket.size) {
                    val right = bucket[j]
                    if (left == right) continue
                    val lo = minOf(left, right)
                    val hi = maxOf(left, right)
                    if (!seen.add((lo.toLong() shl 32) or hi.toLong())) continue
                    val u = links[left]
                    val v = links[right]
                    if (u.a == v.a || u.a == v.b || u.b == v.a || u.b == v.b) continue
                    val hit = segmentCross(
                        graph.at.getValue(u.a),
                        graph.at.getValue(u.b),
                        graph.at.getValue(v.a),
                        graph.at.getValue(v.b),
                    ) ?: continue
                    val point = LonLat(
                        graph.at.getValue(u.a).lon + (graph.at.getValue(u.b).lon - graph.at.getValue(u.a).lon) * hit.first,
                        graph.at.getValue(u.a).lat + (graph.at.getValue(u.b).lat - graph.at.getValue(u.a).lat) * hit.first,
                    )
                    val id = pack(point)
                    if (id == u.a || id == u.b || id == v.a || id == v.b) continue
                    graph.at.putIfAbsent(id, unpack(id))
                    cuts[left] += Cut(hit.first, id)
                    cuts[right] += Cut(hit.second, id)
                }
            }
        }
        val degree = HashMap<Long, Int>(links.size)
        for (link in links) {
            degree[link.a] = (degree[link.a] ?: 0) + 1
            degree[link.b] = (degree[link.b] ?: 0) + 1
        }
        for ((node, where) in graph.at) {
            // A through-vertex is already on a road. Joining every one of those to a
            // parallel copy makes a ladder and spends tens of seconds. Dead ends are
            // the tile clips and side streets that actually need a connection.
            if ((degree[node] ?: 0) != 1) continue
            val cx = floor(where.lon / JOIN_CELL).toLong()
            val cy = floor(where.lat / JOIN_CELL).toLong()
            var best = -1
            var bestDistance = JOIN_METERS
            var bestT = 0.0
            for (dy in -1..1) {
                for (dx in -1..1) {
                    val hits = buckets[packCell(cx + dx, cy + dy)] ?: continue
                    for (index in hits) {
                        val link = links[index]
                        if (link.a == node || link.b == node) continue
                        val along = paramAndDistance(
                            where,
                            graph.at.getValue(link.a),
                            graph.at.getValue(link.b),
                        )
                        if (along.second < bestDistance) {
                            bestDistance = along.second
                            best = index
                            bestT = along.first
                        }
                    }
                }
            }
            if (best < 0) continue
            val link = links[best]
            val start = graph.at.getValue(link.a)
            val end = graph.at.getValue(link.b)
            when {
                fastMeters(where, start) <= JOIN_METERS -> addGap(graph, node, link.a, link, true)
                fastMeters(where, end) <= JOIN_METERS -> addGap(graph, node, link.b, link, false)
                else -> cuts[best] += Cut(bestT.coerceIn(0.0, 1.0), node)
            }
        }
        for (index in links.indices) {
            if (cuts[index].isNotEmpty()) emitChain(graph, links[index], cuts[index])
        }
    }

    private fun addGap(graph: Graph, node: Long, endpoint: Long, link: Link, endpointIsA: Boolean) {
        if (node == endpoint) return
        val meters = Geo.meters(graph.at.getValue(node), graph.at.getValue(endpoint))
        if (meters < 0.5 || meters > JOIN_METERS) return
        val seconds = meters * pace(link)
        val nodeToEndpoint = if (endpointIsA) link.aToB else link.bToA
        val endpointToNode = if (endpointIsA) link.bToA else link.aToB
        if (nodeToEndpoint) graph.add(node, endpoint, meters, seconds, link.name)
        if (endpointToNode) graph.add(endpoint, node, meters, seconds, link.name)
    }

    private fun emitChain(graph: Graph, link: Link, cuts: List<Cut>) {
        val ordered = cuts
            .filter { it.node != link.a && it.node != link.b && it.t > 0.0 && it.t < 1.0 }
            .sortedBy { it.t }
            .distinctBy { it.node }
        if (ordered.isEmpty()) return
        val nodes = ArrayList<Long>(ordered.size + 2)
        val fractions = ArrayList<Double>(ordered.size + 2)
        nodes += link.a
        fractions += 0.0
        for (cut in ordered) {
            nodes += cut.node
            fractions += cut.t
        }
        nodes += link.b
        fractions += 1.0
        val step = pace(link)
        for (index in 0 until nodes.lastIndex) {
            val from = nodes[index]
            val to = nodes[index + 1]
            if (from == to) continue
            val fraction = (fractions[index + 1] - fractions[index]).coerceAtLeast(0.0)
            val along = maxOf(link.meters * fraction, Geo.meters(graph.at.getValue(from), graph.at.getValue(to)), 0.5)
            val seconds = along * step
            if (link.aToB) graph.add(from, to, along, seconds, link.name)
            if (link.bToA) graph.add(to, from, along, seconds, link.name)
        }
    }

    private fun pace(link: Link): Double = if (link.meters > 0.5) link.seconds / link.meters else 0.125

    private fun cellsOf(a: LonLat, b: LonLat): List<Long> {
        val x0 = floor(a.lon / JOIN_CELL).toLong()
        val y0 = floor(a.lat / JOIN_CELL).toLong()
        val x1 = floor(b.lon / JOIN_CELL).toLong()
        val y1 = floor(b.lat / JOIN_CELL).toLong()
        val steps = maxOf(abs(x1 - x0), abs(y1 - y0), 0L)
        if (steps == 0L) return listOf(packCell(x0, y0))
        val cells = ArrayList<Long>(steps.toInt() + 1)
        var previous = Long.MIN_VALUE
        for (step in 0L..steps) {
            val x = x0 + (x1 - x0) * step / steps
            val y = y0 + (y1 - y0) * step / steps
            val cell = packCell(x, y)
            if (cell != previous) {
                cells += cell
                previous = cell
            }
        }
        return cells
    }

    private fun packCell(x: Long, y: Long): Long = (y shl 32) or (x and 0xffffffffL)

    private fun paramAndDistance(point: LonLat, start: LonLat, end: LonLat): Pair<Double, Double> {
        val vx = end.lon - start.lon
        val vy = end.lat - start.lat
        val length2 = vx * vx + vy * vy
        if (length2 <= 1e-18) return 0.0 to Geo.meters(point, start)
        val t = (((point.lon - start.lon) * vx + (point.lat - start.lat) * vy) / length2).coerceIn(0.0, 1.0)
        val closest = LonLat(start.lon + vx * t, start.lat + vy * t)
        return t to fastMeters(point, closest)
    }

    private fun fastMeters(a: LonLat, b: LonLat): Double {
        val lat = (a.lat + b.lat) * 0.008726646259971648
        val x = (a.lon - b.lon) * 111_320.0 * kotlin.math.cos(lat)
        val y = (a.lat - b.lat) * 110_540.0
        return kotlin.math.sqrt(x * x + y * y)
    }

    /** Interior crossing as fractions along each segment. Parallel lines and shared ends are null. */
    private fun segmentCross(a: LonLat, b: LonLat, c: LonLat, d: LonLat): Pair<Double, Double>? {
        val rx = b.lon - a.lon
        val ry = b.lat - a.lat
        val sx = d.lon - c.lon
        val sy = d.lat - c.lat
        val den = rx * sy - ry * sx
        if (abs(den) < 1e-18) return null
        val qpx = c.lon - a.lon
        val qpy = c.lat - a.lat
        val t = (qpx * sy - qpy * sx) / den
        val u = (qpx * ry - qpy * rx) / den
        if (t <= 1e-4 || t >= 1.0 - 1e-4 || u <= 1e-4 || u >= 1.0 - 1e-4) return null
        return t to u
    }

    private fun astar(graph: Graph, start: Long, goal: Long, mode: TravelMode): List<Step>? {
        val maxSpeed = when (mode) {
            TravelMode.DRIVE -> 30.0
            TravelMode.BICYCLE -> 8.0
            TravelMode.WALK -> 1.6
        }
        val goalAt = graph.at.getValue(goal)
        val gScore = HashMap<Long, Double>()
        val previous = HashMap<Long, Step>()
        val heap = PriorityQueue<NodeScore>(compareBy { it.score })
        gScore[start] = 0.0
        heap.add(NodeScore(start, heuristic(graph.at.getValue(start), goalAt, maxSpeed)))
        var expanded = 0
        while (heap.isNotEmpty()) {
            val popped = heap.poll() ?: continue
            val node = popped.id
            val g = gScore[node] ?: continue
            if (popped.score > g + heuristic(graph.at.getValue(node), goalAt, maxSpeed) + 0.5) continue
            if (node == goal) return reconstruct(previous, start, goal)
            if (++expanded > MAX_EXPAND) return null
            for (edge in graph.out[node].orEmpty()) {
                val next = g + edge.seconds
                if (next + 1e-6 < (gScore[edge.to] ?: Double.POSITIVE_INFINITY)) {
                    gScore[edge.to] = next
                    previous[edge.to] = Step(node, edge.meters, edge.seconds, edge.name)
                    val estimate = next + heuristic(graph.at.getValue(edge.to), goalAt, maxSpeed)
                    heap.add(NodeScore(edge.to, estimate))
                }
            }
        }
        return null
    }

    private fun reconstruct(previous: Map<Long, Step>, start: Long, goal: Long): List<Step> {
        val reversed = ArrayList<Step>()
        var cursor = goal
        while (cursor != start) {
            val step = previous[cursor] ?: return emptyList()
            reversed += step.copy(to = cursor)
            cursor = step.from
        }
        reversed.reverse()
        return reversed
    }

    private fun assemble(graph: Graph, steps: List<Step>): RouteResult? {
        if (steps.isEmpty()) return null
        val points = ArrayList<LonLat>()
        val names = ArrayList<String>()
        points += graph.at.getValue(steps.first().from)
        var meters = 0.0
        var seconds = 0.0
        for (step in steps) {
            points += graph.at.getValue(step.to)
            names += step.name
            meters += step.meters
            seconds += step.seconds
        }
        return RouteResult(points, names, meters, seconds, maneuvers(points, names))
    }

    private fun maneuvers(points: List<LonLat>, names: List<String>): List<Maneuver> {
        if (points.size < 2) return listOf(Maneuver(0, 0.0, "Arrive", 0.0))
        val out = ArrayList<Maneuver>()
        var distance = 0.0
        val firstBearing = Geo.bearingDegrees(points[0], points[1])
        out += Maneuver(0, 0.0, headInstruction(firstBearing, names.firstOrNull().orEmpty()), firstBearing)
        for (index in 1 until points.lastIndex) {
            val incoming = Geo.bearingDegrees(points[index - 1], points[index])
            val outgoing = Geo.bearingDegrees(points[index], points[index + 1])
            distance += Geo.meters(points[index - 1], points[index])
            val turn = turnDegrees(incoming, outgoing)
            val previousName = names.getOrNull(index - 1).orEmpty()
            val nextName = names.getOrNull(index).orEmpty()
            val nameChanged = nextName.isNotBlank() && !nextName.equals(previousName, ignoreCase = true)
            if (abs(turn) < 35.0 && !nameChanged) continue
            val instruction = if (abs(turn) < 35.0) {
                "Continue on ${label(nextName)}"
            } else {
                "${turnPhrase(turn)} onto ${label(nextName)}"
            }
            out += Maneuver(index, distance, instruction, outgoing)
        }
        val endDistance = Geo.polylineMeters(points)
        val lastBearing = Geo.bearingDegrees(points[points.lastIndex - 1], points.last())
        out += Maneuver(points.lastIndex, endDistance, "Arrive", lastBearing)
        return out
    }

    private fun headInstruction(bearing: Double, name: String): String {
        val road = if (name.isBlank()) "the road" else name
        return "Head ${MapNavigation.compassPoint(bearing)} on $road"
    }

    private fun label(name: String): String = if (name.isBlank()) "the road" else name

    private fun turnPhrase(turn: Double): String {
        val magnitude = abs(turn)
        val side = if (turn > 0) "right" else "left"
        return when {
            magnitude >= 150.0 -> "Make a U-turn"
            magnitude >= 70.0 -> "Turn $side"
            else -> "Bear $side"
        }
    }

    private fun turnDegrees(from: Double, to: Double): Double = ((to - from + 540.0) % 360.0) - 180.0

    private fun heuristic(from: LonLat, to: LonLat, maxSpeed: Double): Double = Geo.meters(from, to) / maxSpeed

    private fun speedMps(mode: TravelMode, segment: RoadSegment): Double = when (mode) {
        TravelMode.WALK -> 1.3
        TravelMode.BICYCLE -> if (segment.kind == "path") 3.0 else 4.5
        TravelMode.DRIVE -> when (segment.kind) {
            "highway" -> 25.0
            "major_road" -> 16.0
            "minor_road" -> 11.0
            else -> 8.0
        }
    }

    private fun alongSegment(point: LonLat, start: LonLat, end: LonLat, legMeters: Double): Double {
        if (legMeters <= 0.5) return 0.0
        val vx = end.lon - start.lon
        val vy = end.lat - start.lat
        val length2 = vx * vx + vy * vy
        if (length2 <= 1e-18) return 0.0
        val t = (((point.lon - start.lon) * vx + (point.lat - start.lat) * vy) / length2).coerceIn(0.0, 1.0)
        return legMeters * t
    }

    private fun pointAlong(start: LonLat, end: LonLat, fraction: Double): LonLat {
        val t = fraction.coerceIn(0.0, 1.0)
        return LonLat(start.lon + (end.lon - start.lon) * t, start.lat + (end.lat - start.lat) * t)
    }

    private fun pack(point: LonLat): Long {
        val x = (point.lon * SCALE).roundToLong()
        val y = (point.lat * SCALE).roundToLong()
        return (y shl 32) or (x and 0xffffffffL)
    }

    private fun unpack(id: Long): LonLat {
        val x = (id shl 32) shr 32
        val y = id shr 32
        return LonLat(x / SCALE, y / SCALE)
    }

    private class Link(
        val a: Long,
        val b: Long,
        var name: String,
        var aToB: Boolean,
        var bToA: Boolean,
        var meters: Double,
        var seconds: Double,
    )

    private data class EndKey(val a: Long, val b: Long)
    private data class Cut(val t: Double, val node: Long)
    private data class Edge(val to: Long, val meters: Double, val seconds: Double, val name: String)
    private data class Step(val from: Long, val meters: Double, val seconds: Double, val name: String, val to: Long = 0L)
    private data class NodeScore(val id: Long, val score: Double)

    private class Graph {
        val at = HashMap<Long, LonLat>()
        val out = HashMap<Long, ArrayList<Edge>>()

        fun add(from: Long, to: Long, meters: Double, seconds: Double, name: String) {
            val list = out.getOrPut(from) { ArrayList() }
            val existing = list.indexOfFirst { it.to == to }
            if (existing >= 0) {
                if (seconds < list[existing].seconds) list[existing] = Edge(to, meters, seconds, name)
            } else {
                list += Edge(to, meters, seconds, name)
            }
        }

        fun nearest(point: LonLat, maxMeters: Double): Long? {
            var best: Long? = null
            var bestMeters = maxMeters
            for ((id, where) in at) {
                val distance = Geo.meters(point, where)
                if (distance <= bestMeters) {
                    bestMeters = distance
                    best = id
                }
            }
            return best
        }
    }

    private val FOOT_ONLY = setOf("footway", "pedestrian", "path", "corridor", "bridleway")
}
