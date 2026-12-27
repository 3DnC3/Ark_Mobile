package com.example.arkmobile.ai.resource

/** User-selectable power profiles. [ADAPTIVE] picks the concrete profile per snapshot. */
enum class PowerProfile {
    BATTERY_SAVER,
    BALANCED,
    HIGH_PERFORMANCE,
    ADAPTIVE,
}

/** Persisted Power Options choices. */
data class PowerSettings(
    val profile: PowerProfile = PowerProfile.BALANCED,
    val preferIntensiveWhileCharging: Boolean = true,
    val reduceBelowThreshold: Boolean = true,
    val batteryThresholdPercent: Int = DEFAULT_THRESHOLD,
    val restrictBackgroundWhenNotCharging: Boolean = false,
) {
    fun normalized(): PowerSettings = copy(
        batteryThresholdPercent = batteryThresholdPercent.coerceIn(MIN_THRESHOLD, MAX_THRESHOLD),
    )

    companion object {
        const val MIN_THRESHOLD = 10
        const val MAX_THRESHOLD = 80
        const val DEFAULT_THRESHOLD = 30
    }
}

/** How hard deferrable background work is allowed to run right now. */
enum class WorkIntensity {
    PAUSED,
    REDUCED,
    NORMAL,
    HIGH,
    INTENSIVE,
}

data class WorkBatchLimits(
    val documents: Int,
    val zimArticles: Int,
    val embeddingPassages: Int,
    val scans: Int,
)

enum class DevicePowerTier {
    LIMITED,
    STANDARD,
    CAPABLE,
}

enum class PowerReason {
    CHARGING_INTENSIVE,
    BATTERY_SAVER_PROFILE,
    RESTRICT_WHEN_NOT_CHARGING,
    BELOW_BATTERY_THRESHOLD,
    LOW_BATTERY,
    POWER_SAVE_MODE,
    THERMAL_CRITICAL,
    THERMAL_ELEVATED,
    THERMAL_LIGHT,
    LOW_MEMORY,
    LOW_RAM_DEVICE,
    HIGH_PERFORMANCE_LIMITED,
    HIGH_PERFORMANCE_ACTIVE,
    FOREGROUND_AI,
    ADAPTIVE_SELECTED,
}

/**
 * One point-in-time power decision for the whole app. The runtime reads the
 * snapshot and persisted choices; every processing path consumes this single
 * policy instead of inventing its own charging or memory rules.
 */
data class PowerDecision(
    val requestedProfile: PowerProfile,
    val effectiveProfile: PowerProfile,
    val intensity: WorkIntensity,
    val foregroundIntensity: WorkIntensity,
    val backgroundIndexingAllowed: Boolean,
    /** True when a paused background job should wait for the charger. */
    val backgroundNeedsCharging: Boolean,
    val foregroundAiActive: Boolean,
    val thermalCritical: Boolean,
    val lowMemory: Boolean,
    val batteryPercent: Int,
    val charging: Boolean,
    val powerSaveMode: Boolean,
    val thermalStatus: Int,
    val deviceTier: DevicePowerTier,
    /** True when the chosen profile is automatically limited by device conditions. */
    val autoLimited: Boolean,
    val reasons: List<PowerReason>,
    val batchLimits: WorkBatchLimits,
    val foregroundBatchLimits: WorkBatchLimits,
    val backgroundConcurrency: Int,
    val importConcurrency: Int,
    val extractionConcurrency: Int,
)

/**
 * Pure Power Options policy. No Android dependencies; unit tested.
 *
 * Failure modes only tighten limits. Foreground work the user started is
 * never paused here; it is only throttled under thermal or memory pressure.
 */
object PowerPolicy {

    /**
     * Snapshot-only fallback used by pure snapshot callers and legacy tests.
     * Runtime decisions go through [decide] with persisted Power Options.
     */
    fun legacyMode(snapshot: ResourceSnapshot, trimLowMemory: Boolean = false): OperatingMode {
        val avail = snapshot.availableRamFraction
        val batteryKnown = snapshot.batteryPercent in 0..100
        val discharging = batteryKnown && !snapshot.charging
        return when {
            snapshot.lowMemory ||
                trimLowMemory ||
                avail < 0.12 ||
                snapshot.thermalStatus >= 3 ||
                (discharging && snapshot.batteryPercent < 5) -> OperatingMode.EMERGENCY
            avail < 0.22 ||
                snapshot.thermalStatus >= 2 ||
                (discharging && snapshot.batteryPercent < 15) -> OperatingMode.LOW_MEMORY
            snapshot.powerSaveMode ||
                (discharging && snapshot.batteryPercent < 30) -> OperatingMode.BATTERY_SAVER
            avail >= 0.45 &&
                snapshot.thermalStatus <= 1 &&
                (!discharging || snapshot.batteryPercent >= 50) -> OperatingMode.PERFORMANCE
            else -> OperatingMode.BALANCED
        }
    }

