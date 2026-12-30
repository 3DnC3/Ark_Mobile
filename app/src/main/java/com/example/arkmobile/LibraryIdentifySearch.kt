package com.example.arkmobile

import java.io.File

/** One on-device label for a captured photo. Confidence is 0 to 1. */
data class LabelScore(
    val name: String,
    val confidence: Float,
)

/**
 * Shared helpers for the Identify flow: which library text files are
 * searchable (also used by RAG retrieval), how a photo's labels or a typed
 * description are reduced to search terms, and the could-not-identify
 * fallback wording. Passage matching/scoring now lives in the identify
 * package on top of RagRetriever.
 */
object LibraryIdentifySearch {

    const val COULD_NOT_IDENTIFY =
        "Could not identify. Is there any additional information you can provide? " +
            "(color, size, location, markings, or a clearer close-up photo)"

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

    /**
     * Subjects that are not a plant: medicine and animals. A confident hit
     * here, with no plant-like label, still rejects a plant identification.
     */
    private val hardNonPlantLabels = setOf(
        "pill", "tablet", "capsule", "medicine", "medication", "drug",
        "dog", "cat", "bird", "fish",
    )

    /**
     * Objects that often share the frame with a plant (a person, a hand
     * holding a leaf, a bottle, a phone). They are context. They are not
     * proof that the photograph contains no plant.
     */
    private val backgroundObjectLabels = setOf(
        "person", "man", "woman", "hand", "finger", "bottle", "phone",
        "car", "computer", "screenshot",
    )

    /**
     * True when any confident ML Kit label is plant-like (the generic
     * vegetation vocabulary above). Used only as one corroborating signal
     * for accepting BioCLIP plant candidates — never as an identification.
     */
    fun hasPlantLikeLabel(labels: List<LabelScore>): Boolean =
        labels.any {
            it.confidence >= MAIN_OBJECT_CONFIDENCE && it.name.trim().lowercase() in genericLabels
        }

    /**
     * True when a confident label names medicine or an animal. A person,
     * hand, bottle, phone, or other background object does not count.
     * Callers must still keep a plant-like label from being thrown out.
     */
    fun hasNonPlantVetoLabel(labels: List<LabelScore>): Boolean =
        labels.any {
            it.confidence >= MAIN_OBJECT_CONFIDENCE && it.name.trim().lowercase() in hardNonPlantLabels
        }

    /** True when a confident label is a background object rather than the plant itself. */
    fun hasBackgroundObjectLabel(labels: List<LabelScore>): Boolean =
        labels.any {
            it.confidence >= MAIN_OBJECT_CONFIDENCE && it.name.trim().lowercase() in backgroundObjectLabels
        }

    /**
     * Hard non-plant subject and no plant-like label. This is the only ML Kit
     * result that blocks plant naming on its own. Background objects do not.
     */
    fun blocksPlantIdentification(labels: List<LabelScore>): Boolean =
        hasNonPlantVetoLabel(labels) && !hasPlantLikeLabel(labels)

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

    private const val MAIN_OBJECT_CONFIDENCE = 0.70f
}
