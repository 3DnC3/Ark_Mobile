package com.example.arkmobile.importing

import com.example.arkmobile.library.LibraryPaths
import java.util.Locale

/**
 * Offline whole-token scorer for the nine library categories.
 *
 * Body phrases score 2 and body words score 1, with at most 3 hits per term and a body cap of 6.
 * A filename anchor scores 10 and a supporting filename word scores 6, each term once.
 * Phrase spans are not scored again as words. Generic words are not vocabulary.
 * Filename evidence is ignored unless that category already has body points.
 * A category is accepted only when its body score is at least 4, its total is at least 8,
 * it leads the next category by at least 6, and the next score is under half of the best.
 * One keyword, a filename alone, or a document under 24 tokens stays uncategorized.
 * 09_Review_Unclassified is not a result.
 */
internal object DocumentCategoryClassifier {

    const val BODY_CAP = 6
    const val TERM_CAP = 3
    const val PHRASE_POINTS = 2
    const val WORD_POINTS = 1
    const val ANCHOR_POINTS = 10
    const val SUPPORT_POINTS = 6
    const val MIN_BODY = 4
    const val MIN_TOTAL = 8
    const val MIN_MARGIN = 6
    const val MIN_TOKENS = 24

    private val acceptedIds = LibraryPaths.categoryLabels.map { it.first }.toSet()

    fun classify(fileName: String, fullText: String): String? {
        val body = tokenize(fullText)
        if (body.size < MIN_TOKENS) return null
        val fileTokens = tokenize(fileName.substringBeforeLast('.'))
        val scores = lexicons.map { lexicon -> score(lexicon, body, fileTokens) }
        if (scores.all { it.body == 0 }) return null
        val best = scores.maxBy { it.total }
        if (best.body < MIN_BODY || best.total < MIN_TOTAL) return null
        if (best.id !in acceptedIds) return null
        val second = scores.filter { it.id != best.id }.maxOfOrNull { it.total } ?: 0
        if (best.total - second < MIN_MARGIN) return null
        if (second * 2 >= best.total) return null
        return best.id
    }

    internal fun tokenize(raw: String): List<String> {
        val lower = raw.lowercase(Locale.ROOT)
        val tokens = ArrayList<String>()
        val current = StringBuilder()
        fun flush() {
            if (current.isNotEmpty()) {
                tokens += current.toString()
                current.clear()
            }
        }
        var index = 0
        while (index < lower.length) {
            val ch = lower[index]
            if (ch.isLetterOrDigit()) {
                current.append(ch)
                index += 1
                continue
            }
            if (ch == '-' && current.isNotEmpty() && index + 1 < lower.length && lower[index + 1].isLetterOrDigit()) {
                current.append(ch)
                index += 1
                continue
            }
            flush()
            index += 1
        }
        flush()
        return tokens
    }

    private fun score(lexicon: Lexicon, body: List<String>, fileTokens: List<String>): CategoryScore {
        val covered = BooleanArray(body.size)
        var phrasePoints = 0
        for (phrase in lexicon.phrases) {
            var hits = 0
            var index = 0
            while (index + phrase.size <= body.size) {
                var matched = true
                for (offset in phrase.indices) {
                    if (body[index + offset] != phrase[offset]) {
                        matched = false
                        break
                    }
                }
                if (!matched) {
                    index += 1
                    continue
                }
                hits += 1
                for (offset in phrase.indices) covered[index + offset] = true
                index += phrase.size
            }
            if (hits > 0) phrasePoints += minOf(hits, TERM_CAP) * PHRASE_POINTS
        }
        var wordPoints = 0
        for (word in lexicon.words) {
            var hits = 0
            for (index in body.indices) {
                if (!covered[index] && body[index] == word) hits += 1
            }
            if (hits > 0) wordPoints += minOf(hits, TERM_CAP) * WORD_POINTS
        }
        val bodyScore = minOf(BODY_CAP, phrasePoints + wordPoints)
        if (bodyScore == 0) return CategoryScore(lexicon.id, 0, 0)
        val present = fileTokens.toSet()
        var filenameScore = 0
        for (anchor in lexicon.anchors) {
            if (anchor in present) filenameScore += ANCHOR_POINTS
        }
        for (support in lexicon.support) {
            if (support in present && support !in lexicon.anchors) filenameScore += SUPPORT_POINTS
        }
        return CategoryScore(lexicon.id, bodyScore, filenameScore)
    }

    private data class CategoryScore(val id: String, val body: Int, val filename: Int) {
        val total: Int get() = body + filename
    }

    private class Lexicon(
        val id: String,
        val anchors: Set<String>,
        val support: Set<String>,
        val phrases: List<List<String>>,
        val words: Set<String>,
    )

