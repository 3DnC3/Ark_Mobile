package com.example.arkmobile.ai.resource

import com.example.arkmobile.library.IndexSchedule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PowerOptionsTest {

    private fun snapshot(
        totalRam: Long = 8_000_000_000L,
        availableRam: Long = 4_000_000_000L,
        lowMemory: Boolean = false,
        batteryPercent: Int = 80,
        charging: Boolean = false,
        powerSave: Boolean = false,
        thermal: Int = 0,
        cores: Int = 8,
    ) = ResourceSnapshot(
        totalRamBytes = totalRam,
        availableRamBytes = availableRam,
        lowMemory = lowMemory,
        appPssBytes = 500_000_000L,
        batteryPercent = batteryPercent,
        charging = charging,
        powerSaveMode = powerSave,
        thermalStatus = thermal,
        storageAvailableBytes = 40_000_000_000L,
        storageTotalBytes = 128_000_000_000L,
        abi = "arm64-v8a",
        sdkInt = 34,
        cpuCores = cores,
        glEsVersion = "3.2",
    )

    @Test
    fun balancedDefaultUsesNormalBatteryBatchesAndIntensiveChargingWhenPreferred() {
        val defaults = PowerSettings()
        assertEquals(PowerProfile.BALANCED, defaults.profile)
        val onBattery = PowerPolicy.decide(defaults, snapshot())
        assertEquals(PowerProfile.BALANCED, onBattery.effectiveProfile)
        assertTrue(onBattery.backgroundIndexingAllowed)
        assertEquals(WorkIntensity.NORMAL, onBattery.intensity)
        assertEquals(40, onBattery.batchLimits.documents)
        assertEquals(20, onBattery.batchLimits.zimArticles)
        assertEquals(6, onBattery.batchLimits.embeddingPassages)
        assertFalse(onBattery.autoLimited)

        val charging = PowerPolicy.decide(defaults, snapshot(charging = true, batteryPercent = 20))
        assertTrue(charging.backgroundIndexingAllowed)
        assertEquals(WorkIntensity.INTENSIVE, charging.intensity)
        assertEquals(200, charging.batchLimits.documents)
        assertTrue(PowerReason.CHARGING_INTENSIVE in charging.reasons)

        val chargingNormal = PowerPolicy.decide(
            defaults.copy(preferIntensiveWhileCharging = false),
            snapshot(charging = true),
        )
        assertEquals(WorkIntensity.NORMAL, chargingNormal.intensity)
        assertEquals(40, chargingNormal.batchLimits.documents)
    }

    @Test
    fun balancedReducesBelowThresholdWithoutInterruptingForegroundWork() {
        val settings = PowerSettings(reduceBelowThreshold = true, batteryThresholdPercent = 30)
        val low = PowerPolicy.decide(settings, snapshot(batteryPercent = 25))
        assertTrue(low.backgroundIndexingAllowed)
        assertEquals(WorkIntensity.REDUCED, low.intensity)
        assertEquals(8, low.batchLimits.documents)
        assertTrue(low.autoLimited)
        assertTrue(PowerReason.BELOW_BATTERY_THRESHOLD in low.reasons)
        assertEquals(WorkIntensity.INTENSIVE, low.foregroundIntensity)

        val above = PowerPolicy.decide(settings, snapshot(batteryPercent = 31))
        assertEquals(WorkIntensity.NORMAL, above.intensity)
        assertFalse(above.autoLimited)

        val thresholdDisabled = PowerPolicy.decide(
            settings.copy(reduceBelowThreshold = false),
            snapshot(batteryPercent = 25),
        )
        assertEquals(WorkIntensity.NORMAL, thresholdDisabled.intensity)
        assertFalse(thresholdDisabled.autoLimited)

        val movedThreshold = PowerPolicy.decide(
            settings.copy(batteryThresholdPercent = 20),
            snapshot(batteryPercent = 25),
        )
        assertEquals(WorkIntensity.NORMAL, movedThreshold.intensity)
    }

    @Test
    fun batterySaverWaitsForChargingAndStaysSmallWhileCharging() {
        val settings = PowerSettings(profile = PowerProfile.BATTERY_SAVER)
        val onBattery = PowerPolicy.decide(settings, snapshot())
        assertEquals(PowerProfile.BATTERY_SAVER, onBattery.effectiveProfile)
        assertFalse(onBattery.backgroundIndexingAllowed)
        assertTrue(onBattery.backgroundNeedsCharging)
        assertEquals(WorkIntensity.PAUSED, onBattery.intensity)
        assertEquals(0, onBattery.batchLimits.documents)
        assertTrue(PowerReason.BATTERY_SAVER_PROFILE in onBattery.reasons)

        val charging = PowerPolicy.decide(settings, snapshot(charging = true))
        assertTrue(charging.backgroundIndexingAllowed)
        assertEquals(WorkIntensity.REDUCED, charging.intensity)
        assertEquals(8, charging.batchLimits.documents)
        assertFalse(PowerReason.CHARGING_INTENSIVE in charging.reasons)
    }

    @Test
    fun restrictWhenNotChargingPausesBackgroundUntilPluggedIn() {
        val settings = PowerSettings(
            profile = PowerProfile.BALANCED,
            restrictBackgroundWhenNotCharging = true,
        )
        val onBattery = PowerPolicy.decide(settings, snapshot())
        assertFalse(onBattery.backgroundIndexingAllowed)
        assertTrue(onBattery.backgroundNeedsCharging)
        assertEquals(WorkIntensity.PAUSED, onBattery.intensity)
        assertTrue(PowerReason.RESTRICT_WHEN_NOT_CHARGING in onBattery.reasons)

        val charging = PowerPolicy.decide(settings, snapshot(charging = true))
        assertTrue(charging.backgroundIndexingAllowed)
        assertFalse(charging.backgroundNeedsCharging)
        assertEquals(WorkIntensity.INTENSIVE, charging.intensity)
    }

    @Test
    fun highPerformanceRunsConcurrentlyOnlyOnCapableHealthyDevices() {
        val settings = PowerSettings(profile = PowerProfile.HIGH_PERFORMANCE)
        val capable = PowerPolicy.decide(settings, snapshot())
        assertEquals(PowerProfile.HIGH_PERFORMANCE, capable.effectiveProfile)
        assertFalse(capable.autoLimited)
        assertTrue(capable.backgroundIndexingAllowed)
        assertEquals(WorkIntensity.HIGH, capable.intensity)
        assertEquals(100, capable.batchLimits.documents)
        assertEquals(2, capable.importConcurrency)
        assertEquals(2, capable.extractionConcurrency)

        val charging = PowerPolicy.decide(settings, snapshot(charging = true))
        assertTrue(charging.backgroundIndexingAllowed)
        assertEquals(WorkIntensity.INTENSIVE, charging.intensity)
        assertEquals(200, charging.batchLimits.documents)

        val lowRam = PowerPolicy.decide(
            settings,
            snapshot(totalRam = 3_000_000_000L, availableRam = 1_500_000_000L, cores = 8),
        )
        assertEquals(PowerProfile.BALANCED, lowRam.effectiveProfile)
        assertTrue(lowRam.autoLimited)
        assertTrue(PowerReason.LOW_RAM_DEVICE in lowRam.reasons)
        assertTrue(PowerReason.HIGH_PERFORMANCE_LIMITED in lowRam.reasons)
        assertEquals(1, lowRam.importConcurrency)
        assertEquals(1, lowRam.extractionConcurrency)
        assertEquals(WorkIntensity.NORMAL, lowRam.intensity)

        val midRam = PowerPolicy.decide(
            settings,
            snapshot(totalRam = 4_500_000_000L, availableRam = 2_500_000_000L, cores = 8),
        )
        assertEquals(DevicePowerTier.STANDARD, midRam.deviceTier)
        assertEquals(PowerProfile.BALANCED, midRam.effectiveProfile)
        assertTrue(midRam.autoLimited)
        assertEquals(1, midRam.importConcurrency)

        // Low available memory also blocks parallel imports even on capable hardware.
        val tight = PowerPolicy.decide(
            settings,
            snapshot(availableRam = 1_500_000_000L),
        )
        assertEquals(1, tight.importConcurrency)
        assertTrue(tight.lowMemory)
        assertFalse(tight.backgroundIndexingAllowed)
    }

    @Test
    fun foregroundAiAndGeneratingWorkPauseOnlyBackgroundIndexing() {
        val settings = PowerSettings(profile = PowerProfile.HIGH_PERFORMANCE)
        val active = PowerPolicy.decide(
            settings,
            snapshot(),
            foregroundAiActive = true,
        )
        assertFalse(active.backgroundIndexingAllowed)
        assertEquals(WorkIntensity.PAUSED, active.intensity)
        assertEquals(0, active.batchLimits.documents)
        assertTrue(PowerReason.FOREGROUND_AI in active.reasons)
        // The user's active foreground task/model is not paused or unloaded.
        assertEquals(WorkIntensity.INTENSIVE, active.foregroundIntensity)
        assertEquals(200, active.foregroundBatchLimits.documents)
        assertEquals(1, active.importConcurrency)
        assertEquals(1, active.extractionConcurrency)
    }

    @Test
    fun thermalLevelsPauseAtPressureAndResumeGradually() {
        val settings = PowerSettings(profile = PowerProfile.HIGH_PERFORMANCE)
        val light = PowerPolicy.decide(settings, snapshot(thermal = 1))
        assertEquals(PowerProfile.BALANCED, light.effectiveProfile)
        assertTrue(light.autoLimited)
        assertTrue(PowerReason.THERMAL_LIGHT in light.reasons)
        assertEquals(WorkIntensity.REDUCED, light.intensity)
        assertEquals(WorkIntensity.REDUCED, light.foregroundIntensity)

        val moderate = PowerPolicy.decide(settings, snapshot(thermal = 2))
        assertFalse(moderate.backgroundIndexingAllowed)
        assertEquals(WorkIntensity.PAUSED, moderate.intensity)
        assertTrue(PowerReason.THERMAL_ELEVATED in moderate.reasons)

        val critical = PowerPolicy.decide(settings, snapshot(thermal = 4, charging = true))
        assertTrue(critical.thermalCritical)
        assertFalse(critical.backgroundIndexingAllowed)
        assertEquals(WorkIntensity.PAUSED, critical.intensity)
        assertTrue(PowerReason.THERMAL_CRITICAL in critical.reasons)

        // Cooling down after thermal pressure: reduced batches for a cooldown window.
        val resume = PowerPolicy.decide(
            settings,
            snapshot(charging = true, thermal = 0),
            gradualResume = true,
        )
        assertTrue(resume.backgroundIndexingAllowed)
        assertEquals(WorkIntensity.REDUCED, resume.intensity)
        assertEquals(8, resume.batchLimits.documents)
        assertTrue(PowerReason.THERMAL_LIGHT in resume.reasons)
    }

    @Test
    fun memoryPressureAndTrimCallbacksStopBackgroundWork() {
        val settings = PowerSettings(profile = PowerProfile.BALANCED)
        val lowMemory = PowerPolicy.decide(settings, snapshot(lowMemory = true))
        assertTrue(lowMemory.lowMemory)
        assertFalse(lowMemory.backgroundIndexingAllowed)
        assertEquals(WorkIntensity.PAUSED, lowMemory.intensity)
        assertEquals(PowerProfile.BATTERY_SAVER, lowMemory.effectiveProfile)
        assertTrue(lowMemory.autoLimited)
        assertEquals(1, lowMemory.importConcurrency)

        val trimmed = PowerPolicy.decide(settings, snapshot(), trimLowMemory = true)
        assertTrue(trimmed.lowMemory)
        assertFalse(trimmed.backgroundIndexingAllowed)
        assertTrue(PowerReason.LOW_MEMORY in trimmed.reasons)

        val lowFraction = PowerPolicy.decide(
            settings,
            snapshot(totalRam = 8_000_000_000L, availableRam = 1_200_000_000L),
        )
        assertTrue(lowFraction.lowMemory)
        assertFalse(lowFraction.backgroundIndexingAllowed)
    }

    @Test
    fun adaptiveChoosesProfilesAndUsesHysteresisBeforeRecovering() {
        val settings = PowerSettings(profile = PowerProfile.ADAPTIVE, batteryThresholdPercent = 30)

        val charging = PowerPolicy.decide(settings, snapshot(charging = true))
        assertEquals(PowerProfile.HIGH_PERFORMANCE, charging.effectiveProfile)
        assertEquals(WorkIntensity.INTENSIVE, charging.intensity)
        assertFalse(charging.autoLimited)

        val discharging = PowerPolicy.decide(settings, snapshot(batteryPercent = 80))
        assertEquals(PowerProfile.BALANCED, discharging.effectiveProfile)
        assertEquals(WorkIntensity.NORMAL, discharging.intensity)

        val belowThreshold = PowerPolicy.decide(settings, snapshot(batteryPercent = 25))
        assertEquals(PowerProfile.BATTERY_SAVER, belowThreshold.effectiveProfile)
        assertFalse(belowThreshold.backgroundIndexingAllowed)
        assertTrue(belowThreshold.backgroundNeedsCharging)

        // Still inside the +5% hysteresis band after a saver decision.
        val holding = PowerPolicy.decide(
            settings,
            snapshot(batteryPercent = 32),
            lastAdaptiveProfile = PowerProfile.BATTERY_SAVER,
        )
        assertEquals(PowerProfile.BATTERY_SAVER, holding.effectiveProfile)
        assertFalse(holding.backgroundIndexingAllowed)

        val recovered = PowerPolicy.decide(
            settings,
            snapshot(batteryPercent = 36),
            lastAdaptiveProfile = PowerProfile.BATTERY_SAVER,
        )
        assertEquals(PowerProfile.BALANCED, recovered.effectiveProfile)
        assertTrue(recovered.backgroundIndexingAllowed)
        assertEquals(WorkIntensity.NORMAL, recovered.intensity)

        val limitedDevice = PowerPolicy.decide(
            settings,
            snapshot(
                charging = true,
                totalRam = 3_000_000_000L,
                availableRam = 1_500_000_000L,
                cores = 8,
            ),
        )
        assertEquals(PowerProfile.BALANCED, limitedDevice.effectiveProfile)
        assertTrue(limitedDevice.autoLimited)
        assertTrue(PowerReason.LOW_RAM_DEVICE in limitedDevice.reasons)
        assertEquals(WorkIntensity.NORMAL, limitedDevice.intensity)
    }

    @Test
    fun powerSaveModeDegradesProfileAndForegroundModeMapping() {
        val settings = PowerSettings(profile = PowerProfile.HIGH_PERFORMANCE)
        val powerSave = PowerPolicy.decide(settings, snapshot(powerSave = true))
        assertEquals(PowerProfile.BATTERY_SAVER, powerSave.effectiveProfile)
        assertFalse(powerSave.backgroundIndexingAllowed)
        assertTrue(powerSave.backgroundNeedsCharging)
        assertTrue(PowerReason.POWER_SAVE_MODE in powerSave.reasons)
        assertEquals(OperatingMode.BATTERY_SAVER, powerSave.operatingMode())

        val chargingPowerSave = PowerPolicy.decide(
            settings,
            snapshot(powerSave = true, charging = true),
        )
        assertTrue(chargingPowerSave.backgroundIndexingAllowed)
        assertEquals(WorkIntensity.REDUCED, chargingPowerSave.intensity)
    }

    @Test
    fun selectedProfileDoesNotResizeTheLoadedModel() {
        val healthy = snapshot()
        assertEquals(OperatingMode.PERFORMANCE, ResourcePolicy.decide(healthy))
        assertEquals(3072, ResourcePolicy.contextTokenBudget(ResourcePolicy.decide(healthy)))

        val saver = PowerPolicy.decide(
            PowerSettings(profile = PowerProfile.BATTERY_SAVER),
            healthy,
        )
        assertEquals(OperatingMode.BATTERY_SAVER, saver.operatingMode())
        assertEquals(OperatingMode.PERFORMANCE, ResourcePolicy.decide(healthy))
        assertEquals(OperatingMode.EMERGENCY, ResourcePolicy.decide(healthy, trimLowMemory = true))
    }

    @Test
    fun indexScheduleUsesSharedDecisionLimits() {
        val saver = PowerPolicy.decide(
            PowerSettings(profile = PowerProfile.BATTERY_SAVER),
            snapshot(),
        )
        assertEquals(0, IndexSchedule.batchLimit(saver, storageLow = false))
        assertEquals(0, IndexSchedule.batchLimit(saver, storageLow = true))

        val high = PowerPolicy.decide(
            PowerSettings(profile = PowerProfile.HIGH_PERFORMANCE),
            snapshot(),
        )
        assertEquals(100, IndexSchedule.batchLimit(high, storageLow = false))
        assertEquals(0, IndexSchedule.batchLimit(high, storageLow = true))
        assertEquals(100, high.batchLimits.documents)
        assertEquals(40, high.batchLimits.zimArticles)
        assertEquals(12, high.batchLimits.embeddingPassages)

        val foregroundAi = PowerPolicy.decide(
            PowerSettings(profile = PowerProfile.HIGH_PERFORMANCE),
            snapshot(),
            foregroundAiActive = true,
        )
        assertEquals(0, IndexSchedule.batchLimit(foregroundAi, storageLow = false))
        assertEquals(200, foregroundAi.foregroundBatchLimits.documents)
    }
}
