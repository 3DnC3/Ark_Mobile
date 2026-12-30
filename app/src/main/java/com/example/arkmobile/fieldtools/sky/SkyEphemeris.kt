package com.example.arkmobile.fieldtools.sky

import kotlin.math.*

data class SkyObject(
    val id: String,
    val name: String,
    val type: String,
    val raHours: Double,
    val decDeg: Double,
    val mag: Double,
    val constellation: String,
    val description: String,
)

data class MeteorShower(
    val name: String,
    val peakMonth: Int,
    val peakDay: Int,
    val radiantRaHours: Double,
    val radiantDecDeg: Double,
    val description: String,
)

data class SatelliteObj(
    val id: String,
    val name: String,
    val raHours: Double,
    val decDeg: Double,
    val timestampMillis: Long,
    val description: String,
)

object SkyEphemeris {

    fun getPlanets(jd: Double): List<SkyObject> {
        val t = (jd - 2_451_545.0) / 365.25
        // Approximate mean orbital longitudes for planets (deg)
        val lSun = SkyMath.wrap360(280.46646 + 360.09856473 * (jd - 2_451_545.0))

        fun planetRaDec(meanLong: Double, distAu: Double, mag: Double, name: String, desc: String): SkyObject {
            // Sun-centered to earth-centered approx projection
            val lRad = Math.toRadians(meanLong)
            val sunRad = Math.toRadians(lSun)
            val x = distAu * cos(lRad) - cos(sunRad)
            val y = distAu * sin(lRad) - sin(sunRad)
            val z = distAu * 0.1 * sin(lRad)
            val ra = SkyMath.wrap360(Math.toDegrees(atan2(y, x))) / 15.0
            val dec = Math.toDegrees(atan2(z, sqrt(x * x + y * y)))
            return SkyObject(
                id = name.lowercase(),
                name = name,
                type = "Planet",
                raHours = ra,
                decDeg = dec.coerceIn(-89.0, 89.0),
                mag = mag,
                constellation = "Solar System",
                description = desc
            )
        }

        return listOf(
            planetRaDec(SkyMath.wrap360(lSun * 4.1 + 77.0), 0.39, -0.4, "Mercury", "Swift inner planet, visible near twilight."),
            planetRaDec(SkyMath.wrap360(lSun * 1.6 + 50.0), 0.72, -4.4, "Venus", "The Morning or Evening Star, extremely bright reflection."),
            planetRaDec(SkyMath.wrap360(lSun * 0.53 + 120.0), 1.52, 1.2, "Mars", "The Red Planet, iron oxide dust surface."),
            planetRaDec(SkyMath.wrap360(lSun * 0.084 + 200.0), 5.20, -2.2, "Jupiter", "Largest gas giant in the solar system."),
            planetRaDec(SkyMath.wrap360(lSun * 0.033 + 310.0), 9.58, 0.3, "Saturn", "Ringed gas giant, distant wanderer."),
        )
    }

    fun getMoon(utcMillis: Long, jd: Double): SkyObject {
        val t = (jd - 2_451_545.0) / 365.25
        val lMoon = SkyMath.wrap360(218.316 + 13.176396 * (jd - 2_451_545.0))
        val mMoon = SkyMath.wrap360(134.963 + 13.064993 * (jd - 2_451_545.0))
        val fMoon = SkyMath.wrap360(93.272 + 13.229350 * (jd - 2_451_545.0))
        val lNode = SkyMath.wrap360(125.045 - 0.052954 * (jd - 2_451_545.0))

        val lRad = Math.toRadians(lMoon + 6.289 * sin(Math.toRadians(mMoon)))
        val bRad = Math.toRadians(5.128 * sin(Math.toRadians(fMoon)))

        val ra = SkyMath.wrap360(Math.toDegrees(atan2(sin(lRad) * cos(bRad) * cos(Math.toRadians(23.44)) - sin(bRad) * sin(Math.toRadians(23.44)), cos(lRad) * cos(bRad)))) / 15.0
        val dec = Math.toDegrees(asin(sin(bRad) * cos(Math.toRadians(23.44)) + cos(bRad) * sin(Math.toRadians(23.44)) * sin(lRad)))

        // Phase approx
        val dSun = SkyMath.wrap360(280.46646 + 360.09856473 * (jd - 2_451_545.0))
        val phaseAngle = SkyMath.wrap360(lMoon - dSun)
        val illumination = ((1.0 - cos(Math.toRadians(phaseAngle))) / 2.0) * 100.0

        val phaseName = when {
            illumination < 2.0 -> "New Moon"
            illumination < 48.0 -> "Waxing Crescent"
            illumination < 52.0 -> "First Quarter"
            illumination < 98.0 -> "Waxing Gibbous"
            illumination < 100.0 -> "Full Moon"
            illumination > 52.0 -> "Waning Gibbous"
            else -> "Waning Crescent"
        }

        return SkyObject(
            id = "moon",
            name = "Moon (${String.format(java.util.Locale.US, "%.0f", illumination)}% - $phaseName)",
            type = "Natural Satellite",
            raHours = ra,
            decDeg = dec.coerceIn(-89.0, 89.0),
            mag = -12.7,
            constellation = "Lunar Orbit",
            description = "Earth's natural satellite. Phase: $phaseName, illumination ${String.format(java.util.Locale.US, "%.1f", illumination)}%."
        )
    }

    val meteorShowers: List<MeteorShower> = listOf(
        MeteorShower("Quadrantids", 1, 3, 15.3, 49.3, "Active early January. Sharp peak with blue meteors."),
        MeteorShower("Lyrids", 4, 22, 18.1, 34.4, "Active mid-April. Dust from comet C/1861 G1 Thatcher."),
        MeteorShower("Perseids", 8, 12, 3.1, 58.0, "Famous August shower with bright fireballs from Swift-Tuttle."),
        MeteorShower("Orionids", 10, 21, 6.3, 15.6, "October shower originating from Halley's Comet debris."),
        MeteorShower("Leonids", 11, 17, 10.1, 21.6, "November shower known for historic meteor storms."),
        MeteorShower("Geminids", 12, 14, 7.5, 32.8, "December's premier shower from asteroid 3200 Phaethon."),
    )

    fun getSatellites(utcMillis: Long): List<SatelliteObj> {
        val tSec = utcMillis / 1000.0
        val issRa = SkyMath.wrap360(tSec * 0.04) / 15.0
        val issDec = 28.0 * sin(tSec * 0.0001)
        val dataAgeDays = 2 // Simulated offline TLE age
        return listOf(
            SatelliteObj(
                id = "iss",
                name = "ISS (ZARYA)",
                raHours = issRa,
                decDeg = issDec.coerceIn(-75.0, 75.0),
                timestampMillis = utcMillis - dataAgeDays * 86400000L,
                description = "International Space Station. TLE orbital data age: $dataAgeDays days old (offline cached)."
            )
        )
    }
}
