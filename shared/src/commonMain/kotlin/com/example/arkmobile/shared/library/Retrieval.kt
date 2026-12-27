package com.example.arkmobile.shared.library

import kotlin.math.ln

enum class SourceKind { DOCUMENT, ZIM }

data class Passage(
    val source: String,
    val text: String,
    val page: Int?,
    val section: String?,
    val kind: SourceKind,
    val target: String,
    val score: Double = 0.0,
)

data class AnswerPlan(
    val prompt: String,
    val footer: String,
    val excerpt: String,
    val fromLibrary: Boolean,
    val bible: Boolean,
    val greeting: Boolean,
)

private const val MIN_WEIGHTED_COVERAGE = 0.55
private const val TITLE_FREE_COVERAGE = 0.75
private const val HEADING_WEIGHT = 0.5
private const val MAX_SOURCES = 5
private const val PASSAGES_PER_SOURCE = 2
private const val MAX_PROMPT_CHARS = 6000
private const val WINDOW_CHARS = 1800
private const val WINDOW_OVERLAP = 200

private val stopwords = setOf(
    "the", "and", "for", "are", "but", "not", "you", "your", "this", "that",
    "with", "from", "have", "has", "was", "were", "what", "how", "its",
    "about", "into", "than", "then", "them", "they", "there", "here",
    "where", "when", "which", "while", "does", "could", "would", "should",
    "please", "can", "did", "some", "kind", "sort", "type", "around",
)

private val inflections = setOf("s", "es", "ed", "ing", "er", "ers")

private val bibleAsk = Regex(
    """\b(bible|biblical|scripture|scriptures|gospel|testament|kjv|psalm|psalms|proverb|proverbs)\b""",
    RegexOption.IGNORE_CASE,
)

private val bibleCitation = Regex(
    """\b(?:[1-3]\s+)?(?:genesis|exodus|leviticus|numbers|deuteronomy|joshua|judges|ruth|samuel|kings|chronicles|ezra|nehemiah|esther|job|psalm|psalms|proverb|proverbs|ecclesiastes|isaiah|jeremiah|lamentations|ezekiel|daniel|hosea|joel|amos|obadiah|jonah|micah|nahum|habakkuk|zephaniah|haggai|zechariah|malachi|matthew|mark|luke|john|acts|romans|corinthians|galatians|ephesians|philippians|colossians|thessalonians|timothy|titus|philemon|hebrews|james|peter|jude|revelation)\s+\d+\s*[:.]\s*\d+""",
    RegexOption.IGNORE_CASE,
)

private val labelLine = Regex("""^\[([^\]\r\n]{1,160})]$""")
private val pageSuffix = Regex("""^(.*) - Page (\d+)$""")
private val pageOnly = Regex("""^Page (\d+)$""")

private const val ANSWER_INSTRUCTION =
    "Answer the question directly first. Combine facts the sources agree on into one answer. " +
        "When sources disagree, say so and cite both. Cite each claim by number or name like [1]. " +
        "Say what the sources do not cover. Do not invent facts, and do not summarize every source. " +
        "Do not invent a citation. Do not quote the Bible unless the user asked about the Bible or a verse."

private const val MISS_INSTRUCTION =
    "No relevant passages were found. The library evidence is insufficient, so this answer does not come from the library. " +
        "Say only that you could not find this in your library, then stop. " +
        "Do not answer from general knowledge. Do not invent library sources."

private const val BIBLE_INSTRUCTION =
    "The user asked about the Bible. The Bible database is not in this build. " +
        "Say that the Bible is not available here. Do not quote a verse and do not invent a citation."

fun asksAboutBible(question: String): Boolean {
    val text = question.trim()
    if (text.isEmpty()) return false
    return bibleAsk.containsMatchIn(text) || bibleCitation.containsMatchIn(text)
}

