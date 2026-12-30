package com.example.arkmobile.fieldtools.sky

import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

data class AltAz(val altitudeDeg: Double, val azimuthDeg: Double)

data class ScreenPoint(val x: Float, val y: Float)

data class SkyAxes(val look: FloatArray, val right: FloatArray, val up: FloatArray)

object SkyMath {
    fun wrap360(deg: Double): Double {
        val m = deg % 360.0
        return if (m < 0) m + 360.0 else m
    }

    fun julianDate(utcMillis: Long): Double = utcMillis / 86_400_000.0 + 2_440_587.5

    /** Greenwich mean sidereal time in degrees. */
    fun gmstDegrees(jd: Double): Double {
        val t = (jd - 2_451_545.0) / 36_525.0
        val gmst = 280.46061837 +
            360.98564736629 * (jd - 2_451_545.0) +
            0.000387933 * t * t -
            t * t * t / 38_710_000.0
        return wrap360(gmst)
    }

    fun localSiderealDegrees(utcMillis: Long, longitudeDeg: Double): Double =
        wrap360(gmstDegrees(julianDate(utcMillis)) + longitudeDeg)

    /**
     * Altitude and azimuth. Azimuth is degrees from true north toward east.
     * Positions are approximate mean places for naked-eye finding, not a survey.
     */
    fun altAz(raHours: Double, decDeg: Double, latitudeDeg: Double, lstDeg: Double): AltAz {
        var haDeg = wrap360(lstDeg - raHours * 15.0)
        if (haDeg > 180.0) haDeg -= 360.0
        val ha = Math.toRadians(haDeg)
        val dec = Math.toRadians(decDeg)
        val lat = Math.toRadians(latitudeDeg)
        val sinAlt = sin(dec) * sin(lat) + cos(dec) * cos(lat) * cos(ha)
        val alt = asin(sinAlt.coerceIn(-1.0, 1.0))
        val north = sin(dec) * cos(lat) - cos(dec) * sin(lat) * cos(ha)
        val east = -cos(dec) * sin(ha)
        var az = Math.toDegrees(atan2(east, north))
        if (az < 0) az += 360.0
        return AltAz(Math.toDegrees(alt), az)
    }

    fun unitVector(altAz: AltAz): FloatArray {
        val az = Math.toRadians(altAz.azimuthDeg)
        val alt = Math.toRadians(altAz.altitudeDeg)
        return floatArrayOf(
            (cos(alt) * sin(az)).toFloat(),
            (cos(alt) * cos(az)).toFloat(),
            sin(alt).toFloat(),
        )
    }

    /**
     * Gnomonic projection. x is right, y is up, both about -1..1 inside the field of view.
     * Returns null when the star is behind the look direction or well outside the view.
     */
    fun project(star: FloatArray, axes: SkyAxes, fovDeg: Double): ScreenPoint? {
        val z = dot(star, axes.look)
        if (z <= 0.05f) return null
        val half = tan(Math.toRadians(fovDeg / 2.0)).toFloat()
        if (half <= 0f) return null
        val x = dot(star, axes.right) / z / half
        val y = dot(star, axes.up) / z / half
        if (kotlin.math.abs(x) > 1.35f || kotlin.math.abs(y) > 1.35f) return null
        return ScreenPoint(x, y)
    }

    /** Planisphere: x east, y north, 0 at the zenith and 1 at the horizon. */
    fun chartPoint(altitudeDeg: Double, azimuthDeg: Double): Pair<Float, Float>? {
        if (altitudeDeg < 0.0) return null
        val radius = ((90.0 - altitudeDeg) / 90.0).toFloat()
        val az = Math.toRadians(azimuthDeg)
        return (radius * sin(az)).toFloat() to (radius * cos(az)).toFloat()
    }

    fun dot(a: FloatArray, b: FloatArray): Float = a[0] * b[0] + a[1] * b[1] + a[2] * b[2]

    /**
     * Android rotation-matrix columns are device axes in east, north, up.
     * Look is out the back of the phone. [displayRotation] is Surface.ROTATION_*.
     */
    fun axesFromRotation(rotationMatrix: FloatArray, displayRotation: Int): SkyAxes {
        val remapped = FloatArray(9)
        val (axisX, axisY) = when (displayRotation) {
            1 -> 2 to 129
            2 -> 129 to 130
            3 -> 130 to 1
            else -> 1 to 2
        }
        val ok = android.hardware.SensorManager.remapCoordinateSystem(rotationMatrix, axisX, axisY, remapped)
        val m = if (ok) remapped else rotationMatrix
        fun axis(col: Int) = floatArrayOf(m[col], m[col + 3], m[col + 6])
        val towardUser = axis(2)
        return SkyAxes(
            look = floatArrayOf(-towardUser[0], -towardUser[1], -towardUser[2]),
            right = axis(0),
            up = axis(1),
        )
    }
}
