package com.example.arkmobile.fieldgauge

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.*

const val RAD = (Math.PI / 180).toFloat()

/** All angles in degrees. */
data class Tilt(
    val pitch: Float = 0f,  // flat: top edge up = +
    val roll: Float = 0f,   // flat: right edge up = +
    val plumb: Float = 0f,  // upright: top leans right = +
    val lean: Float = 0f,   // upright: screen tilts up/back = +
    val total: Float = 0f,  // total tilt from flat
    val gx: Float = 0f, val gy: Float = 0f, val gz: Float = 9.81f
)

data class Offsets(val p: Float, val r: Float, val v: Float)

class TiltSensor(ctx: Context) : SensorEventListener {
    private val sm = ctx.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val sensor = sm.getDefaultSensor(Sensor.TYPE_GRAVITY)
        ?: sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val prefs = ctx.getSharedPreferences("fieldgauge_calibration", Context.MODE_PRIVATE)
    private val g = FloatArray(3)
    private var started = false
    private val alpha = 0.12f // low-pass smoothing (lower = smoother, slower)

    private val _raw = MutableStateFlow(Tilt())
    val raw: StateFlow<Tilt> = _raw          // uncalibrated
    private val _tilt = MutableStateFlow(Tilt())
    val tilt: StateFlow<Tilt> = _tilt        // calibrated

    var off = Offsets(prefs.getFloat("p", 0f), prefs.getFloat("r", 0f), prefs.getFloat("v", 0f))
        private set

    fun setOffsets(o: Offsets) {
        off = o
        prefs.edit { putFloat("p", o.p); putFloat("r", o.r); putFloat("v", o.v) }
    }

    /** Camera-axis bias (degrees) measured against a known-flat surface; 0 = uncorrected. */
    var camZero by mutableFloatStateOf(prefs.getFloat("cam0", 0f))
        private set

    fun updateCamZero(v: Float) {
        camZero = v
        prefs.edit { putFloat("cam0", v) }
    }

    fun start() { sensor?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) } }
    fun stop() { sm.unregisterListener(this); started = false }

    override fun onAccuracyChanged(s: Sensor?, accuracy: Int) {}

    override fun onSensorChanged(e: SensorEvent) {
        if (!started) { e.values.copyInto(g, 0, 0, 3); started = true }
        for (i in 0..2) g[i] += alpha * (e.values[i] - g[i])
        val r = compute(g[0], g[1], g[2])
        _raw.value = r
        val p = r.pitch - off.p
        val ro = r.roll - off.r
        _tilt.value = r.copy(
            pitch = p, roll = ro, plumb = r.plumb - off.v,
            total = atan(sqrt(tan(p * RAD).pow(2) + tan(ro * RAD).pow(2))) / RAD
        )
    }

    private fun compute(x: Float, y: Float, z: Float): Tilt {
        val n = sqrt(x * x + y * y + z * z).coerceAtLeast(0.01f)
        return Tilt(
            pitch = atan2(y, sqrt(x * x + z * z)) / RAD,
            roll = atan2(x, sqrt(y * y + z * z)) / RAD,
            plumb = atan2(-x, y) / RAD,
            lean = atan2(z, sqrt(x * x + y * y)) / RAD,
            total = acos((z / n).coerceIn(-1f, 1f)) / RAD,
            gx = x, gy = y, gz = z
        )
    }

    /** Averages readings over [ms]. Returns null if the phone moved (std dev of checked axes > 0.4°). */
    suspend fun capture(
        calibrated: Boolean, ms: Long, axes: (Tilt) -> List<Float>,
        onProgress: ((Float) -> Unit)? = null,
    ): Tilt? {
        val src = if (calibrated) tilt else raw
        val s = mutableListOf<Tilt>()
        val startNs = System.nanoTime()
        withTimeoutOrNull(ms) {
            src.collect {
                s += it
                onProgress?.invoke(((System.nanoTime() - startNs) / 1_000_000.0 / ms).toFloat().coerceIn(0f, 1f))
            }
        }
        if (s.size < 5) return null
        for (i in axes(s[0]).indices) {
            val v = s.map { axes(it)[i] }
            val m = v.average()
            if (sqrt(v.sumOf { (it - m).pow(2) } / v.size) > 0.4) return null
        }
        fun avg(f: (Tilt) -> Float) = s.map(f).average().toFloat()
        return Tilt(avg { it.pitch }, avg { it.roll }, avg { it.plumb }, avg { it.lean },
            avg { it.total }, avg { it.gx }, avg { it.gy }, avg { it.gz })
    }
}