    const val CAPABLE_RAM_BYTES = 6_000_000_000L
    const val LIMITED_RAM_BYTES = 4_000_000_000L
    const val CAPABLE_CORES = 4
    const val LIMITED_CORES = 4
    const val PARALLEL_AVAILABLE_RAM_BYTES = 2_000_000_000L
    const val PARALLEL_AVAILABLE_FRACTION = 0.25
    const val ADAPTIVE_HYSTERESIS = 5

    fun deviceTier(snapshot: ResourceSnapshot): DevicePowerTier {
        val ram = snapshot.totalRamBytes
        val cores = snapshot.cpuCores
        if ((ram in 1 until LIMITED_RAM_BYTES) || (cores in 1 until LIMITED_CORES)) {
            return DevicePowerTier.LIMITED
        }
        if (ram >= CAPABLE_RAM_BYTES && cores >= CAPABLE_CORES) {
            return DevicePowerTier.CAPABLE
        }
        return DevicePowerTier.STANDARD
    }

    fun batchLimits(intensity: WorkIntensity): WorkBatchLimits = when (intensity) {
        WorkIntensity.PAUSED -> WorkBatchLimits(0, 0, 0, 0)
        WorkIntensity.REDUCED -> WorkBatchLimits(8, 4, 2, 8)
        WorkIntensity.NORMAL -> WorkBatchLimits(40, 20, 6, 40)
        WorkIntensity.HIGH -> WorkBatchLimits(100, 40, 12, 100)
        WorkIntensity.INTENSIVE -> WorkBatchLimits(200, 80, 24, 200)
    }

