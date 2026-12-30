package com.example.arkmobile.fieldtools.power

/**
 * Offline battery estimate. Nominal watt-hours are nameplate capacity.
 * Usable watt-hours apply the user's reserve. Inverter efficiency applies
 * only when the load is not a direct DC connection (enter 100 for DC).
 */
data class LoadInput(val watts: Double, val count: Int, val hoursPerDay: Double)

data class PowerRequest(
    val voltage: Double,
    val capacityAh: Double,
    val usablePercent: Double,
    val inverterPercent: Double,
    val loads: List<LoadInput>,
    val chargerWatts: Double?,
    val chargeEfficiencyPercent: Double,
    val stateOfChargePercent: Double,
    val targetChargePercent: Double,
)

data class PowerResult(
    val storedWh: Double,
    val usableWh: Double,
    val simultaneousWatts: Double,
    val dailyLoadWh: Double,
    val batteryWhPerDay: Double,
    val batteryAhPerDay: Double,
    val runtimeHours: Double?,
    val scheduleDays: Double?,
    val remainingUsableWh: Double,
    val batteryCurrentAmps: Double?,
    val chargeHours: Double?,
)

sealed class PowerOutcome {
    data class Ok(val result: PowerResult) : PowerOutcome()
    data class Invalid(val message: String) : PowerOutcome()
}

fun estimatePower(req: PowerRequest): PowerOutcome {
    if (req.voltage <= 0.0 || !req.voltage.isFinite()) {
        return PowerOutcome.Invalid("Battery voltage must be more than 0.")
    }
    if (req.capacityAh <= 0.0 || !req.capacityAh.isFinite()) {
        return PowerOutcome.Invalid("Battery capacity must be more than 0.")
    }
    if (req.usablePercent <= 0.0 || req.usablePercent > 100.0) {
        return PowerOutcome.Invalid("Usable capacity must be between 0 and 100 percent.")
    }
    if (req.inverterPercent <= 0.0 || req.inverterPercent > 100.0) {
        return PowerOutcome.Invalid("Inverter efficiency must be between 0 and 100 percent. Use 100 for a DC load.")
    }
    if (req.stateOfChargePercent < 0.0 || req.stateOfChargePercent > 100.0 ||
        req.targetChargePercent < 0.0 || req.targetChargePercent > 100.0
    ) {
        return PowerOutcome.Invalid("Charge percentages must be from 0 to 100.")
    }
    if (req.loads.any { it.watts < 0 || it.count < 0 || it.hoursPerDay < 0 || !it.watts.isFinite() }) {
        return PowerOutcome.Invalid("Device watts, count, and hours cannot be negative.")
    }
    val charger = req.chargerWatts
    if (charger != null && (charger < 0.0 || !charger.isFinite())) {
        return PowerOutcome.Invalid("Charger watts cannot be negative.")
    }
    if (req.chargeEfficiencyPercent <= 0.0 || req.chargeEfficiencyPercent > 100.0) {
        return PowerOutcome.Invalid("Charge efficiency must be between 0 and 100 percent.")
    }

    val stored = req.capacityAh * req.voltage
    val usable = stored * (req.usablePercent / 100.0)
    val efficiency = req.inverterPercent / 100.0
    val simultaneous = req.loads.sumOf { it.watts * it.count.coerceAtLeast(0) }
    val dailyLoad = req.loads.sumOf { it.watts * it.count * it.hoursPerDay }
    if (!stored.isFinite() || !usable.isFinite() || !simultaneous.isFinite() || !dailyLoad.isFinite()) {
        return PowerOutcome.Invalid("Those values are too large to calculate.")
    }
    val batteryDaily = dailyLoad / efficiency
    val ahDaily = batteryDaily / req.voltage
    val runtime = if (simultaneous > 0.0) usable / (simultaneous / efficiency) else null
    val days = if (batteryDaily > 0.0) usable / batteryDaily else null
    val current = if (simultaneous > 0.0) (simultaneous / efficiency) / req.voltage else null
    val chargeHours = if (charger != null && charger > 0.0 && req.targetChargePercent > req.stateOfChargePercent) {
        val need = stored * (req.targetChargePercent - req.stateOfChargePercent) / 100.0
        need / (charger * (req.chargeEfficiencyPercent / 100.0))
    } else {
        null
    }
    return PowerOutcome.Ok(
        PowerResult(
            storedWh = stored,
            usableWh = usable,
            simultaneousWatts = simultaneous,
            dailyLoadWh = dailyLoad,
            batteryWhPerDay = batteryDaily,
            batteryAhPerDay = ahDaily,
            runtimeHours = runtime,
            scheduleDays = days,
            remainingUsableWh = usable - batteryDaily,
            batteryCurrentAmps = current,
            chargeHours = chargeHours,
        ),
    )
}

fun formatHours(hours: Double?): String {
    if (hours == null || hours.isNaN() || hours.isInfinite() || hours < 0) return "—"
    val totalMin = (hours * 60.0).toLong()
    val d = totalMin / 1440
    val h = (totalMin % 1440) / 60
    val m = totalMin % 60
    return buildString {
        if (d > 0) append("${d}d ")
        append("${h}h ${m}m")
    }
}
