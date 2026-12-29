package com.example.arkmobile

import java.time.Instant
import java.time.ZoneId
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/**
 * Day, night, and brightness decisions for Display & Visibility.
 *
 * The clock path does not write preferences. A period change is reported once,
 * and a short delay ignores a boundary that flips back and forth.
 */
object DisplaySchedule {

    enum class ThemeMode {
        ALWAYS_LIGHT,
        ALWAYS_DARK,
        FOLLOW_SYSTEM,
        SUNRISE,
        SCHEDULE,
    }

    enum class Period { DAY, NIGHT }

    enum class NightAction { LIGHT, DARK, SYSTEM }

    const val PRESET_LOW = 0.25f
    const val PRESET_MEDIUM = 0.50f
    const val PRESET_HIGH = 1f
    const val DEFAULT_DAY_MINUTES = 7 * 60
    const val DEFAULT_NIGHT_MINUTES = 19 * 60
    const val DEFAULT_NIGHT_BRIGHTNESS = 0.35f
    const val MIN_TEXT_SCALE = 0.85f
    const val MAX_TEXT_SCALE = 1.30f

    /** Ignore an automatic flip that reverses again inside this window. */
    const val PERIOD_HOLD_MS = 20L * 60L * 1000L

    data class Decision(
        val night: NightAction,
        val period: Period?,
        val effectiveScreen: Float,
        val commit: Boolean,
        val clearHold: Boolean,
        val sunKnown: Boolean,
    )

    fun decide(
        mode: ThemeMode,
        screen: Float,
        dayLevel: Float,
        nightLevel: Float,
        manualHold: Boolean,
        dayStart: Int,
        nightStart: Int,
        storedPeriod: String?,
        periodChangedAt: Long,
        latitude: Double?,
        longitude: Double?,
        epochMillis: Long,
        zone: ZoneId,
        honorDelay: Boolean,
    ): Decision {
        val sun = if (latitude != null && longitude != null) {
            sunPeriod(latitude, longitude, epochMillis, zone)
        } else {
            null
        }
        val raw = when (mode) {
            ThemeMode.SUNRISE -> sun
            ThemeMode.SCHEDULE -> schedulePeriod(minuteOfDay(epochMillis, zone), dayStart, nightStart)
            else -> null
        }
        val stored = storedPeriod?.let { runCatching { Period.valueOf(it) }.getOrNull() }
        val delayed = honorDelay &&
            raw != null &&
            stored != null &&
            raw != stored &&
            epochMillis - periodChangedAt < PERIOD_HOLD_MS
        val period = when {
            raw == null -> null
            delayed -> stored
            else -> raw
        }
        val commit = raw != null && !delayed && stored != raw
        val clearHold = commit && stored != null && stored != raw
        val holdNow = if (clearHold) false else manualHold
        val night = when (mode) {
            ThemeMode.ALWAYS_LIGHT -> NightAction.LIGHT
            ThemeMode.ALWAYS_DARK -> NightAction.DARK
            ThemeMode.FOLLOW_SYSTEM -> NightAction.SYSTEM
            ThemeMode.SUNRISE -> when (period) {
                Period.DAY -> NightAction.LIGHT
                Period.NIGHT -> NightAction.DARK
                null -> NightAction.SYSTEM
            }
            ThemeMode.SCHEDULE -> when (period) {
                Period.NIGHT -> NightAction.DARK
                else -> NightAction.LIGHT
            }
        }
        return Decision(
            night = night,
            period = period,
            effectiveScreen = effectiveScreen(screen, dayLevel, nightLevel, holdNow, period),
            commit = commit,
            clearHold = clearHold,
            sunKnown = sun != null,
        )
    }

    fun effectiveScreen(
        screen: Float,
        dayLevel: Float,
        nightLevel: Float,
        manualHold: Boolean,
        period: Period?,
    ): Float {
        if (manualHold || period == null) return screen
        return if (period == Period.DAY) dayLevel else nightLevel
    }

    fun schedulePeriod(nowMinutes: Int, dayStart: Int, nightStart: Int): Period {
        val now = wrapMinutes(nowMinutes)
        val day = wrapMinutes(dayStart)
        val night = wrapMinutes(nightStart)
        if (day == night) return Period.DAY
        return if (day < night) {
            if (now in day until night) Period.DAY else Period.NIGHT
        } else if (now in night until day) {
            Period.NIGHT
        } else {
            Period.DAY
        }
    }

