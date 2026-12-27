package com.example.arkmobile.ai.agent

import java.util.Locale
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

/** A saved pin the map card can name. The router matches titles; ids keep a later choice on the same pin. */
data class MapPinRef(
    val id: String,
    val title: String,
    val latitude: Double,
    val longitude: Double,
)

/** A location fix the phone already has. Absent means the card must not invent a place. */
data class MapFix(
    val latitude: Double,
    val longitude: Double,
)

/**
 * One chat reply for a map question. Facts come from [MapPinRef] and [MapFix].
 * [showMapButton] with null coordinates opens the map without moving it.
 */
data class MapCard(
    val text: String,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val distanceMeters: Double? = null,
    val choices: List<String> = emptyList(),
    val choicePinIds: List<String> = emptyList(),
    val showMapButton: Boolean = false,
)

/**
 * Builds a map reply from a router decision and the pins the caller loaded.
 * No database, location request, or model.
 */
object MapCards {

    const val EARTH_RADIUS_METERS = 6_371_000.0

    fun build(
        decision: AgentDecision,
        pins: List<MapPinRef>,
        fix: MapFix?,
        previousPinIds: List<String> = emptyList(),
    ): MapCard {
        return when (decision.mapAction) {
            MapAction.WHERE_AM_I -> whereAmI(fix)
            MapAction.SAVED_PIN -> fromTitles(decision.pinMatches, decision.pinQuery, pins, fix)
            MapAction.CHOICE -> fromChoice(decision, pins, fix, previousPinIds)
            MapAction.PREVIOUS -> fromPrevious(decision, pins, fix, previousPinIds)
            null -> whereAmI(null)
        }
    }

    fun distanceMeters(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double): Double {
        val lat1 = Math.toRadians(fromLat)
        val lat2 = Math.toRadians(toLat)
        val dLat = lat2 - lat1
        val dLon = Math.toRadians(toLon - fromLon)
        val h = sin(dLat / 2).pow(2) + cos(lat1) * cos(lat2) * sin(dLon / 2).pow(2)
        return 2 * EARTH_RADIUS_METERS * asin(sqrt(h.coerceIn(0.0, 1.0)))
    }

    private fun whereAmI(fix: MapFix?): MapCard {
        if (fix == null) {
            return MapCard(text = "Location is unavailable.", showMapButton = true)
        }
        return MapCard(
            text = "Here\n${coordinates(fix.latitude, fix.longitude)}",
            latitude = fix.latitude,
            longitude = fix.longitude,
            showMapButton = true,
        )
    }

    private fun fromChoice(
        decision: AgentDecision,
        pins: List<MapPinRef>,
        fix: MapFix?,
        previousPinIds: List<String>,
    ): MapCard {
        val index = decision.choiceIndex
        if (index != null && index in previousPinIds.indices) {
            val pin = pins.firstOrNull { it.id == previousPinIds[index] }
            if (pin != null) return pinCard(pin, fix)
        }
        return fromTitles(decision.pinMatches, decision.pinQuery, pins, fix)
    }

    private fun fromPrevious(
        decision: AgentDecision,
        pins: List<MapPinRef>,
        fix: MapFix?,
        previousPinIds: List<String>,
    ): MapCard {
        val pin = previousPinIds.lastOrNull()?.let { id -> pins.firstOrNull { it.id == id } }
        if (pin != null) return pinCard(pin, fix)
        return fromTitles(decision.pinMatches, decision.pinQuery, pins, fix)
    }

    private fun fromTitles(
        titles: List<String>,
        query: String,
        pins: List<MapPinRef>,
        fix: MapFix?,
    ): MapCard {
        val matched = resolveTitles(titles, pins)
        return when {
            matched.isEmpty() -> missing(query, pins)
            matched.size == 1 -> pinCard(matched.first(), fix)
            else -> chooser(matched)
        }
    }

    private fun resolveTitles(titles: List<String>, pins: List<MapPinRef>): List<MapPinRef> {
        val remaining = pins.toMutableList()
        val found = ArrayList<MapPinRef>(titles.size)
        for (title in titles) {
            val index = remaining.indexOfFirst { it.title == title }
            if (index >= 0) found += remaining.removeAt(index)
        }
        return found
    }

    private fun pinCard(pin: MapPinRef, fix: MapFix?): MapCard {
        val distance = fix?.let {
            distanceMeters(it.latitude, it.longitude, pin.latitude, pin.longitude)
        }
        val lines = mutableListOf(pin.title, coordinates(pin.latitude, pin.longitude))
        if (distance != null) lines += "Straight line: ${distance.roundToLong()} m"
        return MapCard(
            text = lines.joinToString("\n"),
            latitude = pin.latitude,
            longitude = pin.longitude,
            distanceMeters = distance,
            choices = listOf(pin.title),
            choicePinIds = listOf(pin.id),
            showMapButton = true,
        )
    }

    private fun chooser(pins: List<MapPinRef>): MapCard {
        val lines = ArrayList<String>(pins.size + 1)
        lines += "Which pin?"
        pins.forEachIndexed { index, pin -> lines += "${index + 1}. ${pin.title}" }
        return MapCard(
            text = lines.joinToString("\n"),
            choices = pins.map { it.title },
            choicePinIds = pins.map { it.id },
        )
    }

    private fun missing(query: String, pins: List<MapPinRef>): MapCard {
        val name = query.ifBlank { "That pin" }
        val lines = mutableListOf("\"$name\" is not a saved pin.")
        if (pins.isNotEmpty()) {
            lines += "Saved pins:"
            pins.forEachIndexed { index, pin -> lines += "${index + 1}. ${pin.title}" }
        }
        return MapCard(
            text = lines.joinToString("\n"),
            choices = pins.map { it.title },
            choicePinIds = pins.map { it.id },
        )
    }

    private fun coordinates(latitude: Double, longitude: Double): String {
        return String.format(Locale.US, "%.5f, %.5f", latitude, longitude)
    }
}