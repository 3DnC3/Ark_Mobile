package com.example.arkmobile.map

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Straight-line navigation on top of the map that is already downloaded.
 * The Protomaps file draws roads and trails. It is not a routing graph, so
 * this does not produce turn-by-turn directions or claim that a path is open,
 * legal, or safe.
 */
internal object MapNavigation {
    const val ROAD_ROUTING = false

    data class StraightLine(val meters: Double, val bearingDegrees: Double)

    fun straightLine(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double): StraightLine {
        val lat1 = Math.toRadians(fromLat)
        val lat2 = Math.toRadians(toLat)
        val dLat = lat2 - lat1
        val dLon = Math.toRadians(toLon - fromLon)
        val h = sin(dLat / 2) * sin(dLat / 2) + cos(lat1) * cos(lat2) * sin(dLon / 2) * sin(dLon / 2)
        val meters = 2 * 6_371_000.0 * kotlin.math.asin(sqrt(h))
        val y = sin(dLon) * cos(lat2)
        val x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(dLon)
        val bearing = (Math.toDegrees(atan2(y, x)) + 360.0) % 360.0
        return StraightLine(meters, bearing)
    }

    fun compassPoint(bearingDegrees: Double): String {
        val names = arrayOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
        val index = ((bearingDegrees + 22.5) / 45.0).toInt() % 8
        return names[index]
    }
}
