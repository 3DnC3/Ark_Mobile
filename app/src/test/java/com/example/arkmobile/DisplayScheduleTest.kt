package com.example.arkmobile

import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DisplayScheduleTest {

    private val utc = ZoneId.of("UTC")

    @Test
    fun scheduleUsesDayInsideTheWindowAndNightOutsideIt() {
        assertEquals(DisplaySchedule.Period.DAY, DisplaySchedule.schedulePeriod(12 * 60, 7 * 60, 19 * 60))
        assertEquals(DisplaySchedule.Period.NIGHT, DisplaySchedule.schedulePeriod(22 * 60, 7 * 60, 19 * 60))
        assertEquals(DisplaySchedule.Period.NIGHT, DisplaySchedule.schedulePeriod(6 * 60, 7 * 60, 19 * 60))
        assertEquals(DisplaySchedule.Period.DAY, DisplaySchedule.schedulePeriod(3 * 60, 22 * 60, 6 * 60))
    }

    @Test
    fun automaticPeriodDoesNotFlipAgainInsideTheHold() {
        val day = epoch(12, 0)
        val night = epoch(22, 0)
        val first = decide(DisplaySchedule.ThemeMode.SCHEDULE, day, stored = null, changedAt = 0L)
        assertTrue(first.commit)
        assertEquals(DisplaySchedule.Period.DAY, first.period)
        assertFalse(first.clearHold)

        val soon = decide(
            DisplaySchedule.ThemeMode.SCHEDULE,
            night,
            stored = "DAY",
            changedAt = night - 60_000L,
        )
        assertFalse(soon.commit)
        assertEquals(DisplaySchedule.Period.DAY, soon.period)
        assertEquals(DisplaySchedule.NightAction.LIGHT, soon.night)

        val later = decide(
            DisplaySchedule.ThemeMode.SCHEDULE,
            night,
            stored = "DAY",
            changedAt = night - DisplaySchedule.PERIOD_HOLD_MS - 1_000L,
        )
        assertTrue(later.commit)
        assertTrue(later.clearHold)
        assertEquals(DisplaySchedule.Period.NIGHT, later.period)
        assertEquals(DisplaySchedule.NightAction.DARK, later.night)
    }

    @Test
    fun manualHoldKeepsTheScreenSliderUntilThePeriodActuallyChanges() {
        val held = DisplaySchedule.effectiveScreen(
            screen = 0.8f,
            dayLevel = 1f,
            nightLevel = 0.35f,
            manualHold = true,
            period = DisplaySchedule.Period.NIGHT,
        )
        assertEquals(0.8f, held, 0.001f)

        val scheduled = DisplaySchedule.effectiveScreen(
            screen = 0.8f,
            dayLevel = 1f,
            nightLevel = 0.35f,
            manualHold = false,
            period = DisplaySchedule.Period.NIGHT,
        )
        assertEquals(0.35f, scheduled, 0.001f)
    }

    @Test
    fun alwaysDarkIgnoresTheClock() {
        val decision = decide(DisplaySchedule.ThemeMode.ALWAYS_DARK, epoch(23, 0), stored = null, changedAt = 0L)
        assertEquals(DisplaySchedule.NightAction.DARK, decision.night)
        assertNull(decision.period)
        assertFalse(decision.commit)
        assertEquals(0.42f, decision.effectiveScreen, 0.001f)
    }

    @Test
    fun sunriseWithoutALocationFollowsTheSystemTheme() {
        val decision = DisplaySchedule.decide(
            mode = DisplaySchedule.ThemeMode.SUNRISE,
            screen = 0.42f,
            dayLevel = 1f,
            nightLevel = 0.35f,
            manualHold = false,
            dayStart = DisplaySchedule.DEFAULT_DAY_MINUTES,
            nightStart = DisplaySchedule.DEFAULT_NIGHT_MINUTES,
            storedPeriod = null,
            periodChangedAt = 0L,
            latitude = null,
            longitude = null,
            epochMillis = 1_000L,
            zone = utc,
            honorDelay = true,
        )
        assertEquals(DisplaySchedule.NightAction.SYSTEM, decision.night)
        assertFalse(decision.sunKnown)
        assertNull(decision.period)
    }

    @Test
    fun newYorkSummerNoonIsDayAndMidnightIsNight() {
        val zone = ZoneId.of("America/New_York")
        val noon = LocalDateTime.of(2024, 6, 21, 12, 0).atZone(zone).toInstant().toEpochMilli()
        val night = LocalDateTime.of(2024, 6, 21, 2, 0).atZone(zone).toInstant().toEpochMilli()
        assertEquals(DisplaySchedule.Period.DAY, DisplaySchedule.sunPeriod(40.7128, -74.0060, noon, zone))
        assertEquals(DisplaySchedule.Period.NIGHT, DisplaySchedule.sunPeriod(40.7128, -74.0060, night, zone))
        val events = DisplaySchedule.sunEventsLocalMinutes(40.7128, -74.0060, noon, zone)
        assertNotNull(events)
        assertTrue(events!!.first in 4.5 * 60..6.5 * 60)
        assertTrue(events.second in 19.5 * 60..21.5 * 60)
    }

    @Test
    fun textScaleMultipliesTheSystemScale() {
        assertEquals(1.3f, DisplaySchedule.scaledFont(1f, 1.3f), 0.001f)
        assertEquals(1.5f, DisplaySchedule.scaledFont(1.5f, 1f), 0.001f)
        assertEquals(1.7f, DisplaySchedule.scaledFont(1.5f, 1.3f), 0.001f)
    }

    @Test
    fun redFilterMatrixStaysIndependentOfScreenDimAndContrast() {
        val red = DisplayGrade.matrix(redActive = true, redLevel = 0.2f, dim = null, contrast = 1f)
        assertNotNull(red)
        val gain = DisplayGrade.RED_CONTRAST_GAIN * 0.2f
        val crush = -DisplayGrade.RED_CRUSH_PER_LEVEL * 0.2f
        assertEquals(DisplayGrade.RED_LUMA_R * gain, red!![0], 0.001f)
        assertEquals(crush, red[4], 0.001f)
        assertEquals(0f, red[5], 0.001f)
        // Near-black field stays dark. Primary text luma is lifted above it.
        val field = (16f * gain + crush).coerceAtLeast(0f)
        val primary = 208f * gain + crush
        assertTrue(field < 2f)
        assertTrue(primary > 100f)

        val dimmed = DisplayGrade.matrix(redActive = true, redLevel = 0.2f, dim = 0.5f, contrast = 1f)
        assertNotNull(dimmed)
        assertEquals(red[0] * 0.5f, dimmed!![0], 0.001f)
        assertEquals(0f, dimmed[5], 0.001f)
        assertEquals(0f, dimmed[10], 0.001f)

        val contrasted = DisplayGrade.matrix(
            redActive = true,
            redLevel = 0.2f,
            dim = null,
            contrast = DisplayGrade.contrastAmount(outdoor = true, highContrast = true),
        )
        assertNotNull(contrasted)
        assertEquals(0f, contrasted!![5], 0.001f)
        assertEquals(0f, contrasted[10], 0.001f)
        assertNull(DisplayGrade.matrix(redActive = false, redLevel = 0.2f, dim = null, contrast = 1f))
        assertNull(DisplayGrade.dimFactor(automaticBrightness = true, level = 0.4f))
        assertEquals(0.4f, DisplayGrade.dimFactor(automaticBrightness = false, level = 0.4f)!!, 0.001f)
    }

    private fun decide(
        mode: DisplaySchedule.ThemeMode,
        epochMillis: Long,
        stored: String?,
        changedAt: Long,
    ): DisplaySchedule.Decision {
        return DisplaySchedule.decide(
            mode = mode,
            screen = 0.42f,
            dayLevel = 1f,
            nightLevel = 0.35f,
            manualHold = false,
            dayStart = 7 * 60,
            nightStart = 19 * 60,
            storedPeriod = stored,
            periodChangedAt = changedAt,
            latitude = null,
            longitude = null,
            epochMillis = epochMillis,
            zone = utc,
            honorDelay = true,
        )
    }

    private fun epoch(hour: Int, minute: Int): Long {
        return LocalDateTime.of(2024, 6, 21, hour, minute).atZone(utc).toInstant().toEpochMilli()
    }
}