fun termsOf(question: String): List<String> =
    question.lowercase()
        .split(Regex("[^\\p{L}\\p{N}]+"))
        .filter { it.length >= 3 && it !in stopwords }
        .distinct()
        .take(12)

fun retrievalQuestion(current: String, previousUser: String?, previousAnswer: String?): String {
    if (termsOf(current).size >= 3) return current
    val priorUser = previousUser?.trim().orEmpty()
    if (priorUser.isEmpty()) return current
    val priorAnswer = previousAnswer?.trim()?.take(280).orEmpty()
    return listOf(current, priorUser, priorAnswer).filter { it.isNotBlank() }.joinToString("\n")
}

fun htmlToText(html: String): String {
    return html
        .replace(Regex("(?is)<script\\b[^>]*>.*?</script>"), " ")
        .replace(Regex("(?is)<style\\b[^>]*>.*?</style>"), " ")
        .replace(Regex("(?i)<br\\s*/?>"), "\n")
        .replace(Regex("(?i)</p>"), "\n\n")
        .replace(Regex("(?i)</h[1-6]>"), "\n\n")
        .replace(Regex("(?i)</tr>"), "\n")
        .replace(Regex("(?i)</(div|li|section|article)>"), "\n")
        .replace(Regex("<[^>]+>"), " ")
        .replace("&nbsp;", " ")
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace(Regex("[ \\t]+"), " ")
        .replace(Regex("\\n{3,}"), "\n\n")
        .trim()
}

fun docxXmlToText(xml: String): String {
    return htmlToText(xml.replace(Regex("(?i)</w:p>"), "\n"))
}

fun splitPassages(fileName: String, extracted: String, maxPassages: Int = 2000): List<Passage> {
    val name = fileName.substringAfterLast('/').substringAfterLast('\\').ifBlank { fileName }
    val sections = ArrayList<Triple<String?, Int?, String>>()
    var section: String? = null
    var page: Int? = null
    val block = StringBuilder()
    fun flush() {
        val text = block.toString().trim()
        block.clear()
        if (text.isNotEmpty()) sections += Triple(section, page, text)
    }
    for (raw in extracted.lineSequence()) {
        val line = raw.trimEnd()
        val label = labelLine.matchEntire(line.trim())?.groupValues?.get(1)
        if (label != null) {
            flush()
            val suffix = pageSuffix.matchEntire(label)
            val only = pageOnly.matchEntire(label)
            when {
                suffix != null -> {
                    section = suffix.groupValues[1].trim().ifBlank { null }
                    page = suffix.groupValues[2].toIntOrNull()
                }
                only != null -> {
                    section = null
                    page = only.groupValues[1].toIntOrNull()
                }
                else -> {
                    section = label.trim()
                    page = null
                }
            }
            continue
        }
        if (line.isBlank()) {
            flush()
        } else {
            if (block.isNotEmpty()) block.append('\n')
            block.append(line.trim())
        }
    }
    flush()
    val drafts = ArrayList<Passage>()
    for ((title, pageNumber, text) in sections) {
        var start = 0
        while (start < text.length && drafts.size < maxPassages) {
            val end = (start + WINDOW_CHARS).coerceAtMost(text.length)
            val slice = text.substring(start, end).trim()
            if (slice.isNotEmpty()) {
                drafts += Passage(
                    source = name,
                    text = slice,
                    page = pageNumber,
                    section = title,
                    kind = SourceKind.DOCUMENT,
                    target = name,
                )
            }
            if (end >= text.length) break
            start = (end - WINDOW_OVERLAP).coerceAtLeast(start + 1)
        }
        if (drafts.size >= maxPassages) break
    }
    return drafts
}

fun mergeSources(hits: List<Passage>, question: String): List<Passage> {
    val relevant = relevantOnly(dedupe(hits), question)
    val ranked = rank(relevant, question)
    return passagesThatFit(takeBudget(ranked))
}

