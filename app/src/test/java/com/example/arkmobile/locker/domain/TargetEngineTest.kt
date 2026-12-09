package com.example.arkmobile.locker.domain

import com.example.arkmobile.locker.data.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TargetEngineTest {
    private fun ctx(days: Int, adults: Int = 2, children: Int = 0, infants: Int = 0, pets: Int = 0, stored: Int = 14) =
        PlanContext(days, stored, Household(adults, children, infants, pets, devices = 3))

    private fun item(
        rule: RuleType, rate: Double = 1.0, water: WaterRole = WaterRole.NONE,
        child: Double = 1.0, period: Int = 7, onHand: Double = 0.0,
    ) =
        ItemEntity(
            categoryId = 1, name = "x", unit = "u", ruleType = rule, rate = rate,
            waterRole = water, childFactor = child, periodDays = period, onHand = onHand,
        )

    @Test fun water72h() =
        assertEquals(6.0, TargetEngine.target(item(RuleType.PER_PERSON_PER_DAY, water = WaterRole.STORED), ctx(3)), 1e-9)

    @Test fun waterStoredCappedAt14Days() =
        assertEquals(28.0, TargetEngine.target(item(RuleType.PER_PERSON_PER_DAY, water = WaterRole.STORED), ctx(30)), 1e-9)

    @Test fun waterTreatmentCoversRemainingDays() =
        assertEquals(32.0, TargetEngine.target(item(RuleType.PER_PERSON_PER_DAY, water = WaterRole.TREATMENT), ctx(30)), 1e-9)

    @Test fun waterTreatmentZeroOnShortPlan() =
        assertEquals(0.0, TargetEngine.target(item(RuleType.PER_PERSON_PER_DAY, water = WaterRole.TREATMENT), ctx(3)), 1e-9)

    @Test fun oneYearWater() {
        val s = item(RuleType.PER_PERSON_PER_DAY, water = WaterRole.STORED)
        val t = item(RuleType.PER_PERSON_PER_DAY, water = WaterRole.TREATMENT)
        assertEquals(28.0, TargetEngine.target(s, ctx(365)), 1e-9)
        assertEquals(702.0, TargetEngine.target(t, ctx(365)), 1e-9)
    }

    @Test fun petWater() =
        assertEquals(3.0, TargetEngine.target(item(RuleType.PER_PET_PER_DAY, 0.5, WaterRole.STORED), ctx(3, pets = 2)), 1e-9)

    @Test fun childFactor() =
        assertEquals(34.0, TargetEngine.target(item(RuleType.PER_PERSON_PER_DAY, child = 0.7), ctx(10, adults = 2, children = 2)), 1e-9)

    @Test fun periodRule() =
        assertEquals(10.0, TargetEngine.target(item(RuleType.PER_PERSON_PER_PERIOD, period = 7), ctx(30)), 1e-9)

    @Test fun planDaysMinScalesUp() {
        assertEquals(7.0, TargetEngine.target(item(RuleType.PLAN_DAYS_MIN, 7.0), ctx(3)), 1e-9)
        assertEquals(90.0, TargetEngine.target(item(RuleType.PLAN_DAYS_MIN, 7.0), ctx(90)), 1e-9)
    }

    @Test fun petItemsZeroWithoutPets() =
        assertEquals(0.0, TargetEngine.target(item(RuleType.PET_PLAN_DAYS_MIN, 14.0), ctx(30, pets = 0)), 1e-9)

    @Test fun manualTargetWinsOverRule() =
        assertEquals(5.0, TargetEngine.target(item(RuleType.PER_PERSON_PER_DAY).copy(manualTarget = 5.0), ctx(365)), 1e-9)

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
