package com.example.arkmobile

import java.io.File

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
 * Matches photo labels or a typed description against offline library text.
 * A result is a quoted passage. No passage means [COULD_NOT_IDENTIFY].
 */
object LibraryIdentifySearch {

    const val COULD_NOT_IDENTIFY =
        "Could not identify. What do you see, or what name do you think it has?"

    private val genericLabels = setOf(
        "plant", "plants", "flower", "flowers", "petal", "petals",
        "leaf", "leaves", "tree", "trees", "grass", "sky", "cloud",
        "nature", "outdoor", "outdoors", "green", "vegetation", "flora",
        "garden", "soil", "ground", "field", "landscape", "sunlight",
        "close-up", "macro", "food", "vegetable", "vegetables", "fruit",
        "fruits", "forest", "branch", "twig", "jungle", "prairie", "swamp",
        "farm", "flowerpot", "trunk",
    )

    private val explanationSkip = setOf(
        "the", "and", "for", "are", "but", "not", "you", "your", "this", "that",
        "with", "from", "have", "has", "was", "were", "what", "how", "its",
        "think", "thought", "looks", "look", "like", "maybe", "could", "would",
        "should", "something", "please", "about", "into", "than", "then", "them",
        "they", "there", "here", "where", "when", "which", "while", "because",
        "just", "very", "really", "also", "can", "did", "does", "some", "kind",
        "sort", "type", "around", "growing", "found", "seen", "called", "name",
        "might", "photo", "picture", "image", "identify", "object", "thing",
        "things", "one", "got", "get", "let", "know", "help", "want", "see",
        "saw", "yes", "yeah", "dont",
    )

    private val avoidPattern = Regex(
        "(?i)poison|toxic|deadly|venom|inedible|not edible|do not eat|don't eat|cannot be eaten|can't be eaten|unsafe to eat",
    )
    private val eatPattern = Regex(
        "(?i)edible|can be eaten|safe to eat|\\beaten\\b|\\beat\\b",
    )

    /** The single highest-confidence specific label. Other guesses are not searched. */
    fun usefulLabels(labels: List<LabelScore>): List<String> {
        val top = labels.maxByOrNull { it.confidence } ?: return emptyList()
        val name = top.name.trim()
        if (top.confidence < MAIN_OBJECT_CONFIDENCE || name.length < 3) return emptyList()
        if (name.lowercase() in genericLabels) return emptyList()
        return listOf(name)
    }

    /** One name or phrase from a person's description. Loose extra words are not searched. */
    fun explanationTerms(text: String): List<String> {
        val words = text.trim().split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.length >= 3 && it.lowercase() !in explanationSkip }
        if (words.isEmpty()) return emptyList()
        val specific = words.filter { it.lowercase() !in genericLabels }
        if (specific.isEmpty()) return emptyList()
        val phrase = if (words.size > 1) words.take(6).joinToString(" ") else specific.single()
        return listOf(phrase)
    }

    /**
     * Extracted document text, legacy sidecars, and txt or markdown filed in the library.
     * Database files and the extracted-text folder itself are not walked.
     */
    fun textFiles(libraryDir: File, limit: Int = 80): List<File> {
        if (!libraryDir.isDirectory || limit <= 0) return emptyList()
        val found = mutableListOf<File>()
        fun add(file: File) {
            if (!file.isFile || file.length() == 0L || file.name.endsWith(".partial")) return
            found += file
        }
        val extracted = File(libraryDir, "documents/extracted")
        File(extracted, "by-id").listFiles()
            ?.filter { it.extension.equals("txt", true) }
            ?.sortedBy { it.name }
            ?.forEach { add(it) }
        extracted.listFiles()?.sortedBy { it.name }?.filter { it.name.endsWith(".extracted.txt") }?.forEach { add(it) }
        libraryDir.walkTopDown()
            .onEnter { dir -> dir.name != "databases" && dir.name != "extracted" }
            .forEach { file ->
                if (found.size >= limit) return@forEach
                val ext = file.extension.lowercase()
                if (file.isFile && (ext == "txt" || ext == "md" || ext == "markdown")) add(file)
            }
        return found.distinctBy { it.absolutePath }.take(limit)
    }

    fun search(passages: List<LibraryPassage>, labels: List<String>, maxHits: Int = 2): List<IdentifyHit> {
        if (labels.isEmpty()) return emptyList()
        return passages.mapNotNull { passage ->
            val label = labels
                .filter { isAbout(passage.sourceName, passage.text, it) }
                .maxByOrNull { it.length }
                ?: return@mapNotNull null
            val sentences = sentencesContaining(passage.text, label).take(3)
            if (sentences.isEmpty()) return@mapNotNull null
            val titled = if (wordPattern(label).containsMatchIn(passage.sourceName)) 2 else 0
            IdentifyHit(
                sourceName = displayName(passage.sourceName),
                excerpt = sentences.joinToString(" "),
                eatNotes = sentences.filter { isEat(it) }.distinct().take(3),
                avoidNotes = sentences.filter { isAvoid(it) }.distinct().take(3),
                score = sentences.size + titled,
            )
        }.sortedByDescending { it.score }.take(maxHits)
    }

    /**
     * A long guide that merely mentions the object is not a match.
     * The source name, two mentions, or a short passage that is itself about the object, is.
     */
    internal fun isAbout(sourceName: String, text: String, label: String): Boolean {
        val mentioned = sentencesContaining(text, label)
        val count = mentioned.sumOf { wordPattern(label).findAll(it).count() }
        if (count == 0) return false
        if (wordPattern(label).containsMatchIn(sourceName)) return true
        if (count >= 2) return true
        return text.length <= 500
    }

    /** The passages are the whole answer. An empty list is [COULD_NOT_IDENTIFY]. */
    fun report(hits: List<IdentifyHit>): String {
        if (hits.isEmpty()) return COULD_NOT_IDENTIFY
        return buildString {
            append("Offline library")
            for (hit in hits) {
                append("\n\n")
                append(hit.sourceName)
                append("\n")
                append(hit.excerpt)
            }
        }
    }

    private fun wordPattern(label: String): Regex {
        return Regex("(?i)(?<![\\p{L}\\p{N}])" + Regex.escape(label) + "(?![\\p{L}\\p{N}])")
    }

    private fun sentencesContaining(text: String, label: String): List<String> {
        val parts = text.split(Regex("(?<=[.!?])\\s+"))
            .map { it.replace(Regex("\\s+"), " ").trim() }
            .filter { it.isNotEmpty() }
        val chunks = if (parts.isEmpty()) listOf(text.trim()) else parts
        val pattern = wordPattern(label)
        return chunks.filter { pattern.containsMatchIn(it) }
    }

    private fun isAvoid(sentence: String): Boolean = avoidPattern.containsMatchIn(sentence)

    private fun isEat(sentence: String): Boolean = !isAvoid(sentence) && eatPattern.containsMatchIn(sentence)

    private const val MAIN_OBJECT_CONFIDENCE = 0.70f

    private fun displayName(fileName: String): String {
        return fileName
            .removeSuffix(".extracted.txt")
            .removeSuffix(".txt")
            .removeSuffix(".md")
    }
}
