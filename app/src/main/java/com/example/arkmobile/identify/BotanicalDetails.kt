package com.example.arkmobile.identify

import com.example.arkmobile.library.PlantArticleMatch

/**
 * Structured botanical facts extracted directly from offline library passages.
 * Never invents medicinal uses, edibility claims, toxicity, or lookalikes.
 */
data class BotanicalDetails(
    val scientificName: String = "",
    val commonNames: List<String> = emptyList(),
    val family: String? = null,
    val characteristics: List<String> = emptyList(),
    val lookalikes: List<String> = emptyList(),
    val toxicLookalikes: List<String> = emptyList(),
    val habitatMatches: List<String> = emptyList(),
    val edibilityWarnings: List<String> = emptyList(),
)

/**
 * Extracts verified, quoted botanical details from retrieved offline passages.
 * Pure Kotlin so it is fully unit-testable.
 */
object BotanicalExtractor {

    private val FAMILY_EXPLICIT = Regex(
        """(?i)\bfamily\s*[:\-]\s*([A-Z][a-z]+aceae)\b""",
    )
    private val FAMILY_TOKEN = Regex("""\b([A-Z][a-z]{3,}aceae)\b""")

    private val LOOKALIKE_PATTERN = Regex(
        """(?i)look[\s-]?alike|similar[\s-]+(?:to|species)|confused\s+with|mistaken\s+for|resembles|often\s+confused|closely\s+related""",
    )
    private val TOXIC_PATTERN = Regex(
        """(?i)poison|toxic|deadly|fatal|venom|inedible|do not eat|don't eat|unsafe|hazardous|irritat""",
    )
    private val TRAIT_PATTERN = Regex(
        """(?i)\b(leaves?|petal|flower|stem|bark|trunk|berry|berries|fruit|seed|root|taproot|rosette|lobed|toothed|serrated|opposite|alternate|whorled|thorn|spine|sap|latex|hollow|hairy)\b""",
    )

    fun extractFamily(text: String): String? {
        FAMILY_EXPLICIT.find(text)?.groupValues?.getOrNull(1)?.let { return it }
        FAMILY_TOKEN.find(text)?.groupValues?.getOrNull(1)?.let { return it }
        return null
    }

    /** Extracts a small botanical family map from all available library passages. */
    fun familyByGenus(hits: List<ScoredHit>): Map<String, String> {
        val out = mutableMapOf<String, String>()
        for (scored in hits) {
            val haystack = "${scored.hit.source} ${scored.hit.locator} ${scored.hit.text}"
            val family = extractFamily(haystack) ?: continue
            val candidateTitle = scored.hit.locator.ifBlank {
                scored.hit.source.substringAfter("·", "").substringBefore("—").trim()
            }
            val genus = BioClipScoring.genusOf(candidateTitle)
            if (genus.isNotBlank() && genus !in out) {
                out[genus] = family
            }
        }
        return out
    }

    fun extract(
        scientificName: String,
        hits: List<ScoredHit>,
        context: PlantContext? = null,
    ): BotanicalDetails {
        val commonNames = mutableListOf<String>()
        val families = mutableListOf<String>()
        val allSentences = mutableListOf<String>()

        for (scored in hits) {
            val hit = scored.hit
            if (scientificName.isNotBlank()) {
                val titlePart = hit.source.substringAfter("·", hit.source)
                commonNames += PlantArticleMatch.aliases(titlePart, hit.text, scientificName)
            }
            extractFamily("${hit.source} ${hit.locator} ${hit.text}")?.let { families += it }
            allSentences += IdentifyScoring.sentencesOf(hit.text)
        }
        val distinctSentences = allSentences.distinct()

        val lookalikes = distinctSentences
            .filter { LOOKALIKE_PATTERN.containsMatchIn(it) }
            .take(3)
        val toxicLookalikes = lookalikes.filter { TOXIC_PATTERN.containsMatchIn(it) }

        val characteristics = distinctSentences
            .filter { TRAIT_PATTERN.containsMatchIn(it) && !LOOKALIKE_PATTERN.containsMatchIn(it) }
            .take(3)

        val edibilityWarnings = distinctSentences
            .filter { TOXIC_PATTERN.containsMatchIn(it) }
            .take(2)

        val habitatMatches = if (context != null && !context.isEmpty()) {
            val terms = context.matchingTerms()
            distinctSentences.filter { sentence ->
                val lower = sentence.lowercase()
                terms.any { term -> Regex("\\b${Regex.escape(term)}\\b").containsMatchIn(lower) }
            }.take(2)
        } else {
            emptyList()
        }

        return BotanicalDetails(
            scientificName = scientificName,
            commonNames = commonNames.distinctBy { it.lowercase() }.take(5),
            family = families.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key,
            characteristics = characteristics,
            lookalikes = lookalikes,
            toxicLookalikes = toxicLookalikes,
            habitatMatches = habitatMatches,
            edibilityWarnings = edibilityWarnings,
        )
    }
}