    fun scaledFont(systemScale: Float, userScale: Float): Float {
        val system = if (systemScale <= 0f) 1f else systemScale
        return (system * userScale.coerceIn(MIN_TEXT_SCALE, MAX_TEXT_SCALE)).coerceIn(0.8f, 1.7f)
    }

    fun minuteOfDay(epochMillis: Long, zone: ZoneId): Int {
        val time = Instant.ofEpochMilli(epochMillis).atZone(zone)
        return time.hour * 60 + time.minute
    }

    /**
     * Local sunrise and sunset minutes, or null when the sun does not cross
     * the horizon. This uses the last known coordinates. It does not request a fix.
     */
    fun sunPeriod(latitude: Double, longitude: Double, epochMillis: Long, zone: ZoneId): Period? {
        val events = sunEventsLocalMinutes(latitude, longitude, epochMillis, zone) ?: return null
        val now = minuteOfDay(epochMillis, zone).toDouble()
        val rise = events.first
        val set = events.second
        return if (rise <= set) {
            if (now in rise..set) Period.DAY else Period.NIGHT
        } else if (now >= rise || now <= set) {
            Period.DAY
        } else {
            Period.NIGHT
        }
    }

    internal fun sunEventsLocalMinutes(
        latitude: Double,
        longitude: Double,
        epochMillis: Long,
        zone: ZoneId,
    ): Pair<Double, Double>? {
        val date = Instant.ofEpochMilli(epochMillis).atZone(zone)
        val riseUtc = eventUtcHours(latitude, longitude, date.dayOfYear, rising = true) ?: return null
        val setUtc = eventUtcHours(latitude, longitude, date.dayOfYear, rising = false) ?: return null
        val offsetMinutes = date.offset.totalSeconds / 60.0
        return localMinutes(riseUtc * 60.0, offsetMinutes) to localMinutes(setUtc * 60.0, offsetMinutes)
    }

    private fun localMinutes(utcMinutes: Double, offsetMinutes: Double): Double {
        return wrap(utcMinutes + offsetMinutes, 1440.0)
    }

    /** Official sunrise or sunset as hours UTC. Null above the polar circle for that day. */
    private fun eventUtcHours(latitude: Double, longitude: Double, dayOfYear: Int, rising: Boolean): Double? {
        val zenith = 90.833
        val lngHour = longitude / 15.0
        val approxHour = if (rising) 6.0 else 18.0
        val t = dayOfYear + ((approxHour - lngHour) / 24.0)
        val mean = (0.9856 * t) - 3.289
        var longitudeEcliptic = mean + (1.916 * sinDeg(mean)) + (0.020 * sinDeg(2 * mean)) + 282.634
        longitudeEcliptic = wrap(longitudeEcliptic, 360.0)
        var rightAscension = atanDeg(0.91764 * tanDeg(longitudeEcliptic))
        rightAscension = wrap(rightAscension, 360.0)
        val longitudeQuadrant = floor(longitudeEcliptic / 90.0) * 90.0
        val ascensionQuadrant = floor(rightAscension / 90.0) * 90.0
        rightAscension = (rightAscension + (longitudeQuadrant - ascensionQuadrant)) / 15.0
        val sinDec = 0.39782 * sinDeg(longitudeEcliptic)
        val cosDec = cos(asin(sinDec.coerceIn(-1.0, 1.0)))
        val latitudeCos = cosDeg(latitude)
        if (kotlin.math.abs(cosDec * latitudeCos) < 1e-6) return null
        val cosHour = (cosDeg(zenith) - (sinDec * sinDeg(latitude))) / (cosDec * latitudeCos)
        if (cosHour > 1.0 || cosHour < -1.0) return null
        val hourAngle = if (rising) 360.0 - acosDeg(cosHour) else acosDeg(cosHour)
        var universal = (hourAngle / 15.0) + rightAscension - (0.06571 * t) - 6.622
        universal -= lngHour
        return wrap(universal, 24.0)
    }

    private fun wrapMinutes(minutes: Int): Int {
        val value = minutes % 1440
        return if (value < 0) value + 1440 else value
    }

    private fun wrap(value: Double, range: Double): Double {
        var result = value % range
        if (result < 0) result += range
        return result
    }

    private fun sinDeg(degrees: Double): Double = sin(degrees * PI / 180.0)
    private fun cosDeg(degrees: Double): Double = cos(degrees * PI / 180.0)
    private fun tanDeg(degrees: Double): Double = kotlin.math.tan(degrees * PI / 180.0)
    private fun atanDeg(value: Double): Double = atan(value) * 180.0 / PI
    private fun acosDeg(value: Double): Double = acos(value) * 180.0 / PI
}
