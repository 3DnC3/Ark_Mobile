package com.example.arkmobile.library

/**
 * Keyword plus vector search over one passage index.
 *
 * A default query keeps every category, uncategorized files, and ZIM
 * articles. A category or file filter applies only when the caller sets one.
 * Reciprocal rank fusion orders the two lists. One extra pass is allowed
 * when the first pass has no keyword evidence. It does not call itself.
 */
internal object HybridSearch {

    data class Limits(
        val keywordCandidates: Int = 50,
        val semanticCandidates: Int = 50,
        val results: Int = 8,
        val rrfK: Int = 60,
        val neighborSpan: Int = 1,
        val maxPasses: Int = 2,
    )

    data class Query(
        val text: String,
        val terms: List<String>,
        val phrases: List<String>,
        val categoryId: String? = null,
        val pathPrefix: String? = null,
        val fileName: String? = null,
    )

    fun parse(
        text: String,
        categoryId: String? = null,
        pathPrefix: String? = null,
        fileName: String? = null,
    ): Query {
        val phrases = PHRASE.findAll(text)
            .map { it.groupValues[1].trim() }
            .filter { it.length >= 2 }
            .distinct()
            .toList()
        val bare = PHRASE.replace(text, " ")
        val terms = bare.lowercase()
            .split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { token ->
                token.isNotEmpty() && token !in STOPWORDS &&
                    (token.length >= 3 || (token.length >= 2 && token.any { it.isDigit() }))
            }
            .distinct()
            .take(12)
        return Query(
            text = text,
            terms = terms,
            phrases = phrases,
            categoryId = categoryId?.trim()?.ifEmpty { null },
            pathPrefix = pathPrefix?.trim()?.trim('/')?.ifEmpty { null },
            fileName = fileName?.trim()?.ifEmpty { null },
        )
    }

    /**
     * Generates alternative query variations for multi-query retrieval expansion.
     */
    fun expandQueries(text: String): List<String> {
        val queries = mutableListOf(text.trim())
        val query = parse(text)
        if (query.terms.size >= 2) {
            queries.add(query.terms.joinToString(" "))
        }
        if (query.phrases.isNotEmpty()) {
            queries.addAll(query.phrases)
        }
        return queries.distinct().take(3)
    }

    /** True for every indexed passage unless the caller restricted the query. */
    fun allowed(passage: LibraryPassage, query: Query): Boolean {
        if (query.fileName != null && !passage.fileName.equals(query.fileName, ignoreCase = true)) {
            return false
        }
        val path = passage.relativePath.replace('\\', '/')
        if (query.pathPrefix != null && !path.startsWith(query.pathPrefix + "/") && path != query.pathPrefix) {
            return false
        }
        if (query.categoryId == null) return true
        return KnowledgeInventory.categoryOf(passage.relativePath) == query.categoryId
    }

    /**
     * One fused list. [keyword] and [semantic] are best-first.
     * The same passage id is kept once. Identical text keeps the higher score.
     */
    fun fuse(
        keyword: List<LibraryPassage>,
        semantic: List<LibraryPassage>,
        query: Query,
        limits: Limits = Limits(),
    ): List<HybridHit> {
        val k = limits.rrfK.coerceAtLeast(1)
        val keywordRanks = ranks(keyword.filter { allowed(it, query) })
        val semanticRanks = ranks(semantic.filter { allowed(it, query) })
        val passages = LinkedHashMap<Long, LibraryPassage>()
        keywordRanks.keys.forEach { id -> keyword.firstOrNull { it.passageId == id }?.let { passages[id] = it } }
        semanticRanks.keys.forEach { id -> semantic.firstOrNull { it.passageId == id }?.let { passages.putIfAbsent(id, it) } }
        val ceiling = (2.0 / (k + 1)) + PHRASE_BOOST + HEADING_BOOST
        val scored = passages.map { (id, passage) ->
            var raw = 0.0
            keywordRanks[id]?.let { raw += 1.0 / (k + it) }
            semanticRanks[id]?.let { raw += 1.0 / (k + it) }
            if (containsPhrases(passage, query.phrases)) raw += PHRASE_BOOST
            if (headingHits(passage, query.terms)) raw += HEADING_BOOST
            if (passage.text.length < 40) raw *= 0.85
            HybridHit(
                passage = passage,
                score = (raw / ceiling).coerceIn(0.0, 1.0),
                fromKeyword = id in keywordRanks,
                fromSemantic = id in semanticRanks,
            )
        }
        return dedupeText(scored)
            .sortedWith(compareByDescending<HybridHit> { it.score }.thenBy { it.passage.passageId })
            .take(limits.results.coerceAtLeast(0))
    }

