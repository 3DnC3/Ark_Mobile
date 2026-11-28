package com.example.arkmobile

import kotlin.math.roundToInt

/** One on-device label for a captured photo. Confidence is 0 to 1. */
data class LabelScore(
    val name: String,
    val confidence: Float,
)

/** A searchable chunk of the offline library. */
data class LibraryPassage(
    val sourceName: String,
    val text: String,
)

/** A library passage that mentioned one of the photo labels. */
data class IdentifyHit(
    val sourceName: String,
    val excerpt: String,
    val eatNotes: List<String>,
    val avoidNotes: List<String>,
    val score: Int,
)

/**
 * Matches photo labels against offline library text and writes the field answer.
 * Edibility is quoted from the library. The matcher does not invent it.
 */
object LibraryIdentifySearch {

    private val genericLabels = setOf(
        "plant", "plants", "flower", "flowers", "petal", "petals",
        "leaf", "leaves", "tree", "trees", "grass", "sky", "cloud",
        "nature", "outdoor", "outdoors", "green", "vegetation", "flora",
        "garden", "soil", "ground", "field", "landscape", "sunlight",
        "close-up", "macro", "food",
    )

    private val avoidPattern = Regex(
        "(?i)poison|toxic|deadly|venom|inedible|not edible|do not eat|don't eat|cannot be eaten|can't be eaten|unsafe to eat",
    )
    private val eatPattern = Regex(
        "(?i)edible|can be eaten|safe to eat|\\beaten\\b|\\beat\\b",
    )

    fun usefulLabels(labels: List<LabelScore>): List<String> {
        return labels
            .filter { it.confidence >= 0.5f && it.name.length >= 3 }
            .map { it.name.trim() }
            .filter { it.lowercase() !in genericLabels }
            .distinctBy { it.lowercase() }
            .take(5)
    }

    fun search(passages: List<LibraryPassage>, labels: List<String>, maxHits: Int = 3): List<IdentifyHit> {
        if (labels.isEmpty()) return emptyList()
        return passages.mapNotNull { passage ->
            val matched = labels.mapNotNull { label ->
                findExcerpt(passage.text, label)?.let { label to it }
            }
            if (matched.isEmpty()) return@mapNotNull null
            val excerpt = matched.maxBy { it.first.length }.second
            val sentences = excerpt.split(Regex("(?<=[.!?])\\s+"))
            IdentifyHit(
                sourceName = displayName(passage.sourceName),
                excerpt = excerpt,
                eatNotes = sentences.filter { isEat(it) }.distinct().take(3),
                avoidNotes = sentences.filter { isAvoid(it) }.distinct().take(3),
                score = matched.size,
            )
        }.sortedByDescending { it.score }.take(maxHits)
    }

    fun report(
        labels: List<LabelScore>,
        hits: List<IdentifyHit>,
        libraryHasText: Boolean,
        labelingFailed: Boolean,
    ): String = buildString {
        append("Identification\n\n")
        if (labelingFailed || labels.isEmpty()) {
            append("The on-device reader could not label this photo.\n")
        } else {
            append("Camera labels: ")
            append(labels.joinToString(", ") { label ->
                "${label.name} (${(label.confidence * 100f).roundToInt()}%)"
            })
            append(".\n")
        }
        append("\n")
        if (!libraryHasText) {
            append("The offline library has no extracted text to compare. Import a field guide, then identify again.\n\n")
            append("Edibility is unknown. Do not eat it.")
            return@buildString
        }
        val terms = usefulLabels(labels)
        if (terms.isEmpty() && !labelingFailed && labels.isNotEmpty()) {
            append("These labels are too general to match a species in the offline library.\n\n")
            append("Edibility is unknown. Do not eat it.")
            return@buildString
        }
        if (hits.isEmpty()) {
            append("Nothing in the offline library matched ")
            append(terms.joinToString(", ").ifBlank { "this photo" })
            append(".\n\nEdibility is unknown. Do not eat it.")
            return@buildString
        }
        append("Offline library\n")
        for (hit in hits) {
            append("\n")
            append(hit.sourceName)
            append("\n")
            append(hit.excerpt)
            append("\n")
        }
        append("\n")
        val avoid = hits.flatMap { it.avoidNotes }.distinct()
        val eat = hits.flatMap { it.eatNotes }.distinct()
        when {
            avoid.isNotEmpty() && eat.isNotEmpty() -> {
                append("The library has both eat and avoid notes. Do not eat it until you can tell which note fits.\n")
                append("Avoid: ")
                append(avoid.joinToString(" "))
                append("\nEat: ")
                append(eat.joinToString(" "))
            }
            avoid.isNotEmpty() -> {
                append("Avoid. The library marks it as unsafe.\n")
                append(avoid.joinToString("\n"))
            }
            eat.isNotEmpty() -> {
                append("The library says it can be eaten:\n")
                append(eat.joinToString("\n"))
                append("\nMatch the whole guide to this photo before you eat any of it.")
            }
            else -> append("The library names a match and does not say whether it is edible or poisonous. Do not eat it.")
        }
    }

    private fun findExcerpt(text: String, label: String): String? {
        val pattern = Regex("(?i)(?<![\\p{L}\\p{N}])" + Regex.escape(label) + "(?![\\p{L}\\p{N}])")
        val match = pattern.find(text) ?: return null
        val start = (match.range.first - 180).coerceAtLeast(0)
        val end = (match.range.last + 1 + 280).coerceAtMost(text.length)
        return text.substring(start, end).replace(Regex("\\s+"), " ").trim()
    }

    private fun isAvoid(sentence: String): Boolean = avoidPattern.containsMatchIn(sentence)

    private fun isEat(sentence: String): Boolean = !isAvoid(sentence) && eatPattern.containsMatchIn(sentence)

    private fun displayName(fileName: String): String {
        return fileName
            .removeSuffix(".extracted.txt")
            .removeSuffix(".txt")
            .removeSuffix(".md")
    }
}