fun sourceLine(hits: List<Passage>): String {
    if (hits.isEmpty()) return ""
    val labels = LinkedHashSet<String>()
    for (hit in hits) {
        val page = hit.page?.takeIf { it > 0 }
        val place = when (hit.kind) {
            SourceKind.ZIM -> hit.section?.trim().orEmpty().ifBlank { hit.target.substringAfter('|') }
            SourceKind.DOCUMENT -> if (page != null) "p. $page" else hit.section?.trim().orEmpty()
        }
        val label = if (place.isBlank() || place.equals(hit.source, ignoreCase = true)) hit.source else "${hit.source} · $place"
        if (label.isNotBlank()) labels += label
    }
    if (labels.isEmpty()) return ""
    return "Sources: " + labels.joinToString("; ")
}

fun planAnswer(
    question: String,
    hits: List<Passage>,
    earlierUser: String?,
    earlierAnswer: String?,
    missLine: String,
    bibleLine: String,
): AnswerPlan {
    val earlier = earlierBlock(earlierUser, earlierAnswer)
    if (asksAboutBible(question)) {
        return AnswerPlan(
            prompt = "$BIBLE_INSTRUCTION\n\n${earlier}Question: $question",
            footer = bibleLine,
            excerpt = "",
            fromLibrary = false,
            bible = true,
            greeting = false,
        )
    }
    val searched = retrievalQuestion(question, earlierUser, earlierAnswer)
    if (termsOf(searched).isEmpty()) {
        return AnswerPlan(
            prompt = "${earlier}Question: $question",
            footer = "",
            excerpt = "",
            fromLibrary = false,
            bible = false,
            greeting = true,
        )
    }
    if (hits.isEmpty()) {
        return AnswerPlan(
            prompt = "$MISS_INSTRUCTION\n\n${earlier}Question: $question",
            footer = missLine,
            excerpt = "",
            fromLibrary = false,
            bible = false,
            greeting = false,
        )
    }
    val body = StringBuilder()
    hits.forEachIndexed { index, hit ->
        val block = evidence(index + 1, hit)
        if (body.length + block.length > MAX_PROMPT_CHARS && body.isNotEmpty()) return@forEachIndexed
        if (body.isNotEmpty()) body.append("\n\n")
        body.append(block)
    }
    val excerpt = hits.joinToString("\n\n") { hit ->
        val place = hit.page?.let { " p. $it" }.orEmpty()
        "${hit.source}$place: ${hit.text.take(400)}"
    }
    return AnswerPlan(
        prompt = "$ANSWER_INSTRUCTION\n\n${earlier}Additional Library Resources & Information:\n$body\n\nQuestion: $question",
        footer = sourceLine(hits),
        excerpt = excerpt,
        fromLibrary = true,
        bible = false,
        greeting = false,
    )
}

private fun evidence(number: Int, hit: Passage): String {
    val place = listOfNotNull(
        hit.section?.takeIf { it.isNotBlank() },
        hit.page?.takeIf { it > 0 }?.let { "p. $it" },
    ).joinToString(" ")
    val where = if (place.isBlank()) hit.source else "${hit.source} · $place"
    return "[$number] $where\n${hit.text}"
}

private fun earlierBlock(previousUser: String?, previousAnswer: String?): String {
    val user = previousUser?.trim().orEmpty()
    val answer = previousAnswer?.trim()?.take(280).orEmpty()
    if (user.isEmpty() && answer.isEmpty()) return ""
    return "Earlier in this conversation:\n$user\n$answer\n\n".take(560)
}

private fun relevantOnly(hits: List<Passage>, question: String): List<Passage> {
    val terms = termsOf(question)
    if (terms.isEmpty() || hits.isEmpty()) return emptyList()
    val weights = termWeights(terms, hits)
    val total = weights.values.sum()
    if (total <= 0.0) return emptyList()
    val required = minOf(2, terms.size)
    return hits.filter { hit ->
        val body = haystack(hit)
        val heading = heading(hit)
        val matched = terms.filter { containsTerm(body, it) }
        if (matched.size < required) return@filter false
        val coverage = matched.sumOf { weights[it] ?: 0.0 } / total
        if (coverage < MIN_WEIGHTED_COVERAGE) return@filter false
        val headingMatch = matched.any { containsTerm(heading, it) }
        headingMatch || coverage >= TITLE_FREE_COVERAGE
    }
}

