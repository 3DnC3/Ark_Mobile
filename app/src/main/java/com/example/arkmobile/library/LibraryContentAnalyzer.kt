package com.example.arkmobile.library

import java.util.Locale
import kotlin.math.min

/**
 * Result of the offline content analysis for one library file.
 *
 * [categoryId] is always one of the nine picker categories. It is the
 * confidently detected subject, or [LibraryPaths.OTHER_INTERESTS] when the
 * text is too short, too mixed, or too generic to prove a subject.
 * [detectedCategoryId] keeps the confident pick (null for the fallback) so
 * the UI can tell an inferred subject from the catch-all.
 */
data class LibraryContentProfile(
    val categoryId: String,
    val detectedCategoryId: String?,
    val confidence: Double,
    val contentType: String,
    val topics: List<String>,
    val summary: String,
    val wordCount: Int,
    /** Distinctive body and title words the local AI matches before opening the file. */
    val searchTerms: List<String> = emptyList(),
)

/**
 * Offline whole-document content analyzer.
 *
 * The analyzer is deliberately local and deterministic: it tokenizes the
 * extracted text, scores it against a weighted vocabulary for the nine
 * library categories, and accepts a subject only when three independent
 * signals agree:
 *
 *  - enough distinct subject terms (not one keyword),
 *  - enough total weight (a long document, not a filename),
 *  - a clear lead over the runner-up category.
 *
 * A short document, a filename with no body evidence, or mixed subject
 * matter falls back to Other Interests instead of being forced into a
 * wrong subject. The same analyzer chooses the download folder and the
 * topics/content type stored for retrieval, so the folder and the AI
 * metadata never disagree.
 */
object LibraryContentAnalyzer {

    private const val MAX_ANALYSIS_CHARS = 120_000
    private const val MIN_WORDS = 12
    private const val MIN_SCORE = 6.0
    private const val MIN_DISTINCT_TERMS = 3
    private const val MIN_CONFIDENCE = 0.58
    private const val MIN_MARGIN = 1.25
    private const val BODY_SCORE_FOR_TITLE = 6.0
    private const val MAX_TOPICS = 8
    private const val MAX_FREQUENT_TERMS = 200
    private const val MAX_RARE_TERMS = 200
    private const val META_MIN_SCORE = 4.0
    private const val META_MIN_CONFIDENCE = 0.55
    private const val META_MIN_MARGIN = 1.2

    private val mapExtensions = setOf("mbtiles", "gpx", "kml", "geojson")

    fun analyze(fileName: String, text: String, extension: String): LibraryContentProfile {
        val body = tokenize(text.take(MAX_ANALYSIS_CHARS))
        val title = tokenize(fileName.substringBeforeLast('.'))
        val wordCount = body.size
        val scored = lexicons.map { lexicon -> lexicon.id to score(lexicon, body, title) }
        val ranked = scored.sortedByDescending { it.second.value }
        val best = ranked.first()
        val second = ranked.getOrNull(1)?.second?.value ?: 0.0
        val bestValue = best.second.value
        val confidence = if (bestValue <= 0.0) 0.0 else bestValue / (bestValue + second)
        val margin = if (second <= 0.0) Double.MAX_VALUE else bestValue / second
        val detected = best.first.takeIf {
            wordCount >= MIN_WORDS &&
                bestValue >= MIN_SCORE &&
                best.second.bodyMatched >= MIN_DISTINCT_TERMS &&
                confidence >= MIN_CONFIDENCE &&
                margin >= MIN_MARGIN
        }
        val category = detected ?: LibraryPaths.OTHER_INTERESTS
        return LibraryContentProfile(
            categoryId = category,
            detectedCategoryId = detected,
            confidence = confidence.coerceIn(0.0, 1.0),
            contentType = contentType(extension, category, body),
            topics = topics(body, title),
            summary = summary(text, fileName),
            wordCount = wordCount,
            searchTerms = searchTerms(body, title),
        )
    }

    /**
     * Category hint from short metadata (a catalog title, an item name) before
     * the file is downloaded. The document gate needs a full body; a title
     * alone is weaker evidence, so this uses lower floors and only returns a
     * category when one subject clearly leads.
     */
    fun classifyMetadata(fileName: String, text: String): String? {
        val title = tokenize(fileName.substringBeforeLast('.'))
        val body = tokenize(text) + title
        if (body.isEmpty()) return null
        val scored = lexicons.map { lexicon -> lexicon.id to score(lexicon, body, title) }
        val ranked = scored.sortedByDescending { it.second.value }
        val best = ranked.first()
        val second = ranked.getOrNull(1)?.second?.value ?: 0.0
        val bestValue = best.second.value
        if (bestValue <= 0.0) return null
        val confidence = bestValue / (bestValue + second)
        val margin = if (second <= 0.0) Double.MAX_VALUE else bestValue / second
        return best.first.takeIf {
            bestValue >= META_MIN_SCORE &&
                best.second.bodyMatched >= 1 &&
                confidence >= META_MIN_CONFIDENCE &&
                margin >= META_MIN_MARGIN
        }
    }