val FLAT_AXES: (Tilt) -> List<Float> = { listOf(it.pitch, it.roll) }
val PLUMB_AXIS: (Tilt) -> List<Float> = { listOf(it.plumb) }
val PITCH_AXIS: (Tilt) -> List<Float> = { listOf(it.pitch) }

fun f(v: Float, d: Int = 1) = "%.${d}f°".format(v)

/**
 * Elevation angle (degrees, + = looking up) of the rear-camera axis, for aiming
 * through the viewfinder: the optical axis is device -Z, so elevation follows
 * from the gravity Z component. 0° when held upright facing the target.
 */
fun cameraElevation(t: Tilt, zero: Float = 0f): Float {
    val n = sqrt(t.gx * t.gx + t.gy * t.gy + t.gz * t.gz).coerceAtLeast(0.01f)
    return asin((-t.gz / n).coerceIn(-1f, 1f)) / RAD - zero
}

/** Parses a length entry to metres. Feet mode also accepts 6', 6'2", 72in, 6ft. */
fun parseLengthToMetres(raw: String, feet: Boolean): Float? {
    val s = raw.trim().lowercase().replace(',', '.')
    if (s.isEmpty()) return null
    if (!feet) return s.removeSuffix("m").trim().toFloatOrNull()
    val totalInches: Float = when {
        s.contains("'") -> {
            val parts = s.split("'")
            val ft = parts[0].trim().removeSuffix("ft").trim().toFloatOrNull() ?: return null
            val inchText = parts.getOrNull(1)?.trim()?.removeSuffix("in")?.trim()?.removeSuffix("\"")?.trim()
            val inch = if (inchText.isNullOrEmpty()) 0f else inchText.toFloatOrNull() ?: return null
            ft * 12f + inch
        }
        s.endsWith("in") || s.endsWith("\"") ->
            s.removeSuffix("in").removeSuffix("\"").trim().toFloatOrNull() ?: return null
        else -> (s.removeSuffix("ft").trim().toFloatOrNull() ?: return null) * 12f
    }
    return totalInches * 0.0254f
}

/** Formats a canonical metre value in the selected display unit. */
fun formatLength(metres: Float, feet: Boolean): String {
    if (!feet) return "%.2f m".format(metres)
    val totalInches = metres / 0.0254f
    val wholeFeet = floor(totalInches / 12f).toInt()
    val inches = totalInches - wholeFeet * 12f
    return if (inches < 0.05f) "$wholeFeet'" else "$wholeFeet' %.1f\"".format(inches)
}

fun slopeText(deg: Float): String {
    val t = tan(deg * RAD)
    val ratio = if (abs(t) < 1e-4f) "level" else "1:%.1f".format(1 / abs(t))
    return "%.2f°  •  %.2f%%  •  %s\nRise %.1f mm per m  •  %.2f in per ft"
        .format(deg, t * 100, ratio, t * 1000, t * 12)
}

fun angleBetween(a: Tilt, b: Tilt): Float {
    val dot = a.gx * b.gx + a.gy * b.gy + a.gz * b.gz
    val n = sqrt(a.gx * a.gx + a.gy * a.gy + a.gz * a.gz) * sqrt(b.gx * b.gx + b.gy * b.gy + b.gz * b.gz)
    return acos((dot / n).coerceIn(-1f, 1f)) / RAD
}