    fun decide(
        settings: PowerSettings,
        snapshot: ResourceSnapshot,
        foregroundAiActive: Boolean = false,
        trimLowMemory: Boolean = false,
        lastAdaptiveProfile: PowerProfile? = null,
        gradualResume: Boolean = false,
    ): PowerDecision {
        val choices = settings.normalized()
        val requested = choices.profile
        val threshold = choices.batteryThresholdPercent
        val charging = snapshot.charging
        val batteryKnown = snapshot.batteryPercent in 0..100
        val discharging = batteryKnown && !charging
        val tier = deviceTier(snapshot)
        val availFraction = snapshot.availableRamFraction
        val ramKnown = snapshot.totalRamBytes > 0L

        val severeMemory = snapshot.lowMemory || trimLowMemory ||
            (ramKnown && availFraction < 0.12)
        val lowMemory = severeMemory || (ramKnown && availFraction < 0.22)

        val thermal = snapshot.thermalStatus.coerceAtLeast(0)
        val thermalCritical = thermal >= 4
        val thermalPause = thermal >= 2
        val thermalLight = thermal == 1
        val lowBatteryPause = discharging && batteryKnown && snapshot.batteryPercent < 15
        val powerSave = snapshot.powerSaveMode
        val underThreshold = discharging &&
            choices.reduceBelowThreshold &&
            batteryKnown &&
            snapshot.batteryPercent < threshold

        val highPerfHardwareOk = tier == DevicePowerTier.CAPABLE
        val highPerfConditionsOk = !powerSave && !lowMemory && !lowBatteryPause &&
            thermal == 0 && !underThreshold
        val highPerfDesired = requested == PowerProfile.HIGH_PERFORMANCE

        var autoLimitedByHardware = false
        var autoLimitedByConditions = false

        val baseEffective = when (requested) {
            PowerProfile.BATTERY_SAVER -> PowerProfile.BATTERY_SAVER
            PowerProfile.BALANCED -> PowerProfile.BALANCED
            PowerProfile.HIGH_PERFORMANCE -> when {
                !highPerfHardwareOk -> {
                    autoLimitedByHardware = true
                    PowerProfile.BALANCED
                }
                !highPerfConditionsOk -> {
                    autoLimitedByConditions = true
                    PowerProfile.BALANCED
                }
                else -> PowerProfile.HIGH_PERFORMANCE
            }
            PowerProfile.ADAPTIVE -> {
                val degraded = powerSave || lowMemory || thermalPause ||
                    lowBatteryPause || underThreshold
                val previous = lastAdaptiveProfile?.takeIf { it != PowerProfile.ADAPTIVE }
                // Stay in Battery Saver until the battery recovers above the
                // threshold margin and the phone has fully cooled.
                val holdSaver = previous == PowerProfile.BATTERY_SAVER &&
                    !charging &&
                    !degraded &&
                    (thermal > 0 ||
                        (batteryKnown &&
                            snapshot.batteryPercent < threshold + ADAPTIVE_HYSTERESIS))
                when {
                    degraded -> PowerProfile.BATTERY_SAVER
                    holdSaver -> PowerProfile.BATTERY_SAVER
                    charging -> {
                        if (highPerfHardwareOk && highPerfConditionsOk) {
                            PowerProfile.HIGH_PERFORMANCE
                        } else {
                            if (!highPerfHardwareOk) {
                                autoLimitedByHardware = true
                            } else {
                                autoLimitedByConditions = true
                            }
                            PowerProfile.BALANCED
                        }
                    }
                    else -> PowerProfile.BALANCED
                }
            }
        }

        val forcedDegrade = lowMemory || thermalPause || lowBatteryPause || powerSave
        val effective = if (forcedDegrade) PowerProfile.BATTERY_SAVER else baseEffective
        val adaptiveWantedHighPerf = requested == PowerProfile.ADAPTIVE &&
            charging && highPerfHardwareOk && highPerfConditionsOk
        val highPerfLimited = (highPerfDesired &&
            (effective != PowerProfile.HIGH_PERFORMANCE || underThreshold)) ||
            (requested == PowerProfile.ADAPTIVE && !adaptiveWantedHighPerf &&
                (autoLimitedByHardware || autoLimitedByConditions))
        val autoLimited = when (requested) {
            PowerProfile.BATTERY_SAVER -> false
            PowerProfile.BALANCED -> forcedDegrade || underThreshold
            PowerProfile.HIGH_PERFORMANCE -> highPerfLimited
            PowerProfile.ADAPTIVE -> autoLimitedByHardware || autoLimitedByConditions
        }

        val reasons = LinkedHashSet<PowerReason>()
        if (requested == PowerProfile.ADAPTIVE) reasons += PowerReason.ADAPTIVE_SELECTED
        if (autoLimitedByHardware || (highPerfDesired && !highPerfHardwareOk)) {
            reasons += PowerReason.LOW_RAM_DEVICE
        }
        if (highPerfLimited) reasons += PowerReason.HIGH_PERFORMANCE_LIMITED
        if (effective == PowerProfile.HIGH_PERFORMANCE) {
            reasons += PowerReason.HIGH_PERFORMANCE_ACTIVE
        }
        when {
            thermalCritical -> reasons += PowerReason.THERMAL_CRITICAL
            thermalPause -> reasons += PowerReason.THERMAL_ELEVATED
            thermalLight -> reasons += PowerReason.THERMAL_LIGHT
        }
        if (lowMemory) reasons += PowerReason.LOW_MEMORY
        if (lowBatteryPause) reasons += PowerReason.LOW_BATTERY
        if (powerSave) reasons += PowerReason.POWER_SAVE_MODE
        if (requested == PowerProfile.BATTERY_SAVER && !charging) {
            reasons += PowerReason.BATTERY_SAVER_PROFILE
        }
        if (choices.restrictBackgroundWhenNotCharging && !charging) {
            reasons += PowerReason.RESTRICT_WHEN_NOT_CHARGING
        }
        if (underThreshold) reasons += PowerReason.BELOW_BATTERY_THRESHOLD
        if (foregroundAiActive) reasons += PowerReason.FOREGROUND_AI

        var backgroundAllowed = true
        var needsCharging = false
        if (foregroundAiActive) backgroundAllowed = false
        if (thermalPause) backgroundAllowed = false
        if (lowMemory) backgroundAllowed = false
        if (lowBatteryPause) {
            backgroundAllowed = false
            needsCharging = true
        }
        if (powerSave && !charging) {
            backgroundAllowed = false
            needsCharging = true
        }
        if (choices.restrictBackgroundWhenNotCharging && !charging) {
            backgroundAllowed = false
            needsCharging = true
        }
        if (effective == PowerProfile.BATTERY_SAVER && !charging) {
            backgroundAllowed = false
            if (requested == PowerProfile.BATTERY_SAVER ||
                requested == PowerProfile.ADAPTIVE && !lowMemory && !thermalPause
            ) {
                needsCharging = true
            }
        }

        var intensity = when {
            !backgroundAllowed -> WorkIntensity.PAUSED
            charging -> when {
                effective == PowerProfile.BATTERY_SAVER ||
                    powerSave ||
                    thermalLight ||
                    lowMemory -> WorkIntensity.REDUCED
                settings.preferIntensiveWhileCharging &&
                    thermal == 0 &&
                    tier != DevicePowerTier.LIMITED -> WorkIntensity.INTENSIVE
                effective == PowerProfile.HIGH_PERFORMANCE -> WorkIntensity.HIGH
                effective == PowerProfile.BALANCED -> WorkIntensity.NORMAL
                else -> WorkIntensity.REDUCED
            }
            else -> when {
                thermalLight || underThreshold || powerSave -> WorkIntensity.REDUCED
                effective == PowerProfile.HIGH_PERFORMANCE -> WorkIntensity.HIGH
                else -> WorkIntensity.NORMAL
            }
        }
        // After thermal pressure clears, climb back through the smaller
        // batch size before returning to full speed.
        if (gradualResume && intensity != WorkIntensity.PAUSED) {
            intensity = WorkIntensity.REDUCED
            reasons += PowerReason.THERMAL_LIGHT
        }
        if (intensity == WorkIntensity.INTENSIVE) {
            reasons += PowerReason.CHARGING_INTENSIVE
        }

        // User-started work (opening a document, an import batch, a download's
        // first pass) is never paused. Thermal and memory pressure only make
        // it smaller and serial.
        val foregroundIntensity = if (lowMemory || thermal >= 1) {
            WorkIntensity.REDUCED
        } else {
            WorkIntensity.INTENSIVE
        }
        val foregroundBatchLimits = batchLimits(foregroundIntensity)

        val enoughRamForParallel = !lowMemory &&
            ramKnown &&
            (snapshot.availableRamBytes >= PARALLEL_AVAILABLE_RAM_BYTES ||
                availFraction >= PARALLEL_AVAILABLE_FRACTION)
        val canParallel = enoughRamForParallel &&
            thermal <= 1 &&
            !powerSave &&
            tier != DevicePowerTier.LIMITED &&
            !foregroundAiActive &&
            effective == PowerProfile.HIGH_PERFORMANCE &&
            highPerfConditionsOk
        val importConcurrency = if (canParallel) 2 else 1
        val extractionConcurrency = if (canParallel) 2 else 1

        return PowerDecision(
            requestedProfile = requested,
            effectiveProfile = effective,
            intensity = intensity,
            foregroundIntensity = foregroundIntensity,
            backgroundIndexingAllowed = backgroundAllowed,
            backgroundNeedsCharging = needsCharging,
            foregroundAiActive = foregroundAiActive,
            thermalCritical = thermalCritical,
            lowMemory = lowMemory,
            batteryPercent = snapshot.batteryPercent,
            charging = charging,
            powerSaveMode = powerSave,
            thermalStatus = thermal,
            deviceTier = tier,
            autoLimited = autoLimited,
            reasons = reasons.toList(),
            batchLimits = batchLimits(intensity),
            foregroundBatchLimits = foregroundBatchLimits,
            backgroundConcurrency = 1,
            importConcurrency = importConcurrency,
            extractionConcurrency = extractionConcurrency,
        )
    }
}

/**
 * Processing-pressure label for a power decision. Chat context size uses
 * [ResourcePolicy.decide] instead, so a profile choice does not resize the
 * loaded model.
 */
fun PowerDecision.operatingMode(): OperatingMode = when {
    thermalStatus >= 3 || lowMemory -> OperatingMode.EMERGENCY
    thermalStatus >= 2 -> OperatingMode.LOW_MEMORY
    effectiveProfile == PowerProfile.BATTERY_SAVER -> OperatingMode.BATTERY_SAVER
    effectiveProfile == PowerProfile.HIGH_PERFORMANCE -> OperatingMode.PERFORMANCE
    else -> OperatingMode.BALANCED
}