    private val lexicons = listOf(
        Lexicon(
            id = "02_Medical_Health",
            anchors = setOf(
                "dentist", "dental", "dentistry", "doctor", "physician", "medicine",
                "medicines", "medical", "hospital", "clinic", "nursing", "pharmacy",
            ),
            support = setOf(
                "tooth", "teeth", "cavity", "molar", "enamel", "gingivitis",
                "diagnosis", "symptom", "patient", "surgery", "anatomy",
            ),
            phrases = listOf(
                listOf("oral", "hygiene"),
                listOf("dental", "caries"),
                listOf("blood", "pressure"),
                listOf("where", "there", "is", "no", "doctor"),
            ),
            words = setOf(
                "dentist", "dental", "dentistry", "tooth", "teeth", "cavity", "molar",
                "enamel", "gingivitis", "gum", "gums", "physician", "doctor", "medicine",
                "medicines", "medical", "clinical", "patient", "surgery", "disease", "antibiotic",
                "infection", "anatomy", "pharmacy", "dosage", "diagnosis", "symptom",
                "hygiene", "caries", "periodontal", "orthodontic", "treatment",
            ),
        ),
        Lexicon(
            id = "01_Preparedness_Survival",
            anchors = setOf("survival", "preparedness", "bushcraft", "evasion"),
            support = setOf(
                "army", "military", "shelter", "navigation", "compass", "ration",
                "wilderness", "infantry", "bivouac",
            ),
            phrases = listOf(
                listOf("field", "manual"),
                listOf("water", "purification"),
                listOf("survival", "kit"),
                listOf("fire", "starting"),
            ),
            words = setOf(
                "survival", "shelter", "navigation", "compass", "signaling", "signal",
                "ration", "rations", "bivouac", "wilderness", "evasion", "camouflage",
                "purification", "firecraft", "snare", "snares", "forage", "foraging",
                "patrol", "canteen", "hypothermia", "orienteering",
            ),
        ),
        Lexicon(
            id = "03_Food_Cooking",
            anchors = setOf("recipe", "recipes", "cooking", "cookbook"),
            support = setOf("ingredient", "ingredients", "bake", "baking", "flour", "oven"),
            phrases = listOf(
                listOf("baking", "soda"),
                listOf("cast", "iron"),
            ),
            words = setOf(
                "recipe", "recipes", "cooking", "ingredient", "ingredients", "bake",
                "baking", "flour", "oven", "tablespoon", "teaspoon", "saute", "broth",
                "cuisine", "culinary",
            ),
        ),
        Lexicon(
            id = "04_Engineering_Technology",
            anchors = setOf("schematic", "welding", "electronics"),
            support = setOf("circuit", "voltage", "resistor", "transistor", "torque", "lathe"),
            phrases = listOf(listOf("circuit", "diagram")),
            words = setOf(
                "circuit", "voltage", "resistor", "transistor", "schematic", "torque",
                "welding", "lathe", "capacitor", "electronics", "schematics",
            ),
        ),
        Lexicon(
            id = "05_Science_Education",
            anchors = setOf("physics", "chemistry", "algebra"),
            support = setOf("molecule", "hypothesis", "photosynthesis", "electron", "neutron"),
            phrases = listOf(listOf("periodic", "table")),
            words = setOf(
                "physics", "chemistry", "algebra", "molecule", "hypothesis",
                "photosynthesis", "electron", "neutron", "experiment", "laboratory",
            ),
        ),
        Lexicon(
            id = "06_Nature_Outdoor_Geography",
            anchors = setOf("wildlife", "geology", "hiking"),
            support = setOf("habitat", "watershed", "trail", "forest"),
            phrases = listOf(listOf("national", "park")),
            words = setOf(
                "habitat", "wildlife", "watershed", "geology", "trail", "hiking",
                "mammal", "forest", "species",
            ),
        ),
        Lexicon(
            id = "07_Security_Privacy",
            anchors = setOf("encryption", "malware", "privacy"),
            support = setOf("ciphertext", "password", "firewall", "phishing"),
            phrases = listOf(
                listOf("public", "key"),
                listOf("private", "key"),
            ),
            words = setOf(
                "encryption", "ciphertext", "malware", "password", "privacy",
                "firewall", "phishing", "cryptography",
            ),
        ),
        Lexicon(
            id = "08_General_Reference",
            anchors = setOf("dictionary", "encyclopedia", "thesaurus"),
            support = setOf("glossary", "almanac"),
            phrases = listOf(listOf("word", "origin")),
            words = setOf("dictionary", "encyclopedia", "thesaurus", "glossary", "almanac"),
        ),
        Lexicon(
            id = "09_Other_Interests",
            anchors = setOf("chess", "knitting", "origami"),
            support = setOf("fiction", "poetry", "guitar"),
            phrases = listOf(listOf("chess", "opening")),
            words = setOf("chess", "knitting", "origami", "fiction", "poetry", "guitar"),
        ),
    )
}
