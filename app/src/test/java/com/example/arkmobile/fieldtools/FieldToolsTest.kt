package com.example.arkmobile.fieldtools

import com.example.arkmobile.calculator.UnitCategory
import com.example.arkmobile.calculator.Units
import com.example.arkmobile.fieldtools.coords.Coordinates
import com.example.arkmobile.fieldtools.knots.KnotCatalog
import com.example.arkmobile.fieldtools.morse.MorseCode
import com.example.arkmobile.fieldtools.morse.MorseDecoder
import com.example.arkmobile.fieldtools.morse.MorseHeard
import com.example.arkmobile.fieldtools.morse.morseUnitMs
import com.example.arkmobile.fieldtools.morse.pulsesForPattern
import com.example.arkmobile.fieldtools.morse.pulsesForText
import com.example.arkmobile.fieldtools.power.LoadInput
import com.example.arkmobile.fieldtools.power.PowerOutcome
import com.example.arkmobile.fieldtools.power.PowerRequest
import com.example.arkmobile.fieldtools.power.estimatePower
import com.example.arkmobile.fieldtools.sky.SkyMath
import com.example.arkmobile.fieldtools.sky.StarCatalog
import com.example.arkmobile.fieldtools.timer.Stopwatch
import com.example.arkmobile.fieldtools.timer.decodeCountdown
import com.example.arkmobile.fieldtools.timer.decodeStopwatch
import com.example.arkmobile.fieldtools.timer.encodeCountdown
import com.example.arkmobile.fieldtools.timer.encodeStopwatch
import com.example.arkmobile.fieldtools.timer.startCountdown
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class FieldToolsTest {
    private fun conv(cat: UnitCategory, from: String, to: String, value: Double): Double {
        val source = cat.units.first { it.name.startsWith(from) }
        val dest = cat.units.first { it.name.startsWith(to) }
        return cat.convert(value, source, dest)
    }

    @Test fun unitConversions() {
        assertEquals(3.785411784, conv(Units.fuelLiquid, "US gallon", "Liter", 1.0), 1e-9)
        assertEquals(20.0, conv(Units.fuelLiquid, "Jerry can", "Liter", 1.0), 1e-9)
        assertEquals(0.0, conv(Units.temperature, "Fahrenheit", "Celsius", 32.0), 1e-9)
        assertEquals(212.0, conv(Units.temperature, "Celsius", "Fahrenheit", 100.0), 1e-6)
        assertEquals(273.15, conv(Units.temperature, "Celsius", "Kelvin", 0.0), 1e-9)
        assertEquals(1609.344, conv(Units.length, "Mile", "Meter", 1.0), 1e-6)
        assertEquals(1.0, conv(Units.weight, "Ounce", "Pound", 16.0), 1e-6)
        val belowZero = conv(Units.temperature, "Celsius", "Kelvin", -300.0)
        assertTrue(belowZero < 0.0)
        assertTrue(conv(Units.length, "Meter", "Kilometer", Double.NaN).isNaN())
    }

    @Test fun powerEstimate() {
        val full = estimatePower(
            request(inverter = 100.0, hours = 2.0, charger = null),
        ) as PowerOutcome.Ok
        assertEquals(1200.0, full.result.storedWh, 1e-6)
        assertEquals(600.0, full.result.usableWh, 1e-6)
        assertEquals(6.0, full.result.runtimeHours ?: -1.0, 1e-6)
        assertEquals(200.0, full.result.dailyLoadWh, 1e-6)
        assertEquals(200.0, full.result.batteryWhPerDay, 1e-6)
        assertEquals(200.0 / 12.0, full.result.batteryAhPerDay, 1e-6)
        assertEquals(3.0, full.result.scheduleDays ?: -1.0, 1e-6)
        assertEquals(400.0, full.result.remainingUsableWh, 1e-6)

        val halfInverter = estimatePower(
            request(inverter = 50.0, hours = 0.0, charger = 100.0),
        ) as PowerOutcome.Ok
        assertEquals(3.0, halfInverter.result.runtimeHours ?: -1.0, 1e-6)
        assertEquals(12.0, halfInverter.result.chargeHours ?: -1.0, 1e-6)

        val invalid = estimatePower(request(inverter = 100.0, hours = 0.0, charger = null).copy(voltage = 0.0))
        assertTrue(invalid is PowerOutcome.Invalid)
    }

    @Test fun coordinatesRoundTrip() {
        val point = Coordinates.parse("38.889484, -77.035278")
        assertNotNull(point)
        assertEquals(38.889484, point!!.latitude, 1e-9)
        assertEquals(-77.035278, point.longitude, 1e-9)
        assertEquals("38.889484, -77.035278", Coordinates.formatMaps(point))
        val fromDd = Coordinates.parse(Coordinates.formatDd(point))
        assertEquals(point.latitude, fromDd!!.latitude, 1e-5)
        assertEquals(point.longitude, fromDd.longitude, 1e-5)
        val fromDdm = Coordinates.parse(Coordinates.formatDdm(point))
        assertEquals(point.latitude, fromDdm!!.latitude, 2e-4)
        val fromDms = Coordinates.parse(Coordinates.formatDms(point))
        assertEquals(point.longitude, fromDms!!.longitude, 2e-4)
        assertNull(Coordinates.fromDecimal(91.0, 10.0))
        assertNull(Coordinates.fromDecimal(10.0, 181.0))
        assertNull(Coordinates.assemble(10.0, 60.0, 0.0, true, 90.0))
        assertNotNull(Coordinates.fromDecimal(point.longitude, point.latitude))
    }

    @Test fun morseEncodeDecodeAndReception() {
        assertEquals("... --- ...", MorseCode.encode("SOS").morse)
        assertEquals("SOS", MorseCode.decode("...---..."))
        assertEquals("SSS", MorseCode.decode("... ... ..."))
        assertTrue(MorseCode.encode("Hi!").skipped.contains('!'))
        assertEquals("[......]", MorseCode.decode("......"))
        assertEquals(150L, morseUnitMs(8))
        val distress = pulsesForPattern(MorseCode.DISTRESS, 8)
        assertEquals(9, distress.count { it.on })
        assertEquals(150L, distress.first().durationMs)
        assertEquals(1, pulsesForText("E", 8).count { it.on })

        val dot = MorseDecoder().apply {
            unitMs = 100
            sensitivity = 0.6f
        }
        assertEquals("E", hear(dot, symbolSamples(".", 100, 350)))

        val unknown = MorseDecoder().apply {
            unitMs = 100
            sensitivity = 0.6f
        }
        assertEquals("[......]", hear(unknown, symbolSamples("......", 100, 350)))

        val uncertain = MorseDecoder().apply {
            unitMs = 100
            sensitivity = 0.6f
        }
        assertEquals("~T", hear(uncertain, oneMark(onMs = 200, unit = 100, letterGap = 350)))

        val weak = MorseDecoder().apply { unitMs = 100 }
        assertEquals("", hear(weak, listOf(0L to 0.4f, 80L to 0.45f, 400L to 0.42f)))
    }

    @Test fun skyPositions() {
        val j2000 = 946_728_000_000L
        val jd = SkyMath.julianDate(j2000)
        assertEquals(2_451_545.0, jd, 1e-6)
        assertEquals(280.46061837, SkyMath.gmstDegrees(jd), 1e-4)
        val lst = SkyMath.localSiderealDegrees(j2000, 0.0)
        val polaris = StarCatalog.byId.getValue("polaris")
        val alt = SkyMath.altAz(polaris.raHours, polaris.decDeg, 40.0, lst).altitudeDeg
        assertTrue(abs(alt - 40.0) < 1.0)
        val overhead = SkyMath.altAz(0.0, 0.0, 0.0, 0.0)
        assertEquals(90.0, overhead.altitudeDeg, 0.05)
        val canopus = StarCatalog.byId.getValue("canopus")
        val low = SkyMath.altAz(canopus.raHours, canopus.decDeg, 40.0, lst)
        assertTrue(low.altitudeDeg < 0.0)
        assertNull(SkyMath.chartPoint(low.altitudeDeg, low.azimuthDeg))
        assertNotNull(SkyMath.chartPoint(45.0, 0.0))
    }

    @Test fun timerSurvivesAStoredDeadline() {
        val started = startCountdown(7, "  boil|water", 60_000, wallNow = 1_000, elapsedNow = 5_000)
        assertEquals("boil water", started.name)
        assertEquals(60_000, started.remaining(1_000, 5_000))
        assertEquals(50_000, started.remaining(9_000, 15_000))
        val paused = started.pause(9_000, 15_000)
        assertEquals(50_000, paused.remainingMs)
        val resumed = paused.resume(20_000, 30_000)
        assertEquals(80_000, resumed.endsAtElapsed)
        assertEquals(50_000, resumed.remaining(20_000, 30_000))
        assertEquals(started, decodeCountdown(encodeCountdown(started)))

        val watch = Stopwatch().start(1_000).lap(1_500).stop(1_800)
        assertEquals(800, watch.elapsed(50_000))
        assertEquals(listOf(500L), watch.laps)
        val restored = decodeStopwatch(encodeStopwatch(watch))
        assertEquals(800, restored!!.accumulatedMs)
        assertEquals(500L, restored.laps.single())
        assertEquals(0, Stopwatch().start(10_000).elapsed(100))
    }

    @Test fun knotReferenceIsComplete() {
        val names = KnotCatalog.knots.map { it.name }
        assertEquals(
            listOf(
                "Bowline",
                "Clove hitch",
                "Square knot",
                "Taut-line hitch",
                "Trucker's hitch",
                "Sheet bend",
                "Figure eight",
                "Timber hitch",
                "Prusik knot",
                "Two half hitches",
            ),
            names,
        )
        assertTrue(KnotCatalog.BANNER.contains("fall arrest"))
        KnotCatalog.knots.forEach { knot ->
            assertTrue(knot.steps.isNotEmpty())
            assertTrue(knot.art.strands.isNotEmpty())
            assertTrue(knot.uses.isNotBlank())
            assertTrue(knot.limits.isNotBlank())
        }
        assertNotNull(KnotCatalog.knots.first { it.id == "figure8" }.extraCaution)
        assertNotNull(KnotCatalog.knots.first { it.id == "prusik" }.extraCaution)
    }

    private fun request(inverter: Double, hours: Double, charger: Double?): PowerRequest {
        return PowerRequest(
            voltage = 12.0,
            capacityAh = 100.0,
            usablePercent = 50.0,
            inverterPercent = inverter,
            loads = listOf(LoadInput(watts = 100.0, count = 1, hoursPerDay = hours)),
            chargerWatts = charger,
            chargeEfficiencyPercent = 100.0,
            stateOfChargePercent = 0.0,
            targetChargePercent = 100.0,
        )
    }

    private fun hear(decoder: MorseDecoder, samples: List<Pair<Long, Float>>): String {
        val text = StringBuilder()
        samples.forEach { (time, luma) ->
            decoder.sample(luma, time).forEach { event ->
                when (event) {
                    is MorseHeard.Glyph -> text.append(event.text)
                    MorseHeard.WordSpace -> text.append(' ')
                }
            }
        }
        return text.toString()
    }

    private fun symbolSamples(pattern: String, unit: Long, letterGap: Long): List<Pair<Long, Float>> {
        val marks = pattern.map { symbol -> if (symbol == '-') unit * 3 else unit }
        return oneMarkSequence(marks, unit, letterGap)
    }

    private fun oneMark(onMs: Long, unit: Long, letterGap: Long): List<Pair<Long, Float>> {
        return oneMarkSequence(listOf(onMs), unit, letterGap)
    }

    private fun oneMarkSequence(marks: List<Long>, elementGap: Long, letterGap: Long): List<Pair<Long, Float>> {
        val samples = mutableListOf(0L to 0.05f, 40L to 0.05f)
        var time = 80L
        marks.forEachIndexed { index, onMs ->
            samples += time to 0.95f
            time += onMs
            samples += time to 0.05f
            val gap = if (index == marks.lastIndex) letterGap else elementGap
            time += gap
            if (index == marks.lastIndex) samples += time to 0.05f
        }
        return samples
    }
}
