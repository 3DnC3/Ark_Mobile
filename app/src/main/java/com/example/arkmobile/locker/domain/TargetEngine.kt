package com.example.arkmobile.locker.domain

import com.example.arkmobile.locker.data.*
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

data class Household(val adults: Int, val children: Int, val infants: Int, val pets: Int, val devices: Int)
data class PlanContext(val planDays: Int, val storedWaterDays: Int, val household: Household)
enum class Status { RED, YELLOW, GREEN }

data class ItemState(
    val item: ItemEntity,
    val target: Double,
    val onHand: Double,
    val ratio: Double,
    val status: Status,
    val daysOfSupply: Double?,
    val shortfall: Double,
)

data class WaterCoverage(val storedDays: Double, val treatableDays: Double) {
    val total get() = storedDays + treatableDays
}

object TargetEngine {

    fun planDays(s: SettingsEntity): Int = s.planPreset.days ?: s.customPlanDays.coerceAtLeast(1)

    private fun daysFor(item: ItemEntity, ctx: PlanContext): Int = when (item.waterRole) {
        WaterRole.NONE -> ctx.planDays
        WaterRole.STORED -> min(ctx.planDays, ctx.storedWaterDays)
        WaterRole.TREATMENT -> max(0, ctx.planDays - ctx.storedWaterDays)
    }

    private fun people(item: ItemEntity, h: Household): Double =
        h.adults + (h.children * item.childFactor) + (h.infants * item.infantFactor)

    fun target(item: ItemEntity, ctx: PlanContext): Double {
        item.manualTarget?.let { return it }
        val h = ctx.household
        val days = daysFor(item, ctx)
        val p = people(item, h)
        return when (item.ruleType) {
            RuleType.PER_PERSON_PER_DAY -> item.rate * p * days
            RuleType.PER_PET_PER_DAY -> item.rate * h.pets * days
            RuleType.PER_INFANT_PER_DAY -> item.rate * h.infants * days
            RuleType.PER_PERSON -> item.rate * p
            RuleType.PER_PET -> item.rate * h.pets
            RuleType.PER_HOUSEHOLD -> item.rate
            RuleType.PER_DEVICE -> item.rate * h.devices
            RuleType.PER_HOUSEHOLD_PER_DAY -> item.rate * days
            RuleType.PER_PERSON_PER_PERIOD ->
                item.rate * p * ceil(days.toDouble() / item.periodDays.coerceAtLeast(1))
            RuleType.PLAN_DAYS_MIN -> max(item.rate, days.toDouble())
            RuleType.PET_PLAN_DAYS_MIN -> if (h.pets == 0) 0.0 else max(item.rate, days.toDouble())
            RuleType.FIXED -> item.rate
        }
    }

    /** Units consumed per day, or null when the rule is not a consumption rule. */
    fun dailyUse(item: ItemEntity, ctx: PlanContext): Double? {
        val h = ctx.household
        val p = people(item, h)
        val use = when (item.ruleType) {
            RuleType.PER_PERSON_PER_DAY -> item.rate * p
            RuleType.PER_PET_PER_DAY -> item.rate * h.pets
            RuleType.PER_INFANT_PER_DAY -> item.rate * h.infants
            RuleType.PER_HOUSEHOLD_PER_DAY -> item.rate
            RuleType.PER_PERSON_PER_PERIOD -> (item.rate * p) / item.periodDays.coerceAtLeast(1)
            else -> return null
        }
        return if (use > 0.0) use else null
    }

    fun evaluate(item: ItemEntity, ctx: PlanContext): ItemState {
        val target = target(item, ctx)
        val ratio = if (target <= 0.0) 1.0 else item.onHand / target
        val status = when {
            target <= 0.0 -> Status.GREEN
            ratio < 0.5 -> Status.RED
            ratio < 1.0 -> Status.YELLOW
            else -> Status.GREEN
        }
        val use = dailyUse(item, ctx)
        return ItemState(
            item, target, item.onHand, ratio, status,
            use?.let { item.onHand / it }, max(0.0, target - item.onHand),
        )
    }

    /** Average completion (0..1) across items that have a target and are not excluded. */
    fun readiness(states: List<ItemState>): Double {
        val counted = states.filter { (!it.item.excluded) && (it.target > 0.0) }
        return if (counted.isEmpty()) 0.0 else counted.asSequence().map { min(1.0, it.ratio) }.average()
    }

    fun waterCoverage(states: List<ItemState>): WaterCoverage? {
        val stored = states
            .asSequence()
            .filter { it.item.waterRole == WaterRole.STORED && it.item.ruleType == RuleType.PER_PERSON_PER_DAY }
            .mapNotNull { it.daysOfSupply }.minOrNull()
        val treat = states
            .asSequence()
            .filter { it.item.waterRole == WaterRole.TREATMENT }
            .mapNotNull { it.daysOfSupply }.toList().takeIf { it.isNotEmpty() }?.sum()
        if (stored == null && treat == null) return null
        return WaterCoverage(stored ?: 0.0, treat ?: 0.0)
    }
}
