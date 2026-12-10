package com.example.arkmobile.locker.domain

import com.example.arkmobile.locker.data.*
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

data class Household(val adults: Int, val children: Int, val infants: Int, val pets: Int)
data class Weights(val adult: Double, val child: Double, val infant: Double, val pet: Double)
data class PlanContext(val planDays: Int, val storedWaterGallons: Double, val household: Household, val weights: Weights)
enum class Status { RED, YELLOW, GREEN }

data class ItemState(
    val item: ItemEntity,
    val target: Double,
    val onHand: Double,
    val ratio: Double,
    val status: Status,
    val daysOfSupply: Double?,
    val shortfall: Double
)

data class WaterCoverage(val storedDays: Double, val treatableDays: Double) {
    val total get() = storedDays + treatableDays
}

object TargetEngine {

    /** Default dependent weights (used when no Target Lock overrides are saved). */
    const val ADULT_WEIGHT = 1.0
    const val CHILD_WEIGHT = 0.80
    const val INFANT_WEIGHT = 0.35
    const val PET_WEIGHT = 0.50

    fun planDays(s: SettingsEntity): Int = s.planPreset.days ?: s.customPlanDays.coerceAtLeast(1)

    /** Weighted dependent count used by the shared Water and Food calculations. */
    fun weightedDependents(h: Household, w: Weights): Double =
        h.adults * w.adult + h.children * w.child + h.infants * w.infant + h.pets * w.pet

    private fun daysFor(item: ItemEntity, ctx: PlanContext): Int = when (item.waterRole) {
        WaterRole.NONE -> ctx.planDays
        WaterRole.STORED -> ctx.planDays
        WaterRole.TREATMENT -> ctx.planDays
    }

    fun target(item: ItemEntity, ctx: PlanContext): Double {
        item.targetLock?.let { return it }
        val h = ctx.household
        val days = daysFor(item, ctx)
        val weighted = weightedDependents(h, ctx.weights)
        return when (item.ruleType) {
            // Shared consumables: only these use the weighted dependent count.
            RuleType.PER_PERSON_PER_DAY -> if (item.waterRole == WaterRole.STORED) {
                (baseAmount(item) * weighted * days - ctx.storedWaterGallons).coerceAtLeast(0.0)
            } else {
                baseAmount(item) * weighted * days
            }
            RuleType.PER_PERSON -> baseAmount(item) * weighted
            RuleType.PER_PERSON_PER_PERIOD ->
                baseAmount(item) * weighted * ceil(days.toDouble() / item.periodDays.coerceAtLeast(1))
            // Audience-specific rules use raw dependent counts (no weights).
            RuleType.PER_ADULT_PER_DAY -> baseAmount(item) * h.adults * days
            RuleType.PER_CHILD_PER_DAY -> baseAmount(item) * h.children * days
            RuleType.PER_PET_PER_DAY -> baseAmount(item) * h.pets * days
            RuleType.PER_INFANT_PER_DAY -> baseAmount(item) * h.infants * days
            RuleType.PER_ADULT -> baseAmount(item) * h.adults
            RuleType.PER_CHILD -> baseAmount(item) * h.children
            RuleType.PER_INFANT -> baseAmount(item) * h.infants
            RuleType.PER_PET -> baseAmount(item) * h.pets
            RuleType.PER_ADULT_CHILD_PET -> baseAmount(item) * (h.adults + h.children + h.pets)
            RuleType.PER_LOCATION, RuleType.PER_HOUSEHOLD -> baseAmount(item)
            // Consumables outside Water/Food: workbook rate x (adults + children) x duration.
            RuleType.RATE_PER_DAY -> item.dailyRate * (h.adults + h.children) * days
            RuleType.PER_HOUSEHOLD_PER_DAY -> baseAmount(item) * days
            RuleType.PLAN_DAYS_MIN -> max(baseAmount(item), days.toDouble())
            RuleType.PET_PLAN_DAYS_MIN -> if (h.pets == 0) 0.0 else max(baseAmount(item), days.toDouble())
            RuleType.FIXED -> baseAmount(item)
        }
    }

    /**
     * Stored base amount per dependent/household. Only the shared Water and
     * Food items have preset base amounts; everything else counts in units (1).
     */
    private fun baseAmount(item: ItemEntity): Double = when {
        item.waterRole != WaterRole.NONE -> WATER_RATE_PER_DAY
        item.ruleType == RuleType.PER_PERSON_PER_DAY && item.unit.contains("OTHER") -> FOOD_RATE_PER_DAY
        else -> 1.0
    }

    /** Units consumed per day, or null when the rule is not a consumption rule. */
    fun dailyUse(item: ItemEntity, ctx: PlanContext): Double? {
        val h = ctx.household
        val weighted = weightedDependents(h, ctx.weights)
        val use = when (item.ruleType) {
            RuleType.PER_PERSON_PER_DAY -> baseAmount(item) * weighted
            RuleType.PER_ADULT_PER_DAY -> baseAmount(item) * h.adults
            RuleType.PER_CHILD_PER_DAY -> baseAmount(item) * h.children
            RuleType.PER_PET_PER_DAY -> baseAmount(item) * h.pets
            RuleType.PER_INFANT_PER_DAY -> baseAmount(item) * h.infants
            RuleType.PER_HOUSEHOLD_PER_DAY -> baseAmount(item)
            RuleType.RATE_PER_DAY -> item.dailyRate * (h.adults + h.children)
            RuleType.PER_PERSON_PER_PERIOD -> (baseAmount(item) * weightedDependents(h, ctx.weights)) / item.periodDays.coerceAtLeast(1)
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
