package com.example.arkmobile.map

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

internal data class LonLat(val lon: Double, val lat: Double)

internal enum class TravelMode {
    DRIVE,
    WALK,
    BICYCLE,
}

/**
 * One road line from the offline map. [oneway] is 1 forward, -1 reverse, 0 both.
 * A missing one-way flag stays 0. Nothing here invents a restriction the tile did not carry.
 */
internal data class RoadSegment(
    val points: List<LonLat>,
    val kind: String,
    val kindDetail: String,
    val name: String,
    val oneway: Int,
)

internal data class Maneuver(
    val pointIndex: Int,
    val distanceMeters: Double,
    val instruction: String,
    val bearingDegrees: Double,
)

internal data class RouteResult(
    val points: List<LonLat>,
    val legNames: List<String>,
    val meters: Double,
    val seconds: Double,
    val maneuvers: List<Maneuver>,
)

internal data class RouteProgress(
    val distanceToRouteMeters: Double,
    val traveledMeters: Double,
    val remainingMeters: Double,
    val remainingSeconds: Double,
    val nextInstruction: String,
    val distanceToNextMeters: Double,
    val maneuverIndex: Int,
    val upcomingBearing: Double,
    val offRoute: Boolean,
)

internal data class PlaceRecord(
    val name: String,
    val kind: String,
    val lat: Double,
    val lon: Double,
    val address: String = "",
    val phone: String = "",
)

internal data class PlaceHit(
    val name: String,
    val kind: String,
    val lat: Double,
    val lon: Double,
    val address: String,
    val phone: String,
    val distanceMeters: Double,
    val direction: String,
)

internal object Geo {
    const val EARTH_METERS = 6_371_000.0

    fun meters(a: LonLat, b: LonLat): Double {
        val lat1 = Math.toRadians(a.lat)
        val lat2 = Math.toRadians(b.lat)
        val dLat = lat2 - lat1
        val dLon = Math.toRadians(b.lon - a.lon)
        val h = sin(dLat / 2) * sin(dLat / 2) + cos(lat1) * cos(lat2) * sin(dLon / 2) * sin(dLon / 2)
        return 2 * EARTH_METERS * kotlin.math.asin(sqrt(h.coerceIn(0.0, 1.0)))
    }

    fun bearingDegrees(a: LonLat, b: LonLat): Double {
        val lat1 = Math.toRadians(a.lat)
        val lat2 = Math.toRadians(b.lat)
        val dLon = Math.toRadians(b.lon - a.lon)
        val y = sin(dLon) * cos(lat2)
        val x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(dLon)
        return (Math.toDegrees(atan2(y, x)) + 360.0) % 360.0
    }

    fun polylineMeters(points: List<LonLat>): Double {
        var total = 0.0
        for (index in 0 until points.lastIndex) total += meters(points[index], points[index + 1])
        return total
    }
}
