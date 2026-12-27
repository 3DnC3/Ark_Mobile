package com.example.arkmobile.map

import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Surface
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Screen-forward heading in degrees clockwise from true north.
 *
 * The accelerometer supplies gravity so the compass stays tilt-compensated.
 * The gyroscope integrates turns. While the phone is still or moving slowly,
 * the compass is trusted more so the arrow settles on true north instead of
 * drifting with the gyro.
 */
internal class MapHeading(
    private val sensors: SensorManager,
    private val displayRotation: () -> Int,
    private val onHeading: (Float) -> Unit,
) : SensorEventListener {
    private val accelerometer = sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val magnetometer = sensors.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)
    private val gyroscope = sensors.getDefaultSensor(Sensor.TYPE_GYROSCOPE)

    private val gravity = FloatArray(3)
    private val mag = FloatArray(3)
    private var gravityReady = false
    private var magReady = false
    private var magAccuracy = SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM
    private var heading = Float.NaN
    private var lastGyroNanos = 0L
    private var spin = 0f
    private var linear = 0f
    private var declination = 0f

    fun start(): Boolean {
        if (accelerometer == null || magnetometer == null) return false
        sensors.unregisterListener(this)
        reset()
        val rate = SensorManager.SENSOR_DELAY_GAME
        val accelOn = sensors.registerListener(this, accelerometer, rate)
        val magOn = sensors.registerListener(this, magnetometer, rate)
        if (gyroscope != null) sensors.registerListener(this, gyroscope, rate)
        val listening = accelOn && magOn
        if (!listening) sensors.unregisterListener(this)
        return listening
    }

    fun stop() {
        sensors.unregisterListener(this)
        reset()
    }

    /** Magnetic declination at the phone, so the arrow matches map north. */
    fun setLocation(latitude: Double, longitude: Double) {
        val field = GeomagneticField(
            latitude.toFloat(),
            longitude.toFloat(),
            0f,
            System.currentTimeMillis(),
        )
        val next = field.declination
        val delta = next - declination
        declination = next
        if (!heading.isNaN() && delta != 0f) {
            heading = wrapDegrees(heading + delta)
            onHeading(heading)
        }
    }

    fun setLocationFix(location: android.location.Location) {
        setLocation(location.latitude, location.longitude)
        if (location.hasBearing() && (!location.hasSpeed() || location.speed > 0.5f)) {
            heading = wrapDegrees(location.bearing)
            onHeading(heading)
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        if (sensor?.type == Sensor.TYPE_MAGNETIC_FIELD) magAccuracy = accuracy
    }

    override fun onSensorChanged(event: SensorEvent) {
        when (event.sensor.type) {
            Sensor.TYPE_ACCELEROMETER -> updateGravity(event.values)
            Sensor.TYPE_MAGNETIC_FIELD -> {
                updateMag(event.values)
                publishCompass()
            }
            Sensor.TYPE_GYROSCOPE -> {
                integrateGyro(event)
                if (!heading.isNaN()) onHeading(heading)
            }
        }
    }

    private fun updateGravity(sample: FloatArray) {
        val calm = spin < 0.2f && linear < 1.2f
        val alpha = if (!gravityReady) 1f else if (calm) 0.1f else 0.28f
        blend(gravity, sample, alpha)
        gravityReady = true
        linear = abs(magnitude(sample) - SensorManager.GRAVITY_EARTH)
    }

    private fun updateMag(sample: FloatArray) {
        val calm = spin < 0.2f && linear < 1.2f
        val alpha = if (!magReady) 1f else if (calm) 0.08f else 0.55f
        blend(mag, sample, alpha)
        magReady = true
    }

    private fun publishCompass() {
        if (!gravityReady || !magReady) return
        val compass = compassHeading() ?: return
        if (heading.isNaN()) {
            heading = compass
            onHeading(heading)
            return
        }
        val error = wrapDegrees(compass - heading)
        val alpha = correction(error)
        if (alpha > 0f) heading = wrapDegrees(heading + alpha * error)
        onHeading(heading)
    }

    private fun integrateGyro(event: SensorEvent) {
        if (!gravityReady || heading.isNaN()) {
            lastGyroNanos = event.timestamp
            return
        }
        val previous = lastGyroNanos
        lastGyroNanos = event.timestamp
        if (previous == 0L) return
        val dt = (event.timestamp - previous) / 1_000_000_000f
        if (dt <= 0f || dt > 0.25f) return
        val yaw = yawRate(event.values)
        spin = 0.2f * abs(yaw) + 0.8f * spin
        heading = wrapDegrees(heading + Math.toDegrees(yaw.toDouble()).toFloat() * dt)
    }

    private fun compassHeading(): Float? {
        val rotation = FloatArray(9)
        val inclination = FloatArray(9)
        if (!SensorManager.getRotationMatrix(rotation, inclination, gravity, mag)) return null
        val (axisX, axisY) = displayAxes()
        val aligned = FloatArray(9)
        val matrix = if (SensorManager.remapCoordinateSystem(rotation, axisX, axisY, aligned)) {
            aligned
        } else {
            rotation
        }
        val orientation = FloatArray(3)
        SensorManager.getOrientation(matrix, orientation)
        return wrapDegrees(Math.toDegrees(orientation[0].toDouble()).toFloat() + declination)
    }

    /**
     * Gyro is right-handed. Azimuth increases clockwise, so yaw about the
     * accelerometer "up" axis is subtracted.
     */
    private fun yawRate(gyro: FloatArray): Float {
        val up = magnitude(gravity)
        if (up < 1f) return 0f
        val alongUp = (gyro[0] * gravity[0] + gyro[1] * gravity[1] + gyro[2] * gravity[2]) / up
        return -alongUp
    }

    private fun correction(errorDegrees: Float): Float {
        if (magAccuracy < SensorManager.SENSOR_STATUS_ACCURACY_LOW) return 0f
        if (!trustedField()) return 0f
        val calm = spin < 0.2f && linear < 1.2f
        val slow = spin < 0.5f
        return when {
            calm && abs(errorDegrees) > 15f -> 0.22f
            calm -> 0.08f
            slow -> 0.045f
            spin < 1.2f -> 0.012f
            else -> 0.003f
        }
    }

    /** Earth's field is roughly 25–65 µT. A much stronger reading is local metal. */
    private fun trustedField(): Boolean {
        val strength = magnitude(mag)
        return strength in 20f..75f
    }

    private fun displayAxes(): Pair<Int, Int> {
        return when (displayRotation()) {
            Surface.ROTATION_90 -> SensorManager.AXIS_Y to SensorManager.AXIS_MINUS_X
            Surface.ROTATION_180 -> SensorManager.AXIS_MINUS_X to SensorManager.AXIS_MINUS_Y
            Surface.ROTATION_270 -> SensorManager.AXIS_MINUS_Y to SensorManager.AXIS_X
            else -> SensorManager.AXIS_X to SensorManager.AXIS_Y
        }
    }

    private fun blend(into: FloatArray, sample: FloatArray, alpha: Float) {
        for (index in 0..2) into[index] += alpha * (sample[index] - into[index])
    }

    private fun magnitude(vector: FloatArray): Float {
        return sqrt(vector[0] * vector[0] + vector[1] * vector[1] + vector[2] * vector[2])
    }

    private fun reset() {
        gravity.fill(0f)
        mag.fill(0f)
        gravityReady = false
        magReady = false
        heading = Float.NaN
        lastGyroNanos = 0L
        spin = 0f
        linear = 0f
    }

    private fun wrapDegrees(degrees: Float): Float {
        var wrapped = degrees % 360f
        if (wrapped > 180f) wrapped -= 360f
        if (wrapped < -180f) wrapped += 360f
        return wrapped
    }
}