    /**
     * Adds the passages immediately before and after a selected hit when
     * they were supplied. Context rows do not replace a selected hit.
     */
    fun expand(
        hits: List<HybridHit>,
        nearby: List<LibraryPassage>,
        limits: Limits = Limits(),
    ): List<HybridHit> {
        if (limits.neighborSpan <= 0 || hits.isEmpty()) return hits
        val kept = hits.toMutableList()
        val seen = hits.map { it.passage.passageId }.toMutableSet()
        var added = 0
        val cap = limits.results.coerceAtLeast(0)
        for (hit in hits) {
            if (hit.context || added >= cap) break
            val span = limits.neighborSpan
            val neighbors = nearby.filter {
                it.relativePath == hit.passage.relativePath &&
                    it.passageId !in seen &&
                    kotlin.math.abs(it.ordinal - hit.passage.ordinal) in 1..span
            }.sortedBy { kotlin.math.abs(it.ordinal - hit.passage.ordinal) }
            for (neighbor in neighbors) {
                if (added >= cap) break
                if (!seen.add(neighbor.passageId)) continue
                kept += hit.copy(
                    passage = neighbor,
                    score = hit.score * 0.85,
                    context = true,
                )
                added += 1
            }
        }
        return kept
    }

    /**
     * A second query when the first pass did not land a keyword match.
     * Null means the first pass is enough. Callers must not chain this.
     */
    fun secondQuery(query: Query, hits: List<HybridHit>, limits: Limits = Limits()): String? {
        if (limits.maxPasses < 2) return null
        val primary = hits.filter { !it.context }.take(3)
        if (primary.isEmpty()) return null
        val keywordHit = primary.any { hit ->
            hit.fromKeyword && query.terms.any { term -> containsTerm(hit.passage, term) }
        }
        if (keywordHit) return null
        val extras = primary.flatMap { headingWords(it.passage) }
            .filter { word ->
                word.length >= 4 && query.terms.none { term ->
                    word.startsWith(term) || term.startsWith(word)
                }
            }
            .distinct()
            .take(4)
        if (extras.isEmpty()) return null
        return query.text.trim() + " " + extras.joinToString(" ")
    }

    fun mergePasses(first: List<HybridHit>, second: List<HybridHit>, results: Int): List<HybridHit> {
        val byId = LinkedHashMap<Long, HybridHit>()
        for (hit in first + second) {
            val current = byId[hit.passage.passageId]
            if (current == null || hit.score > current.score) byId[hit.passage.passageId] = hit
        }
        return dedupeText(byId.values.toList())
            .sortedWith(compareByDescending<HybridHit> { it.score }.thenBy { it.passage.passageId })
            .take(results.coerceAtLeast(0))
    }

    fun citation(passage: LibraryPassage): ArticleCitation? =
        ZimArticlePlan.citation(
            StoredPassage(
                relativePath = passage.relativePath,
                fileName = passage.fileName,
                pageNumber = passage.pageNumber,
                sectionTitle = passage.sectionTitle,
                text = passage.text,
            ),
        )

    private fun ranks(passages: List<LibraryPassage>): Map<Long, Int> {
        val ranks = LinkedHashMap<Long, Int>()
        for (passage in passages) {
            if (passage.passageId !in ranks) ranks[passage.passageId] = ranks.size + 1
        }
        return ranks
    }

    private fun dedupeText(hits: List<HybridHit>): List<HybridHit> {
        val best = LinkedHashMap<String, HybridHit>()
        for (hit in hits) {
            val key = hit.passage.text.lowercase().replace(Regex("\\s+"), " ").trim()
                .ifBlank { "id:${hit.passage.passageId}" }
            val current = best[key]
            if (current == null || hit.score > current.score) best[key] = hit
        }
        return best.values.toList()
    }

    private fun containsPhrases(passage: LibraryPassage, phrases: List<String>): Boolean {
        if (phrases.isEmpty()) return false
        val haystack = "${passage.fileName}\n${passage.sectionTitle.orEmpty()}\n${passage.text}"
        return phrases.all { haystack.contains(it, ignoreCase = true) }
    }

    private fun headingHits(passage: LibraryPassage, terms: List<String>): Boolean {
        val heading = "${passage.fileName} ${passage.sectionTitle.orEmpty()}"
        return terms.any { heading.contains(it, ignoreCase = true) }
    }

    private fun containsTerm(passage: LibraryPassage, term: String): Boolean {
        val haystack = "${passage.fileName} ${passage.sectionTitle.orEmpty()} ${passage.text}"
        return haystack.contains(term, ignoreCase = true)
    }

    private fun headingWords(passage: LibraryPassage): List<String> =
        "${passage.fileName} ${passage.sectionTitle.orEmpty()}"
            .lowercase()
            .split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.length >= 4 && it !in STOPWORDS }

    private val PHRASE = Regex("\"([^\"]{2,120})\"")
    private const val PHRASE_BOOST = 0.25
    private const val HEADING_BOOST = 0.05
    private val STOPWORDS = setOf(
        "the", "and", "for", "are", "but", "not", "you", "your", "this", "that",
        "with", "from", "have", "has", "was", "were", "what", "how", "its",
        "about", "into", "than", "then", "them", "they", "where", "when", "which",
        "properly", "correctly", "safely", "effectively",
    )
}

internal data class LibraryPassage(
    val passageId: Long,
    val relativePath: String,
    val fileName: String,
    val pageNumber: Int?,
    val sectionTitle: String?,
    val text: String,
    val ordinal: Int,
)

internal data class HybridHit(
    val passage: LibraryPassage,
    val score: Double,
    val fromKeyword: Boolean,
    val fromSemantic: Boolean,
    val context: Boolean = false,
)
