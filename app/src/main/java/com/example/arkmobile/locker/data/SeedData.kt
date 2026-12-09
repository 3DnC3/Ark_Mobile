package com.example.arkmobile.locker.data

import com.example.arkmobile.locker.data.RuleType.*
import com.example.arkmobile.locker.data.Basis.*

data class SeedItem(
    val category: String, val name: String, val unit: String,
    val rule: RuleType, val rate: Double, val basis: Basis,
    val scenario: Scenario = Scenario.BOTH,
    val periodDays: Int = 7, val child: Double = 1.0, val infant: Double = 0.0,
    val water: WaterRole = WaterRole.NONE,
) {
    fun toEntity(categoryId: Long) = ItemEntity(
        categoryId = categoryId, name = name, unit = unit, ruleType = rule, rate = rate,
        periodDays = periodDays, childFactor = child, infantFactor = infant,
        waterRole = water, basis = basis, scenario = scenario,
    )
}

object SeedData {
    val categories = listOf(
        "Water", "Food", "Medical", "Shelter & Warmth", "Fire & Cooking", "Power & Comms",
        "Tools & Repair", "Hygiene & Sanitation", "Security & Defense", "Navigation & Documents", "Pets",
    )

    val items = listOf(
        // Water
        SeedItem("Water", "Drinking & sanitation water", "gal", PER_PERSON_PER_DAY, 1.0, OFFICIAL, infant = 1.0, water = WaterRole.STORED),
        SeedItem("Water", "Pet water", "gal", PER_PET_PER_DAY, 0.5, OFFICIAL, water = WaterRole.STORED),
        SeedItem("Water", "Water treatment capacity", "gal", PER_PERSON_PER_DAY, 1.0, OFFICIAL, infant = 1.0, water = WaterRole.TREATMENT),
        SeedItem("Water", "Water filter", "each", PER_HOUSEHOLD, 1.0, RULE_OF_THUMB),
        SeedItem("Water", "Spare filter cartridges", "each", PER_HOUSEHOLD, 1.0, RULE_OF_THUMB),
        SeedItem("Water", "Purification tablets or unscented bleach", "set", PER_HOUSEHOLD, 1.0, OFFICIAL),
        SeedItem("Water", "Collapsible water container", "each", PER_HOUSEHOLD, 2.0, RULE_OF_THUMB),
        SeedItem("Water", "Rain collection barrel or tarp", "each", PER_HOUSEHOLD, 1.0, RULE_OF_THUMB, Scenario.BUG_IN),
        // Food
        SeedItem("Food", "Food", "kcal", PER_PERSON_PER_DAY, 2000.0, OFFICIAL, child = 0.7),
        SeedItem("Food", "Infant formula", "day's supply", PER_INFANT_PER_DAY, 1.0, RULE_OF_THUMB),
        SeedItem("Food", "Manual can opener", "each", PER_HOUSEHOLD, 1.0, OFFICIAL),
        // Medical
        SeedItem("Medical", "Prescription medications", "days' supply", PLAN_DAYS_MIN, 7.0, OFFICIAL),
        SeedItem("Medical", "First aid kit", "each", PER_HOUSEHOLD, 1.0, OFFICIAL),
        SeedItem("Medical", "Extra eyeglasses (adjust for wearers)", "pair", PER_HOUSEHOLD, 1.0, OFFICIAL),
        SeedItem("Medical", "N95 dust masks", "each", PER_PERSON, 5.0, RULE_OF_THUMB),
        // Shelter & Warmth
        SeedItem("Shelter & Warmth", "Sleeping bag or blanket", "each", PER_PERSON, 1.0, OFFICIAL, infant = 1.0),
        SeedItem("Shelter & Warmth", "Change of clothes and footwear", "set", PER_PERSON, 1.0, OFFICIAL, infant = 1.0),
        SeedItem("Shelter & Warmth", "Duct tape", "roll", PER_HOUSEHOLD, 1.0, OFFICIAL),
        SeedItem("Shelter & Warmth", "Plastic sheeting", "sheet", PER_HOUSEHOLD, 1.0, OFFICIAL),
        // Fire & Cooking
        SeedItem("Fire & Cooking", "Lighter or waterproof matches", "each", PER_HOUSEHOLD, 3.0, RULE_OF_THUMB),
        SeedItem("Fire & Cooking", "Cooking fuel (1 day's fuel)", "day's fuel", PER_HOUSEHOLD_PER_DAY, 1.0, RULE_OF_THUMB, Scenario.BUG_IN),
        SeedItem("Fire & Cooking", "ABC fire extinguisher", "each", PER_HOUSEHOLD, 1.0, OFFICIAL, Scenario.BUG_IN),
        // Power & Comms
        SeedItem("Power & Comms", "Flashlight or headlamp", "each", PER_PERSON, 1.0, RULE_OF_THUMB),
        SeedItem("Power & Comms", "Spare batteries (per device)", "set", PER_DEVICE, 2.0, RULE_OF_THUMB),
        SeedItem("Power & Comms", "Hand-crank / NOAA radio", "each", PER_HOUSEHOLD, 1.0, OFFICIAL),
        SeedItem("Power & Comms", "Phone charger / power bank", "each", PER_PERSON, 1.0, OFFICIAL, child = 0.0),
        SeedItem("Power & Comms", "Whistle", "each", PER_PERSON, 1.0, OFFICIAL),
        // Tools & Repair
        SeedItem("Tools & Repair", "Wrench or pliers (utility shutoff)", "each", PER_HOUSEHOLD, 1.0, OFFICIAL),
        SeedItem("Tools & Repair", "Multi-tool or knife", "each", PER_PERSON, 1.0, RULE_OF_THUMB, child = 0.0),
        // Hygiene & Sanitation
        SeedItem("Hygiene & Sanitation", "Toilet paper", "roll", PER_PERSON_PER_PERIOD, 1.0, RULE_OF_THUMB, periodDays = 7),
        SeedItem("Hygiene & Sanitation", "Garbage bags", "bag", PER_HOUSEHOLD_PER_DAY, 1.0, RULE_OF_THUMB),
        SeedItem("Hygiene & Sanitation", "Soap, sanitizer, wipes", "each", PER_PERSON_PER_PERIOD, 1.0, RULE_OF_THUMB, periodDays = 14),
        SeedItem("Hygiene & Sanitation", "Feminine hygiene products (cycle supply)", "cycle", PER_PERSON_PER_PERIOD, 1.0, RULE_OF_THUMB, periodDays = 28, child = 0.0),
        SeedItem("Hygiene & Sanitation", "Diapers", "each", PER_INFANT_PER_DAY, 10.0, RULE_OF_THUMB),
        // Navigation & Documents
        SeedItem("Navigation & Documents", "Document copies (waterproof container)", "set", PER_HOUSEHOLD, 1.0, OFFICIAL),
        SeedItem("Navigation & Documents", "Local paper maps", "each", PER_HOUSEHOLD, 1.0, OFFICIAL),
        SeedItem("Navigation & Documents", "Cash in small bills", "USD", FIXED, 200.0, RULE_OF_THUMB),
        // Pets
        SeedItem("Pets", "Pet food (1 day's ration)", "ration", PER_PET_PER_DAY, 1.0, OFFICIAL),
        SeedItem("Pets", "Pet medications", "days' supply", PET_PLAN_DAYS_MIN, 14.0, OFFICIAL),
        SeedItem("Pets", "Flea/tick/heartworm prevention", "month", PER_PET, 1.0, OFFICIAL),
        SeedItem("Pets", "Carrier or crate", "each", PER_PET, 1.0, OFFICIAL),
        SeedItem("Pets", "Leash, collar or harness", "each", PER_PET, 1.0, OFFICIAL),
        SeedItem("Pets", "Food and water bowls", "each", PER_PET, 1.0, OFFICIAL),
        SeedItem("Pets", "Litter and waste bags", "days' supply", PET_PLAN_DAYS_MIN, 14.0, OFFICIAL)
    )
}
