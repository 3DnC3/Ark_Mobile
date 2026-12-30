package com.example.arkmobile.fieldtools.coords

import java.util.Locale
import kotlin.math.abs
import kotlin.math.round

data class LatLon(val latitude: Double, val longitude: Double)

object Coordinates {
    fun validate(latitude: Double, longitude: Double): String? {
        if (!latitude.isFinite() || !longitude.isFinite()) return "Enter a real number."
        if (abs(latitude) > 90.0) return "Latitude must be between 90\u00b0 S and 90\u00b0 N."
        if (abs(longitude) > 180.0) return "Longitude must be between 180\u00b0 W and 180\u00b0 E."
        return null
    }

    fun fromDecimal(latitude: Double, longitude: Double): LatLon? {
        if (validate(latitude, longitude) != null) return null
        return LatLon(latitude, longitude)
    }

    fun fromParts(
        latDeg: Double,
        latMin: Double,
        latSec: Double,
        latNorth: Boolean,
        lonDeg: Double,
        lonMin: Double,
        lonSec: Double,
        lonEast: Boolean,
    ): LatLon? {
        val lat = assemble(latDeg, latMin, latSec, latNorth, 90.0) ?: return null
        val lon = assemble(lonDeg, lonMin, lonSec, lonEast, 180.0) ?: return null
        return fromDecimal(lat, lon)
    }

    fun assemble(deg: Double, minutes: Double, seconds: Double, positive: Boolean, limit: Double): Double? {
        if (!deg.isFinite() || !minutes.isFinite() || !seconds.isFinite()) return null
        if (deg < 0 || minutes < 0 || seconds < 0 || minutes >= 60.0 || seconds >= 60.0) return null
        val value = deg + minutes / 60.0 + seconds / 3600.0
        if (value > limit + 1e-9) return null
        return if (positive) value else -value
    }

    fun formatMaps(point: LatLon): String =
        String.format(Locale.US, "%.6f, %.6f", point.latitude, point.longitude)

    fun formatDd(point: LatLon): String {
        val lat = String.format(Locale.US, "%.6f\u00b0 %s", abs(point.latitude), if (point.latitude >= 0) "N" else "S")
        val lon = String.format(Locale.US, "%.6f\u00b0 %s", abs(point.longitude), if (point.longitude >= 0) "E" else "W")
        return "$lat, $lon"
    }

    fun formatDdm(point: LatLon): String {
        val lat = splitDdm(point.latitude)
        val lon = splitDdm(point.longitude)
        return String.format(
            Locale.US,
            "%d\u00b0 %s' %s, %d\u00b0 %s' %s",
            lat.degrees,
            String.format(Locale.US, "%.3f", lat.minutes),
            if (point.latitude >= 0) "N" else "S",
            lon.degrees,
            String.format(Locale.US, "%.3f", lon.minutes),
            if (point.longitude >= 0) "E" else "W",
        )
    }

    fun formatDms(point: LatLon): String {
        val lat = splitDms(point.latitude)
        val lon = splitDms(point.longitude)
        return String.format(
            Locale.US,
            "%d\u00b0 %d' %s\" %s, %d\u00b0 %d' %s\" %s",
            lat.degrees,
            lat.minutes,
            String.format(Locale.US, "%.1f", lat.seconds),
            if (point.latitude >= 0) "N" else "S",
            lon.degrees,
            lon.minutes,
            String.format(Locale.US, "%.1f", lon.seconds),
            if (point.longitude >= 0) "E" else "W",
        )
    }

    data class DdmParts(val degrees: Int, val minutes: Double)
    data class DmsParts(val degrees: Int, val minutes: Int, val seconds: Double)

    fun splitDdm(value: Double): DdmParts {
        val dms = splitDms(value)
        var minutes = dms.minutes + dms.seconds / 60.0
        var degrees = dms.degrees
        if (minutes >= 59.9995) {
            minutes = 0.0
            degrees += 1
        }
        return DdmParts(degrees, minutes)
    }

    fun splitDms(value: Double): DmsParts {
        var total = round(abs(value) * 3600.0 * 10.0) / 10.0
        var degrees = (total / 3600.0).toInt()
        total -= degrees * 3600.0
        var minutes = (total / 60.0).toInt()
        var seconds = total - minutes * 60.0
        if (seconds >= 59.95) {
            seconds = 0.0
            minutes += 1
        }
        if (minutes >= 60) {
            minutes = 0
            degrees += 1
        }
        return DmsParts(degrees, minutes, seconds)
    }

    /** Accepts signed decimal degrees, or one DD / DDM / DMS pair with N/S and E/W. */
    fun parse(text: String): LatLon? {
        val clean = text.trim().replace(';', ',').replace("\u00b0", " ").replace("'", " ")
            .replace("\"", " ").replace("\u2032", " ").replace("\u2033", " ")
        if (clean.isEmpty()) return null
        val hemi = Regex("([NS])", RegexOption.IGNORE_CASE).find(clean)
        val hemiLon = Regex("([EW])", RegexOption.IGNORE_CASE).find(clean)
        if (hemi != null && hemiLon != null) {
            val latPart = clean.substring(0, hemi.range.last + 1)
            val lonPart = clean.substring(hemi.range.last + 1)
            val lat = parseAxis(latPart, true) ?: return null
            val lon = parseAxis(lonPart, false) ?: return null
            return fromDecimal(lat, lon)
        }
        val chunks = clean.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        if (chunks.size == 2) {
            val lat = parseAxis(chunks[0], true) ?: return null
            val lon = parseAxis(chunks[1], false) ?: return null
            return fromDecimal(lat, lon)
        }
        return null
    }

    private fun parseAxis(raw: String, latitude: Boolean): Double? {
        val letter = Regex("[NSEW]", RegexOption.IGNORE_CASE).find(raw)?.value?.uppercase()
        val numbers = Regex("[-+]?\\d+(?:[.,]\\d+)?").findAll(raw).map {
            it.value.replace(',', '.').toDoubleOrNull()
        }.toList()
        if (numbers.any { it == null }) return null
        val values = numbers.filterNotNull()
        if (values.isEmpty() || values.size > 3) return null
        val deg = values[0]
        val min = values.getOrElse(1) { 0.0 }
        val sec = values.getOrElse(2) { 0.0 }
        val positive = when (letter) {
            "N", "E" -> true
            "S", "W" -> false
            null -> deg >= 0
            else -> return null
        }
        if (letter == "N" || letter == "S") {
            if (!latitude) return null
        }
        if (letter == "E" || letter == "W") {
            if (latitude) return null
        }
        val unsignedDeg = abs(deg)
        return assemble(unsignedDeg, min, sec, positive, if (latitude) 90.0 else 180.0)
    }
}
