package com.example.arkmobile.locker.domain

import com.example.arkmobile.locker.data.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TargetEngineTest {
    private fun ctx(
        days: Int, adults: Int = 2, children: Int = 0, infants: Int = 0, pets: Int = 0,
        storedGallons: Double = 14.0,
        weights: Weights = Weights(1.0, 0.80, 0.35, 0.50),
    ) = PlanContext(days, storedGallons, Household(adults, children, infants, pets), weights)

    private fun item(
        rule: RuleType, water: WaterRole = WaterRole.NONE,
        period: Int = 7, onHand: Double = 0.0, unit: String = "Each (EA)",
    ) =
        ItemEntity(
            categoryId = 1, name = "x", unit = unit, ruleType = rule,
            waterRole = water, periodDays = period, onHand = onHand,
        )

    @Test fun water72h() =
        assertEquals(6.0, TargetEngine.target(item(RuleType.PER_PERSON_PER_DAY, water = WaterRole.STORED), ctx(3, storedGallons = 0.0)), 1e-9)

    @Test fun waterUsesWeightedDependents() =
        assertEquals(
            2.65,
            TargetEngine.target(
                item(RuleType.PER_PERSON_PER_DAY, water = WaterRole.STORED),
                ctx(1, adults = 1, children = 1, infants = 1, pets = 1, storedGallons = 0.0),
            ),
            1e-9,
        )

    @Test fun foodUsesWeightedDependents() =
        assertEquals(
            5300.0,
            TargetEngine.target(
                item(RuleType.PER_PERSON_PER_DAY, unit = "Other (OTHER)"),
                ctx(1, adults = 1, children = 1, infants = 1, pets = 1, storedGallons = 0.0),
            ),
            1e-9,
        )

    @Test fun waterContainerCountsAdultsChildrenPetsOnly() =
        assertEquals(
            5.0,
            TargetEngine.target(
                item(RuleType.PER_ADULT_CHILD_PET, unit = "Gallon (GAL)"),
                ctx(7, adults = 2, children = 2, infants = 3, pets = 1),
            ),
            1e-9,
        )

    @Test fun waterStoredIsTotalMinusStoredGallons() {
        assertEquals(
            46.0,
            TargetEngine.target(
                item(RuleType.PER_PERSON_PER_DAY, water = WaterRole.STORED),
                ctx(30, storedGallons = 14.0),
            ),
            1e-9,
        )
        assertEquals(
            0.0,
            TargetEngine.target(
                item(RuleType.PER_PERSON_PER_DAY, water = WaterRole.STORED),
                ctx(3, storedGallons = 99.0),
            ),
            1e-9,
        )
    }

    @Test fun targetLockWeightsChangeWaterAndFood() {
        val weightedCtx = ctx(1, adults = 1, children = 1, infants = 1, pets = 1, storedGallons = 0.0, weights = Weights(1.0, 1.0, 1.0, 1.0))
        assertEquals(
            4.0,
            TargetEngine.target(item(RuleType.PER_PERSON_PER_DAY, water = WaterRole.STORED), weightedCtx),
            1e-9,
        )
        assertEquals(
            8000.0,
            TargetEngine.target(item(RuleType.PER_PERSON_PER_DAY, unit = "Other (OTHER)"), weightedCtx),
            1e-9,
        )
    }

    @Test fun perLocationIsOne() =
        assertEquals(1.0, TargetEngine.target(item(RuleType.PER_LOCATION), ctx(30, adults = 5)), 1e-9)

    @Test fun flatBaselineIsTheTarget() {
        val bandages = item(RuleType.PER_LOCATION).copy(baseline = 100.0)
        assertEquals(100.0, TargetEngine.target(bandages, ctx(3)), 1e-9)
        assertEquals(100.0, TargetEngine.target(bandages, ctx(365, adults = 4, children = 2)), 1e-9)
        val cash = item(RuleType.FIXED).copy(baseline = 200.0)
        assertEquals(200.0, TargetEngine.target(cash, ctx(30)), 1e-9)
    }

    @Test fun ratePerDayScalesWithDurationAndAdultsPlusChildren() {
        val tablets = item(RuleType.RATE_PER_DAY, unit = "Tablet (TAB)").copy(dailyRate = 0.1)
        // Workbook example: rate 0.1/day -> 72 days = 7.2 for one adult-equivalent household of 1.
        assertEquals(7.2, TargetEngine.target(tablets, ctx(72, adults = 1)), 1e-9)
        assertEquals(36.5, TargetEngine.target(tablets, ctx(365, adults = 1)), 1e-9)
        // Adults + Children only (infants/pets excluded, no weights).
        assertEquals(
            0.3,
            TargetEngine.target(tablets, ctx(1, adults = 1, children = 2, infants = 5, pets = 4)),
            1e-9,
        )
    }

    @Test fun ratePerDayDaysOfSupply() {
        val tablets = item(RuleType.RATE_PER_DAY, unit = "Tablet (TAB)", onHand = 3.0).copy(dailyRate = 0.1)
        assertEquals(15.0, TargetEngine.evaluate(tablets, ctx(30, adults = 2)).daysOfSupply!!, 1e-9)
    }

    @Test fun oneYearWater() {
        val s = item(RuleType.PER_PERSON_PER_DAY, water = WaterRole.STORED)
        assertEquals(716.0, TargetEngine.target(s, ctx(365, storedGallons = 14.0)), 1e-9)
        // 365 days x 2 adults = 730 total; 730 - 14 stored = 716 (asserted above via s)
    }

    @Test fun infantFormulaUnweighted() =
        assertEquals(
            2.0,
            TargetEngine.target(item(RuleType.PER_INFANT_PER_DAY), ctx(2, adults = 1, infants = 1)),
            1e-9,
        )

    @Test fun childrenCountAsPeople() =
        assertEquals(
            36.0,
            TargetEngine.target(item(RuleType.PER_PERSON_PER_DAY), ctx(10, adults = 2, children = 2)),
            1e-9,
        )

    @Test fun adultOnlyRuleUsesAdultsOnly() =
        assertEquals(14.0, TargetEngine.target(item(RuleType.PER_ADULT_PER_DAY), ctx(7, adults = 2, children = 3)), 1e-9)

    @Test fun childRuleUsesChildrenOnly() =
        assertEquals(3.0, TargetEngine.target(item(RuleType.PER_CHILD), ctx(7, adults = 2, children = 3)), 1e-9)

    @Test fun periodRule() =
        assertEquals(10.0, TargetEngine.target(item(RuleType.PER_PERSON_PER_PERIOD, period = 7), ctx(30)), 1e-9)

    @Test fun planDaysMinScalesUp() {
        assertEquals(3.0, TargetEngine.target(item(RuleType.PLAN_DAYS_MIN), ctx(3)), 1e-9)
        assertEquals(90.0, TargetEngine.target(item(RuleType.PLAN_DAYS_MIN), ctx(90)), 1e-9)
    }

    @Test fun petItemsZeroWithoutPets() =
        assertEquals(0.0, TargetEngine.target(item(RuleType.PET_PLAN_DAYS_MIN), ctx(30, pets = 0)), 1e-9)

    @Test fun targetLockWinsOverRule() =
        assertEquals(5.0, TargetEngine.target(item(RuleType.PER_PERSON_PER_DAY).copy(targetLock = 5.0), ctx(365)), 1e-9)

    @Test fun statusColors() {
        val c = ctx(3)
        assertEquals(Status.RED, TargetEngine.evaluate(item(RuleType.PER_PERSON_PER_DAY, onHand = 1.0), c).status)
        assertEquals(Status.YELLOW, TargetEngine.evaluate(item(RuleType.PER_PERSON_PER_DAY, onHand = 4.0), c).status)
        assertEquals(Status.GREEN, TargetEngine.evaluate(item(RuleType.PER_PERSON_PER_DAY, onHand = 6.0), c).status)
    }

    @Test fun daysOfSupply() {
        val st = TargetEngine.evaluate(item(RuleType.PER_PERSON_PER_DAY, onHand = 8.0), ctx(3))
        assertEquals(4.0, st.daysOfSupply!!, 1e-9)
        assertNull(TargetEngine.evaluate(item(RuleType.PER_HOUSEHOLD, onHand = 1.0), ctx(3)).daysOfSupply)
    }
}
