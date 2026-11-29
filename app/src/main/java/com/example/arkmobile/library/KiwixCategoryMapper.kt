package com.example.arkmobile.library

/**
 * Maps Kiwix category terms, tags, and title keywords to Ark Mobile's 9 library categories.
 */
object KiwixCategoryMapper {

    fun mapCategory(kiwixCategory: String, title: String = ""): String {
        val catLower = kiwixCategory.lowercase().trim()
        val titleLower = title.lowercase().trim()
        val combined = "$catLower $titleLower"

        return when {
            // Preparedness & Survival (includes military/tactical preparedness)
            containsAny(combined, "survival", "preparedness", "first_aid", "disaster", "emergency", "bushcraft", "military", "army", "navy", "tactical", "defense") ->
                "01_Preparedness_Survival"

            // Medical & Health
            containsAny(combined, "medical", "health", "medicine", "doctor", "anatomy", "pharmacy", "disease", "nursing") ->
                "02_Medical_Health"

            // Food & Cooking
            containsAny(combined, "food", "cooking", "recipe", "cuisine", "baking", "agriculture", "farming", "culinary") ->
                "03_Food_Cooking"

            // Engineering & Technology
            containsAny(combined, "engineering", "technology", "stack_exchange", "computer", "electronics", "mechanics", "robotics", "software", "programming", "hardware") ->
                "04_Engineering_Technology"

            // Science & Education
            containsAny(combined, "science", "education", "phet", "physics", "chemistry", "mathematics", "math", "wikiversity", "wikibooks", "biology", "astronomy") ->
                "05_Science_Education"

            // Nature, Outdoor & Geography
            containsAny(combined, "geography", "nature", "outdoor", "wikivoyage", "travel", "map", "atlas", "geology", "wildlife", "environment") ->
                "06_Nature_Outdoor_Geography"

            // Security & Privacy
            containsAny(combined, "security", "privacy", "cryptography", "cybersecurity", "encryption", "surveillance") ->
                "07_Security_Privacy"

            // General Reference
            containsAny(combined, "wikipedia", "wiktionary", "wikisource", "gutenberg", "reference", "dictionary", "encyclopedia", "wikiquote", "wikinews") ->
                "08_General_Reference"

            // Other Interests
            else -> "09_Other_Interests"
        }
    }

    private fun containsAny(text: String, vararg keywords: String): Boolean {
        return keywords.any { text.contains(it) }
    }
}
