package com.example.arkmobile.locker.data

import com.example.arkmobile.locker.data.RuleType.*
import com.example.arkmobile.locker.data.Basis.*

data class SeedItem(
    val category: String, val name: String, val unit: String,
    val rule: RuleType, val basis: Basis,
    val scenario: Scenario = Scenario.BOTH,
    val periodDays: Int = 7,
    val water: WaterRole = WaterRole.NONE,
) {
    fun toEntity(categoryId: Long) = ItemEntity(
        categoryId = categoryId, name = name, unit = unit, ruleType = rule,
        periodDays = periodDays, waterRole = water, basis = basis, scenario = scenario,
    )
}

object SeedData {
    val categories = listOf(
        "Water", "Food", "First Aid & Emergency Care", "Medical & Health", "Medicines",
        "Shelter & Warmth", "Fire & Cooking", "Power & Comms", "Tools & Repair", "Hygiene & Sanitation",
        "Navigation & Documents", "Security & Defense", "Pet Supplies", "Miscellaneous", "Entertainment"
    )

    val items = listOf(
        SeedItem("Water", "Travel Water", "Gallon (GAL)", PER_PERSON_PER_DAY, OFFICIAL, water = WaterRole.STORED),
        SeedItem("Water", "Water Treatment System", "Each (EA)", PER_LOCATION, OFFICIAL),
        SeedItem("Water", "Water treatment replacement cartridges", "Each (EA)", PER_LOCATION, RULE_OF_THUMB),
        SeedItem("Water", "Purification tablets", "Set (SET)", PER_LOCATION, OFFICIAL),
        SeedItem("Water", "Unscented bleach", "Other (OTHER)", PER_LOCATION, OFFICIAL),
        SeedItem("Water", "Water container", "Each (EA)", PER_ADULT_CHILD_PET, RULE_OF_THUMB),
        SeedItem("Water", "Rain collection system", "Each (EA)", PER_LOCATION, RULE_OF_THUMB, Scenario.BUG_IN),
        SeedItem("Food", "Food", "Other (OTHER)", PER_PERSON_PER_DAY, OFFICIAL),
        SeedItem("Food", "Infant formula", "Other (OTHER)", PER_INFANT_PER_DAY, RULE_OF_THUMB),
        SeedItem("Food", "Manual can opener", "Each (EA)", PER_LOCATION, OFFICIAL),
        SeedItem("First Aid & Emergency Care", "First aid kit", "Each (EA)", PER_LOCATION, OFFICIAL),
        SeedItem("Medicines", "Prescription medications", "Other (OTHER)", PLAN_DAYS_MIN, OFFICIAL),
        SeedItem("Medical & Health", "Extra eyeglasses (adjust for wearers)", "Pair (PR)", PER_LOCATION, OFFICIAL),
        SeedItem("Medical & Health", "N95 dust masks", "Each (EA)", PER_PERSON, RULE_OF_THUMB),
        SeedItem("Shelter & Warmth", "Sleeping bag or blanket", "Each (EA)", PER_PERSON, OFFICIAL),
        SeedItem("Shelter & Warmth", "Change of clothes and footwear", "Set (SET)", PER_PERSON, OFFICIAL),
        SeedItem("Shelter & Warmth", "Duct tape", "Roll (ROLL)", PER_LOCATION, OFFICIAL),
        SeedItem("Shelter & Warmth", "Plastic sheeting", "Each (EA)", PER_LOCATION, OFFICIAL),
        SeedItem("Fire & Cooking", "Lighter or waterproof matches", "Each (EA)", PER_LOCATION, RULE_OF_THUMB),
        SeedItem("Fire & Cooking", "Cooking fuel (1 day's fuel)", "Other (OTHER)", PER_HOUSEHOLD_PER_DAY, RULE_OF_THUMB, Scenario.BUG_IN),
        SeedItem("Fire & Cooking", "ABC fire extinguisher", "Each (EA)", PER_LOCATION, OFFICIAL, Scenario.BUG_IN),
        SeedItem("Power & Comms", "Flashlight or headlamp", "Each (EA)", PER_PERSON, RULE_OF_THUMB),
        SeedItem("Power & Comms", "Hand-crank / NOAA radio", "Each (EA)", PER_LOCATION, OFFICIAL),
        SeedItem("Power & Comms", "Phone charger / power bank", "Each (EA)", PER_PERSON, OFFICIAL),
        SeedItem("Power & Comms", "Whistle", "Each (EA)", PER_PERSON, OFFICIAL),
        SeedItem("Tools & Repair", "Wrench or pliers (utility shutoff)", "Each (EA)", PER_LOCATION, OFFICIAL),
        SeedItem("Tools & Repair", "Multi-tool or knife", "Each (EA)", PER_PERSON, RULE_OF_THUMB),
        SeedItem("Hygiene & Sanitation", "Toilet paper", "Roll (ROLL)", PER_PERSON_PER_PERIOD, RULE_OF_THUMB, periodDays = 7),
        SeedItem("Hygiene & Sanitation", "Garbage bags", "Bag (BG)", PER_HOUSEHOLD_PER_DAY, RULE_OF_THUMB),
        SeedItem("Hygiene & Sanitation", "Soap, sanitizer, wipes", "Each (EA)", PER_PERSON_PER_PERIOD, RULE_OF_THUMB, periodDays = 14),
        SeedItem("Hygiene & Sanitation", "Feminine hygiene products (cycle supply)", "Other (OTHER)", PER_PERSON_PER_PERIOD, RULE_OF_THUMB, periodDays = 28),
        SeedItem("Hygiene & Sanitation", "Diapers", "Each (EA)", PER_INFANT_PER_DAY, RULE_OF_THUMB),
        SeedItem("Navigation & Documents", "Document copies (waterproof container)", "Set (SET)", PER_LOCATION, OFFICIAL),
        SeedItem("Navigation & Documents", "Local paper maps", "Each (EA)", PER_LOCATION, OFFICIAL),
        SeedItem("Navigation & Documents", "Cash in small bills", "Other (OTHER)", FIXED, RULE_OF_THUMB),
        SeedItem("Pet Supplies", "Pet food (1 day's ration)", "Ration (RAT)", PER_PET_PER_DAY, OFFICIAL),
        SeedItem("Medicines", "Pet medications", "Other (OTHER)", PET_PLAN_DAYS_MIN, OFFICIAL),
        SeedItem("Pet Supplies", "Flea/tick/heartworm prevention", "Other (OTHER)", PER_PET, OFFICIAL),
        SeedItem("Pet Supplies", "Carrier or crate", "Each (EA)", PER_PET, OFFICIAL),
        SeedItem("Pet Supplies", "Leash, collar or harness", "Each (EA)", PER_PET, OFFICIAL),
        SeedItem("Pet Supplies", "Food and water bowls", "Each (EA)", PER_PET, OFFICIAL),
        SeedItem("Pet Supplies", "Litter and waste bags", "Other (OTHER)", PET_PLAN_DAYS_MIN, OFFICIAL)
    )
}