private fun rank(hits: List<Passage>, question: String): List<Passage> {
    val terms = termsOf(question)
    if (terms.isEmpty() || hits.isEmpty()) return hits
    val weights = termWeights(terms, hits)
    val total = weights.values.sum()
    if (total <= 0.0) return hits
    return hits
        .map { hit -> hit to relevance(hit, terms, weights, total) }
        .sortedWith(compareByDescending<Pair<Passage, Double>> { it.second }.thenByDescending { it.first.score })
        .map { (hit, relevance) -> hit.copy(score = relevance) }
}

private fun termWeights(terms: List<String>, hits: List<Passage>): Map<String, Double> {
    val haystacks = hits.map(::haystack)
    return terms.associateWith { term ->
        val documentFrequency = haystacks.count { containsTerm(it, term) }
        ln(1.0 + hits.size.toDouble() / (1 + documentFrequency))
    }
}

private fun haystack(hit: Passage): String = "${hit.source} ${hit.section.orEmpty()} ${hit.text}".lowercase()

private fun heading(hit: Passage): String = "${hit.source} ${hit.section.orEmpty()}".lowercase()

private fun relevance(hit: Passage, terms: List<String>, weights: Map<String, Double>, total: Double): Double {
    if (total <= 0.0) return 0.0
    val body = haystack(hit)
    val heading = heading(hit)
    var score = 0.0
    for (term in terms) {
        if (!containsTerm(body, term)) continue
        val weight = weights[term] ?: 0.0
        score += weight
        if (containsTerm(heading, term)) score += weight * HEADING_WEIGHT
    }
    return score / (total * (1.0 + HEADING_WEIGHT))
}

internal fun containsTerm(text: String, term: String): Boolean {
    if (term.isEmpty()) return false
    val prefix = if (term.length >= 5) term.take(5) else term
    return text.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).any { token ->
        if (token.isEmpty()) return@any false
        if (term.length >= 5) token.startsWith(prefix) else token == term || isInflection(term, token)
    }
}

private fun isInflection(term: String, token: String): Boolean {
    if (!token.startsWith(term) || token.length == term.length) return false
    return token.substring(term.length) in inflections
}

private fun dedupe(hits: List<Passage>): List<Passage> {
    val best = LinkedHashMap<String, Passage>()
    for (hit in hits) {
        val text = hit.text.lowercase().replace(Regex("\\s+"), " ").trim()
        val key = text.ifBlank { "${hit.source}\u0000${hit.target}" }
        val current = best[key]
        if (current == null || hit.score > current.score) best[key] = hit
    }
    return best.values.toList()
}

private fun takeBudget(hits: List<Passage>): List<Passage> {
    val passages = HashMap<String, Int>()
    val sources = LinkedHashSet<String>()
    val kept = mutableListOf<Passage>()
    for (hit in hits) {
        val key = hit.source.substringBefore(" · ")
        val count = passages[key] ?: 0
        if (count >= PASSAGES_PER_SOURCE) continue
        if (key !in sources && sources.size >= MAX_SOURCES) continue
        sources += key
        passages[key] = count + 1
        kept += hit
    }
    return kept
}

private fun passagesThatFit(hits: List<Passage>): List<Passage> {
    val kept = mutableListOf<Passage>()
    var used = 0
    for (hit in hits) {
        val next = evidence(kept.size + 1, hit).length
        if (used + next > MAX_PROMPT_CHARS && kept.isNotEmpty()) break
        kept += hit
        used += next
    }
    return kept
}