    /** Whole-token tokenizer shared with the import classifier and tests. */
    internal fun tokenize(raw: String): List<String> {
        val lower = raw.lowercase(Locale.ROOT)
        val tokens = ArrayList<String>()
        val current = StringBuilder()
        fun flush() {
            if (current.isEmpty()) return
            val token = current.toString().trim('\'', '’')
            if (token.isNotEmpty()) tokens += token
            current.clear()
        }
        var index = 0
        while (index < lower.length) {
            val ch = lower[index]
            if (ch.isLetterOrDigit()) {
                current.append(ch)
                index += 1
                continue
            }
            val joinsWord = (ch == '-' || ch == '\'' || ch == '’') &&
                current.isNotEmpty() &&
                index + 1 < lower.length &&
                lower[index + 1].isLetterOrDigit()
            if (joinsWord) {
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

    private class Lexicon(
        val id: String,
        val scale: Double,
        val terms: Map<String, Double>,
        val prefixes: Map<String, Double>,
        val phrases: Map<List<String>, Double>,
    )

    private class CategoryScore(
        val value: Double,
        val bodyMatched: Int,
    )

    private fun lexicon(
        id: String,
        strong: Set<String>,
        medium: Set<String>,
        weak: Set<String>,
        phrases: Map<String, Double> = emptyMap(),
        scale: Double = 1.0,
    ): Lexicon {
        val terms = HashMap<String, Double>(strong.size + medium.size + weak.size)
        strong.forEach { terms[it] = 4.0 }
        medium.forEach { terms[it] = 2.5 }
        weak.forEach { terms[it] = 1.5 }
        val prefixes = HashMap<String, Double>()
        for ((term, weight) in terms) {
            val key = prefixKey(term) ?: continue
            prefixes[key] = maxOf(prefixes[key] ?: 0.0, weight)
        }
        val phraseTokens = phrases.mapKeys { (phrase, _) -> tokenize(phrase) }
            .filterKeys { it.isNotEmpty() }
        return Lexicon(id, scale, terms, prefixes, phraseTokens)
    }

    /** Six-character prefix so inflected forms share a root without matching unrelated words. */
    private fun prefixKey(term: String): String? {
        if (term.length < 6 || term.any { it == ' ' }) return null
        return term.take(6)
    }

    /** A matched term or phrase: its per-hit weight and how often it occurred. */
    private class Hit(val weight: Double, val count: Int)

    private fun score(lexicon: Lexicon, body: List<String>, title: List<String>): CategoryScore {
        if (body.isEmpty()) return CategoryScore(0.0, 0)
        val covered = BooleanArray(body.size)
        val hits = HashMap<String, Hit>()
        for ((phrase, weight) in lexicon.phrases) {
            var matches = 0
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
                matches += 1
                for (offset in phrase.indices) covered[index + offset] = true
                index += phrase.size
            }
            if (matches > 0) {
                val key = "phrase:" + phrase.joinToString(" ")
                val previous = hits[key]
                hits[key] = Hit(weight, (previous?.count ?: 0) + matches)
            }
        }
        for (index in body.indices) {
            if (covered[index]) continue
            val token = body[index]
            val exact = lexicon.terms[token]
            val key: String
            val weight: Double
            if (exact != null) {
                key = "word:$token"
                weight = exact
            } else {
                val prefix = prefixKey(token) ?: continue
                val prefixed = lexicon.prefixes[prefix] ?: continue
                key = "prefix:$prefix"
                weight = prefixed
            }
            val previous = hits[key]
            hits[key] = Hit(weight, (previous?.count ?: 0) + 1)
        }
        var bodyScore = 0.0
        for (hit in hits.values) {
            // Repeated mentions matter, but with diminishing returns so a
            // single over-used word cannot carry a whole category.
            bodyScore += hit.weight * (1.0 + min(hit.count - 1, 3) * 0.5)
        }
        bodyScore *= lexicon.scale
        val bodyMatched = hits.size
        if (bodyScore < BODY_SCORE_FOR_TITLE) return CategoryScore(bodyScore, bodyMatched)
        val titleHits = HashSet<String>()
        var titleScore = 0.0
        for (token in title) {
            val exact = lexicon.terms[token]
            if (exact != null) {
                if (titleHits.add("word:$token")) titleScore += exact
            } else {
                val prefix = prefixKey(token) ?: continue
                val prefixed = lexicon.prefixes[prefix] ?: continue
                if (titleHits.add("prefix:$prefix")) titleScore += prefixed
            }
        }
        return CategoryScore(bodyScore + titleScore * 1.5 * lexicon.scale, bodyMatched)
    }

    private fun contentType(extension: String, categoryId: String, body: List<String>): String {
        val ext = extension.lowercase(Locale.ROOT).removePrefix(".")
        if (ext == "zim") return "offline archive"
        if (ext in mapExtensions) return "map data"
        val tokens = body.toHashSet()
        fun hasAny(vararg hints: String): Int = hints.count { it in tokens }
        val subject = when {
            categoryId == "03_Food_Cooking" &&
                hasAny("recipe", "ingredients", "tablespoon", "teaspoon", "preheat", "bake", "serves", "simmer", "sauce") >= 3 ->
                "cookbook / recipe collection"
            categoryId == "02_Medical_Health" &&
                hasAny("symptom", "symptoms", "diagnosis", "treatment", "dosage", "patient", "prescription", "infection", "disease") >= 3 ->
                "medical reference"
            categoryId == "01_Preparedness_Survival" &&
                hasAny("chapter", "step", "warning", "procedure", "survival", "shelter", "compass") >= 3 ->
                "survival field manual"
            categoryId == "04_Engineering_Technology" &&
                hasAny("chapter", "step", "warning", "procedure", "install", "maintenance", "troubleshoot") >= 2 ->
                "technical manual"
            categoryId == "07_Security_Privacy" -> "security guide"
            categoryId == "06_Nature_Outdoor_Geography" -> "nature guide"
            categoryId == "05_Science_Education" &&
                hasAny("lesson", "exercise", "student", "course", "curriculum", "quiz") >= 2 ->
                "educational text"
            categoryId == "05_Science_Education" -> "science reference"
            categoryId == "08_General_Reference" -> "reference work"
            categoryId == "09_Other_Interests" &&
                hasAny("novel", "story", "character", "fiction", "poem", "poetry") >= 3 ->
                "fiction"
            categoryId == "09_Other_Interests" -> "general interest document"
            else -> null
        }
        if (subject != null) return subject
        return when (ext) {
            "pdf" -> "PDF document"
            "doc", "docx" -> "word document"
            "epub" -> "ebook"
            "csv" -> "data table"
            "json", "xml", "yaml", "yml" -> "structured data"
            "html", "htm" -> "web page"
            "txt", "md", "markdown" -> "text document"
            else -> "library file"
        }
    }

    private fun summary(text: String, fileName: String): String {
        val clean = text.replace(Regex("\\s+"), " ").trim()
        if (clean.isEmpty()) return fileName.substringBeforeLast('.').take(240)
        val sentences = clean.split(Regex("(?<=[.!?])\\s+")).asSequence()
            .map { it.trim() }
            .filter { sentence ->
                sentence.length in 40..400 &&
                    sentence.count { it.isLetter() } >= 20 &&
                    sentence != sentence.uppercase(Locale.ROOT)
            }
            .take(2)
            .toList()
        val joined = if (sentences.isEmpty()) clean.take(240) else sentences.joinToString(" ")
        return joined.take(240).trim()
    }

    private fun topics(body: List<String>, title: List<String>): List<String> {
        val counts = HashMap<String, Int>()
        for (token in body) {
            if (token.length < 4 || token in stopwords || token.all { it.isDigit() }) continue
            counts[token] = (counts[token] ?: 0) + 1
        }
        for (token in title) {
            if (token.length < 4 || token in stopwords || token.all { it.isDigit() }) continue
            counts[token] = (counts[token] ?: 0) + 2
        }
        val seenRoots = HashSet<String>()
        return counts.entries
            .sortedByDescending { entry -> entry.value * (1.0 + min(entry.key.length, 12) / 24.0) }
            .asSequence()
            .filter { entry -> seenRoots.add(prefixKey(entry.key) ?: entry.key) }
            .map { it.key }
            .take(MAX_TOPICS)
            .toList()
    }

    /**
     * Words worth matching a question against. Frequent words name the subject.
     * Long rarer words keep names and terms that appear only a few times.
     * A dash marks a file that was analyzed and had no usable words, so a
     * later scan does not read it again.
     */
    private fun searchTerms(body: List<String>, title: List<String>): List<String> {
        val counts = HashMap<String, Int>()
        fun keep(token: String) = token.length >= 4 && token !in stopwords && !token.all { it.isDigit() }
        for (token in body) {
            if (!keep(token)) continue
            counts[token] = (counts[token] ?: 0) + 1
        }
        for (token in title) {
            if (!keep(token)) continue
            counts[token] = (counts[token] ?: 0) + 2
        }
        if (counts.isEmpty()) return listOf("-")
        val frequent = counts.entries
            .sortedByDescending { it.value }
            .take(MAX_FREQUENT_TERMS)
            .map { it.key }
        val rare = counts.keys
            .filter { it.length >= 7 }
            .sortedByDescending { it.length }
            .take(MAX_RARE_TERMS)
        return (title.filter(::keep) + frequent + rare).distinct()
    }

    private val stopwords = setOf(
        "the", "and", "for", "are", "but", "not", "you", "your", "yours", "this", "that", "these", "those",
        "with", "from", "have", "has", "had", "was", "were", "will", "would", "shall", "should", "can", "could",
        "may", "might", "must", "what", "how", "why", "when", "where", "which", "who", "whom", "whose", "its",
        "about", "into", "than", "then", "them", "they", "there", "here", "also", "all", "any", "more", "most",
        "other", "such", "only", "own", "same", "so", "too", "very", "just", "been", "being", "before", "after",
        "over", "under", "between", "through", "during", "without", "within", "upon", "each", "every", "few",
        "many", "much", "both", "either", "neither", "one", "two", "three", "four", "five", "six", "seven",
        "eight", "nine", "ten", "page", "pages", "chapter", "chapters", "book", "books", "guide", "manual",
        "volume", "part", "section", "figure", "table", "example", "note", "notes", "index", "contents",
        "copyright", "reserved", "rights", "author", "publisher", "edition", "printed", "press", "university",
        "www", "http", "https", "com", "org", "net", "pdf", "doc", "docx", "epub", "html", "zim", "file",
        "files", "document", "documents", "text", "information", "use", "used", "using", "make", "made",
        "work", "works", "way", "ways", "like", "well", "even", "still", "back", "first", "last", "new", "old",
        "good", "great", "best", "see", "seen", "say", "said", "get", "got", "give", "given", "take", "taken",
        "know", "known", "think", "thought", "come", "came", "going", "want", "need", "needed", "help", "helps",
        "let", "put", "keep", "kept", "find", "found", "show", "shown", "try", "tried", "start", "started",
        "end", "ended", "read", "reading", "write", "written", "call", "called", "include", "includes",
        "including", "etc", "per", "via", "one's", "don't", "doesn't", "isn't", "aren't", "won't", "can't",
    )

    private val lexicons: List<Lexicon> = listOf(
        lexicon(
            id = "01_Preparedness_Survival",
            strong = setOf(
                "survival", "survivalist", "preparedness", "prepper", "prepping", "bushcraft", "wilderness",
                "evacuation", "disaster", "blackout", "bivouac", "orienteering", "firecraft", "snares", "snare",
                "foraging", "forage", "ration", "rations", "canteen", "compass", "navigation", "signaling",
                "camouflage", "evasion", "hypothermia", "cordage", "lashing", "trapping", "prepared", "emergency",
                "shelter", "self-reliance", "off-grid", "homesteading", "storm", "flood", "earthquake", "wildfire",
                "hurricane", "tornado", "tsunami",
            ),
            medium = setOf(
                "camp", "camping", "hike", "hiking", "backpack", "backpacking", "tent", "fire", "tinder",
                "kindling", "purify", "purification", "filter", "boil", "boiling", "sanitize", "hygiene",
                "bandage", "splint", "tourniquet", "whistle", "mirror", "map", "weather", "power", "outage",
                "supply", "supplies", "stockpile", "store", "storage", "smoke", "rescue", "search", "signal",
                "compass", "gps", "route", "terrain", "exposure", "insulation", "tarp", "rope", "knot", "knots",
            ),
            weak = setOf(
                "outdoors", "outdoor", "adventure", "expedition", "trek", "trail", "cold", "heat", "rain",
                "snow", "wind", "dark", "night", "safety", "risk", "danger", "survive", "surviving", "wild",
            ),
            phrases = mapOf(
                "field manual" to 5.0,
                "water purification" to 5.0,
                "water filter" to 4.0,
                "first aid" to 4.0,
                "survival kit" to 4.0,
                "bug out bag" to 5.0,
                "power outage" to 4.0,
                "emergency preparedness" to 5.0,
                "self reliance" to 4.0,
                "fire starting" to 4.0,
                "shelter building" to 4.0,
                "knot tying" to 3.0,
            ),
        ),
        lexicon(
            id = "02_Medical_Health",
            strong = setOf(
                "medical", "medicine", "medicines", "medication", "medications", "medic", "medicinal",
                "health", "healthcare", "disease", "diseases", "illness", "diagnosis", "diagnose", "treatment",
                "therapy", "patient", "patients", "doctor", "physician", "nurse", "nursing", "hospital", "clinic",
                "clinical", "pharmacy", "pharmaceutical", "drug", "drugs", "dosage", "dose", "prescription",
                "antibiotic", "antibiotics", "infection", "infections", "surgery", "surgical", "anatomy",
                "physiology", "dental", "dentist", "dentistry", "tooth", "teeth", "cavity", "cavities", "enamel",
                "gum", "gums", "periodontal", "orthodontic", "caries", "symptom", "symptoms", "syndrome",
                "disorder", "condition", "virus", "viral", "bacteria", "bacterial", "vaccine", "vaccination",
                "immunity", "immune", "diabetes", "cancer", "tumor", "asthma", "allergy", "arthritis", "depression",
                "anxiety", "wound", "wounds", "bandages", "fracture", "burn", "burns", "cpr", "resuscitation",
                "pregnancy", "childbirth", "pediatric", "geriatric", "hygiene",
            ),
            medium = setOf(
                "body", "human", "organ", "organs", "cell", "cells", "tissue", "muscle", "bone", "bones", "heart",
                "lung", "lungs", "liver", "kidney", "kidneys", "brain", "skin", "blood", "pain", "fever", "cough",
                "cold", "flu", "headache", "nausea", "vomit", "diarrhea", "rash", "swelling", "inflammation",
                "healing", "heal", "recover", "recovery", "checkup", "examination", "test", "tests", "scan",
                "x-ray", "ultrasound", "mri", "urinalysis", "wellness", "prevention", "preventive", "chronic",
                "acute", "specialist", "referral", "insurance", "record", "chart", "therapy", "remedy", "remedies",
                "herbal", "herb", "herbs", "supplement", "vitamin", "mineral", "sleep", "stress", "fitness",
                "obesity", "smoking", "alcohol", "addiction",
            ),
            weak = setOf(
                "care", "cure", "natural", "treatment", "health", "safe", "safety", "risk", "patient", "clinical",
                "medical", "doctor", "nurse", "hospital", "clinic",
            ),
            phrases = mapOf(
                "blood pressure" to 5.0,
                "first aid" to 4.0,
                "oral hygiene" to 4.0,
                "mental health" to 5.0,
                "public health" to 4.0,
                "medical treatment" to 4.0,
                "side effects" to 4.0,
                "over the counter" to 3.0,
                "primary care" to 4.0,
                "medical emergency" to 4.0,
            ),
        ),
        lexicon(
            id = "03_Food_Cooking",
            strong = setOf(
                "recipe", "recipes", "cookbook", "cookbooks", "cooking", "cookery", "culinary", "cuisine",
                "ingredient", "ingredients", "baking", "bake", "baker", "flour", "oven", "stove", "skillet",
                "saucepan", "soup", "stew", "sauce", "gravy", "dough", "bread", "yeast", "sourdough", "pastry",
                "cake", "cookie", "cookies", "dessert", "pie", "roast", "grill", "frying", "saute", "simmer",
                "tablespoon", "teaspoon", "preheat", "serves", "serving", "servings", "kitchen", "chef", "meal",
                "meals", "breakfast", "lunch", "dinner", "snack", "appetizer", "entree", "seasoning", "spice",
                "spices", "marinade", "brine", "pickle", "pickling", "canning", "preserve", "preserves",
                "preservation", "fermentation", "ferment", "dehydrate", "dehydrating", "jerky", "cheese", "butter",
                "yogurt", "broth", "stock",
            ),
            medium = setOf(
                "food", "foods", "drink", "drinks", "beverage", "menu", "dish", "dishes", "taste", "flavor",
                "flavour", "texture", "temperature", "refrigerate", "freeze", "freezer", "pantry", "cupboard",
                "grocery", "market", "farm", "garden", "harvest", "fresh", "raw", "cooked", "leftover",
                "leftovers", "plate", "bowl", "knife", "fork", "spoon", "chop", "slice", "dice", "mince", "stir",
                "mix", "blend", "whisk", "knead", "roll", "cut", "boil", "steam", "fry", "pot", "pan", "salt",
                "pepper", "garlic", "onion", "herb", "herbs", "milk", "egg", "eggs", "meat", "chicken", "beef",
                "pork", "fish", "vegetable", "vegetables", "fruit", "fruits", "grain", "grains", "rice", "pasta",
                "noodle", "noodles", "bean", "beans", "lentil", "lentils", "nut", "nuts", "seed", "seeds",
                "sugar", "honey", "syrup", "vanilla", "chocolate", "coffee", "tea",
            ),
            weak = setOf(
                "eat", "eating", "hungry", "delicious", "tasty", "sweet", "sour", "salty", "spicy", "bitter",
                "crisp", "creamy", "vegetarian", "vegan", "organic", "homemade", "traditional", "quick", "easy",
            ),
            phrases = mapOf(
                "cast iron" to 4.0,
                "baking soda" to 4.0,
                "olive oil" to 3.0,
                "prep time" to 3.0,
                "cook time" to 3.0,
                "serving size" to 3.0,
                "food preservation" to 5.0,
                "water bath canning" to 5.0,
                "sourdough starter" to 4.0,
            ),
        ),
        lexicon(
            id = "04_Engineering_Technology",
            strong = setOf(
                "engineering", "engineer", "technology", "technical", "mechanical", "electrical", "electronics",
                "electronic", "circuit", "circuits", "circuitry", "voltage", "resistor", "resistors",
                "capacitor", "capacitors", "transistor", "transistors", "diode", "diodes", "inductor",
                "transformer", "relay", "microcontroller", "microprocessor", "breadboard", "schematic",
                "schematics", "wiring", "soldering", "solder", "welding", "weld", "lathe", "milling", "machining",
                "torque", "gears", "bearing", "bearings", "hydraulic", "hydraulics", "pneumatic", "pneumatics",
                "motor", "motors", "generator", "generators", "alternator", "battery", "batteries", "photovoltaic",
                "inverter", "converter", "actuator", "sensors", "servo", "robotics", "robot", "automation",
                "blueprint", "blueprints", "tolerance", "fastener", "rivet", "bracket", "chassis", "transmission",
                "clutch", "brake", "engine", "turbine", "pump", "valve", "compressor", "boiler", "hvac", "plumbing",
                "pipe", "pipes", "fitting", "duct", "insulation", "concrete", "steel", "aluminum", "alloy",
                "composite",
            ),
            medium = setOf(
                "build", "building", "construct", "construction", "design", "plans", "project", "projects",
                "repair", "maintenance", "install", "installation", "troubleshoot", "troubleshooting", "diagnose",
                "fix", "replace", "assemble", "assembly", "disassemble", "measure", "measurement", "drill", "saw",
                "sand", "grind", "clamp", "vice", "wrench", "screwdriver", "pliers", "hammer", "tool", "tools",
                "workshop", "factory", "industrial", "machine", "machinery", "mechanism", "system", "systems",
                "component", "components", "module", "modules", "device", "devices", "hardware", "software",
                "firmware", "code", "programming", "program", "algorithm", "network", "computer", "laptop",
                "server", "internet", "digital", "analog", "signal", "frequency", "wave", "power", "energy",
                "efficiency", "load", "force", "pressure", "flow", "speed", "ratio", "gear", "screw", "bolt",
            ),
            weak = setOf(
                "diy", "maker", "hobby", "prototype", "invention", "innovation", "gadget", "tech", "modern",
                "advanced", "practical", "useful", "handy", "build", "make", "create",
            ),
            phrases = mapOf(
                "circuit diagram" to 5.0,
                "power supply" to 4.0,
                "solar panel" to 4.0,
                "3d printing" to 4.0,
                "printed circuit board" to 5.0,
                "hydraulic system" to 4.0,
                "pneumatic system" to 4.0,
                "welding machine" to 3.0,
            ),
        ),
        lexicon(
            id = "05_Science_Education",
            strong = setOf(
                "science", "scientific", "physics", "chemistry", "chemical", "chemicals", "biology",
                "biological", "astronomy", "astrophysics", "cosmology", "mathematics", "math", "maths", "algebra",
                "geometry", "calculus", "trigonometry", "statistics", "probability", "equation", "equations",
                "formula", "formulas", "theorem", "theorems", "proof", "molecule", "molecules", "atom", "atoms",
                "atomic", "electron", "electrons", "proton", "protons", "neutron", "neutrons", "nucleus",
                "particle", "particles", "quantum", "relativity", "gravity", "energy", "force", "motion",
                "velocity", "acceleration", "mass", "matter", "element", "elements", "compound", "compounds",
                "reaction", "acid", "base", "solution", "mixture", "experiment", "experiments", "laboratory",
                "hypothesis", "theory", "observation", "measurement", "photosynthesis", "respiration", "dna", "rna",
                "gene", "genes", "genetics", "evolution", "ecosystem", "ecology", "organism", "organisms",
                "species", "bacteria", "virus", "taxonomy", "microbiology", "zoology", "botany", "geology",
                "volcano", "earthquake", "climate", "solar", "planet", "planets", "star", "stars", "galaxy",
                "universe", "light", "sound", "electricity", "magnetism", "thermodynamics",
            ),
            medium = setOf(
                "study", "studies", "research", "researcher", "student", "students", "teacher", "teachers",
                "school", "college", "university", "course", "courses", "lesson", "lessons", "curriculum",
                "textbook", "classroom", "education", "educational", "learn", "learning", "teach", "teaching",
                "exam", "exams", "test", "quiz", "exercise", "exercises", "problem", "problems", "question",
                "questions", "answer", "answers", "unit", "module", "grade", "degree", "lecture", "notes",
                "syllabus", "assignment", "homework", "presentation", "report", "paper", "thesis", "dissertation",
                "journal", "article", "review", "introduction", "conclusion", "method", "methods", "materials",
                "discussion", "reference", "bibliography",
            ),
            weak = setOf(
                "knowledge", "understanding", "concept", "concepts", "principle", "principles", "law", "laws",
                "rule", "rules", "model", "models", "structure", "function", "process", "system", "cycle",
                "change", "basic", "advanced", "complete", "comprehensive", "illustrated",
            ),
            phrases = mapOf(
                "periodic table" to 5.0,
                "solar system" to 4.0,
                "natural selection" to 4.0,
                "plate tectonics" to 4.0,
                "chemical reaction" to 4.0,
                "scientific method" to 5.0,
                "black hole" to 4.0,
                "quantum mechanics" to 5.0,
            ),
        ),
        lexicon(
            id = "06_Nature_Outdoor_Geography",
            strong = setOf(
                "nature", "natural", "wildlife", "wilderness", "animal", "animals", "mammal", "mammals", "bird",
                "birds", "fish", "fishes", "reptile", "reptiles", "amphibian", "amphibians", "insect", "insects",
                "spider", "spiders", "plant", "plants", "tree", "trees", "flower", "flowers", "shrub", "shrubs",
                "grass", "grasses", "moss", "fungi", "fungus", "mushroom", "mushrooms", "species", "habitat",
                "habitats", "ecosystem", "ecosystems", "biodiversity", "conservation", "ecology", "ecological",
                "environment", "environmental", "forest", "forests", "woodland", "rainforest", "jungle",
                "grassland", "savanna", "desert", "wetland", "marsh", "swamp", "river", "rivers", "stream",
                "lake", "lakes", "pond", "ocean", "oceans", "sea", "coast", "coastal", "mountain", "mountains",
                "hill", "hills", "valley", "canyon", "cave", "island", "glacier", "volcano", "geology",
                "geological", "rock", "rocks", "mineral", "minerals", "fossil", "fossils", "soil", "erosion",
                "watershed", "climate", "weather", "rainfall", "season", "seasons", "migration", "migratory",
                "predator", "prey", "biome", "trail", "trails", "hiking", "backpacking", "camping", "campsite",
                "outdoors", "outdoor", "fishing", "hunting", "tracking", "birdwatching", "safari", "expedition",
                "adventure", "geography", "atlas", "terrain", "landscape", "scenic", "reserve", "sanctuary",
            ),
            medium = setOf(
                "wild", "free", "roam", "observe", "observation", "identify", "identification", "track", "tracks",
                "footprint", "scat", "nest", "den", "burrow", "hibernate", "hibernation", "breed", "breeding",
                "mate", "mating", "young", "offspring", "adult", "juvenile", "male", "female", "color", "colour",
                "pattern", "size", "shape", "leaf", "leaves", "bark", "branch", "root", "roots", "seed", "seeds",
                "fruit", "berry", "berries", "nut", "nuts", "pollen", "nectar", "petal", "stem", "thorn", "vine",
                "weed", "invasive", "native", "endemic", "endangered", "threatened", "extinct", "protected",
                "park", "ranger", "camp", "hike", "walk", "map", "compass", "gps", "route", "north", "south",
                "east", "west", "latitude", "longitude", "elevation", "altitude",
            ),
            weak = setOf(
                "outdoor", "explore", "exploration", "travel", "trip", "journey", "scenery", "beautiful", "quiet",
                "remote", "wild", "natural", "green", "blue", "fresh", "clean",
            ),
            phrases = mapOf(
                "national park" to 5.0,
                "food chain" to 4.0,
                "food web" to 4.0,
                "climate change" to 4.0,
                "wildlife refuge" to 4.0,
                "field guide" to 4.0,
                "nature reserve" to 4.0,
                "bird watching" to 4.0,
            ),
        ),
        lexicon(
            id = "07_Security_Privacy",
            strong = setOf(
                "security", "secure", "privacy", "private", "encryption", "encrypt", "encrypted", "decryption",
                "decrypt", "cipher", "ciphers", "ciphertext", "plaintext", "cryptography", "cryptographic",
                "password", "passwords", "passphrase", "passcode", "authentication", "authenticate",
                "authorization", "authorize", "biometric", "fingerprint", "malware", "trojan", "worm", "ransomware",
                "spyware", "adware", "rootkit", "keylogger", "phishing", "phish", "scam", "fraud", "firewall",
                "antivirus", "vulnerability", "vulnerabilities", "exploit", "exploits", "hacker", "hackers",
                "hacking", "cyber", "cybersecurity", "cybercrime", "cyberattack", "threat", "threats", "anonymity",
                "anonymous", "vpn", "tor", "proxy", "surveillance", "tracker", "trackers", "tls", "ssl", "https",
                "ssh", "pgp", "gpg", "hash", "hashing", "salt", "blockchain", "cryptocurrency", "bitcoin", "wallet",
                "opsec", "doxxing", "doxing", "fingerprinting",
            ),
            medium = setOf(
                "protect", "protection", "protected", "defend", "defense", "safe", "safety", "lock", "locked",
                "unlock", "login", "account", "accounts", "user", "username", "credential", "credentials",
                "token", "session", "cookie", "cookies", "permission", "permissions", "policy", "policies",
                "rule", "rules", "network", "internet", "online", "digital", "computer", "device", "phone",
                "smartphone", "laptop", "server", "cloud", "storage", "backup", "backups", "erase", "wipe",
                "delete", "shred", "shredding", "recover", "recovery", "incident", "response", "audit", "log",
                "logs", "monitoring", "alert", "alerts", "breach", "leak", "exposure", "spy", "spying",
                "stalkerware", "parental", "privacy", "terms", "gdpr", "aes", "rsa", "sha", "md5",
            ),
            weak = setOf(
                "careful", "caution", "warning", "avoid", "prevent", "prevention", "trust", "trusted", "verify",
                "verification", "identity", "personal", "data", "secret", "hidden", "hide", "anonymous",
            ),
            phrases = mapOf(
                "public key" to 5.0,
                "private key" to 5.0,
                "two factor" to 4.0,
                "data breach" to 4.0,
                "social engineering" to 4.0,
                "identity theft" to 4.0,
                "dark web" to 4.0,
                "seed phrase" to 4.0,
                "password manager" to 4.0,
                "end to end encryption" to 5.0,
                "operational security" to 5.0,
            ),
        ),
        lexicon(
            id = "08_General_Reference",
            strong = setOf(
                "dictionary", "dictionaries", "encyclopedia", "encyclopaedia", "thesaurus", "glossary", "almanac",
                "atlas", "definition", "definitions", "meaning", "meanings", "synonym", "synonyms", "antonym",
                "antonyms", "etymology", "grammar", "spelling", "pronunciation", "vocabulary", "language",
                "linguistics", "phrase", "phrases", "idiom", "idioms", "proverb", "proverbs", "quotation",
                "quotations", "trivia", "chronology", "timeline", "biography", "biographies", "autobiography",
                "memoir", "history", "historical", "century", "decade", "country", "countries", "capital",
                "population", "flag", "currency", "government", "politics", "constitution", "citizen",
                "citizenship", "statistics", "abbreviation", "abbreviations", "symbol", "symbols", "conversion",
            ),
            medium = setOf(
                "general", "reference", "overview", "introduction", "summary", "handbook", "companion",
                "directory", "catalog", "catalogue", "collection", "compendium", "digest", "anthology", "reader",
                "text", "book", "volume", "edition", "publication", "editor", "preface", "foreword", "contents",
                "entry", "entries", "article", "articles", "subject", "topic", "topics", "category", "categories",
                "classification", "method", "theory", "principle", "standard", "official", "public", "common",
                "widely", "known", "called", "named", "term", "terms", "name", "names", "place", "places",
                "people", "person", "persons", "time", "times", "period", "era", "age", "ancient", "modern",
                "contemporary", "world", "global", "international", "national", "local", "regional", "fact",
                "facts", "record", "records", "list", "lists", "appendix", "unit", "units", "measurement",
            ),
            weak = setOf(
                "basic", "simple", "complete", "comprehensive", "concise", "pocket", "illustrated", "visual",
                "color", "black", "white", "large", "small", "revised", "updated", "expanded", "classic",
                "essential", "practical", "useful", "handy",
            ),
            phrases = mapOf(
                "word origin" to 4.0,
                "reference book" to 4.0,
                "world factbook" to 5.0,
                "periodic table" to 3.0,
            ),
            scale = 0.8,
        ),
        lexicon(
            id = "09_Other_Interests",
            strong = setOf(
                "chess", "chessboard", "gambit", "endgame", "checkmate", "knitting", "knit", "crochet", "yarn",
                "sewing", "quilt", "quilting", "embroidery", "origami", "woodworking", "carpentry", "furniture",
                "cabinet", "joinery", "carving", "whittling", "painting", "drawing", "sketch", "artist",
                "acrylic", "watercolor", "watercolour", "canvas", "brush", "photography", "camera", "aperture",
                "shutter", "composition", "music", "guitar", "piano", "violin", "drum", "chord", "melody",
                "harmony", "song", "singing", "orchestra", "fiction", "novel", "novels", "story", "stories",
                "poetry", "poem", "poems", "poet", "literature", "literary", "character", "characters", "plot",
                "genre", "mystery", "thriller", "romance", "fantasy", "horror", "drama", "comedy", "screenplay",
                "film", "movie", "cinema", "television", "gaming", "puzzle", "crossword", "sudoku", "sport",
                "sports", "football", "soccer", "basketball", "baseball", "tennis", "golf", "hockey", "boxing",
                "karate", "judo", "taekwondo", "running", "cycling", "swimming", "climbing", "bouldering", "yoga",
                "meditation", "travel", "tourism", "destination", "hotel", "restaurant", "hobby", "hobbies",
                "craft", "crafts", "collecting", "antiques", "stamps", "coins", "railway", "doll", "dolls", "toy",
                "toys", "gardening", "houseplant", "houseplants", "bonsai", "aquarium", "pet", "pets", "dog",
                "dogs", "cat", "cats", "astrology", "horoscope", "zodiac", "tarot", "occult", "magic", "religion",
                "religious", "christianity", "islam", "judaism", "buddhism", "hinduism", "philosophy",
                "philosopher", "ethics", "economics", "business", "finance", "investing", "money", "military",
                "war", "weapon", "weapons", "gun", "guns", "firearm", "firearms", "knife", "knives",
            ),
            medium = setOf(
                "hobby", "leisure", "fun", "enjoy", "play", "learn", "practice", "project", "projects", "create",
                "pattern", "patterns", "instruction", "instructions", "step", "steps", "beginner", "intermediate",
                "advanced", "expert", "technique", "techniques", "skill", "skills", "tips", "tricks", "ideas",
                "inspiration", "gallery", "showcase", "reviews", "tutorial", "workshop", "class", "club",
                "community", "competition", "tournament", "championship", "league", "team", "player", "coach",
                "training", "workout", "routine", "game", "games", "board", "card", "cards", "video", "rpg",
                "role-playing", "adventure", "fantasy", "science", "history", "politics", "law", "legal",
                "religion", "philosophy", "art", "arts", "design", "style", "fashion", "beauty", "health",
            ),
            weak = setOf(
                "interesting", "popular", "famous", "classic", "modern", "traditional", "vintage", "retro",
                "creative", "artistic", "beautiful", "easy", "quick", "ultimate", "complete", "essential",
            ),
            phrases = mapOf(
                "self defense" to 4.0,
                "board game" to 3.0,
                "card game" to 3.0,
                "video game" to 3.0,
                "science fiction" to 4.0,
                "short story" to 4.0,
            ),
            scale = 0.6,
        ),
    )
}
