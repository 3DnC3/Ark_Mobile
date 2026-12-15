package com.example.arkmobile.library.rag

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.example.arkmobile.SourceLink
import com.example.arkmobile.SourceLinkKind
import com.example.arkmobile.ai.resource.AIResourceManager
import com.example.arkmobile.bible.BibleDatabaseInstaller
import com.example.arkmobile.document.extractors.EpubBookParser
import com.example.arkmobile.library.DocumentExtractionStatus
import com.example.arkmobile.library.DocumentIndexRepository
import com.example.arkmobile.library.IndexedDocument
import com.example.arkmobile.library.LibraryAnalysisRepository
import com.example.arkmobile.library.LibraryFileAccess
import com.example.arkmobile.library.PassageIndexRepository
import com.example.arkmobile.library.PassageText
import com.example.arkmobile.library.ScoredAnalysisFile
import com.example.arkmobile.library.ZimArchive
import com.example.arkmobile.library.ZimReference
import com.example.arkmobile.library.ZimText
import kotlinx.coroutines.CancellationException
import java.io.File
import kotlin.math.ln

data class RagHit(
    val source: String,
    val locator: String,
    val text: String,
    val score: Double,
    /** Optional deep link to the cited passage (see SourceLink targets). */
    val linkKind: SourceLinkKind? = null,
    val linkTarget: String? = null,
    /** Optional display picture extracted from the source (cache file path). */
    val imagePath: String? = null,
)

/**
 * Offline retrieval for the local model.
 *
 * Library files are matched from the saved analysis index first. Only files
 * whose stored words relate to the question are opened, and the answer is
 * taken from those sources. The built-in Bible is searched on its own index
 * and does not depend on a library file being imported.
 *
 * Opened sources:
 *  - document passages from the persistent index (file name, page, section),
 *    with the extracted sidecar used only until that index has the file,
 *  - ZIM archives via libzim search (`ZimReference`), not copied into the passage index,
 *  - Bible verses (KJV FTS) plus the user's bookmarks/highlights/notes,
 *  - map metadata (MBTiles `metadata` table, GPX/KML text).
 *
 * Scoring is BM25-style term frequency with document-frequency weighting
 * and a filename/title boost — no network, no embeddings yet. The
 * `scoreChunks` seam is where a future embedding/vector stage
 * (EmbeddingGemma/MiniLM + sqlite-vec) can slot in: chunks, citations and
 * prompt assembly stay unchanged. Everything is capped (chunk count,
 * chars per file, total prompt chars) for the small on-device context
 * window (~3k tokens) and to bound work per question.
 */
object RagRetriever {

    const val MAX_ANSWER_SOURCES = 5
    const val MAX_ANSWER_PASSAGES = 2

    private const val CHUNK_CHARS = 1800          // ~450 tokens
    private const val CHUNK_OVERLAP = 400
    private const val MAX_FILE_CHARS = 250_000
    private const val MAX_CHUNKS = 4000
    private const val MAX_DOC_HITS_PER_FILE = 2
    private const val MAX_PROMPT_CHARS = 6000
    private const val MAX_TEXT_FILES = 80
    private const val MAX_ZIM_ARCHIVES = 4
    private const val MAX_MAP_FILES = 20

    /**
     * Minimum share of the question's rarity-weighted terms a passage must
     * cover to be used at all. Unrelated material is worse than none: the
     * model cites whatever it is given, so a strict floor beats recall.
     */
    private const val MIN_WEIGHTED_COVERAGE = 0.55

    /**
     * Coverage that admits a passage even when its title/section does not
     * name a question term (body-only matches inside generically titled files).
     */
    private const val TITLE_FREE_COVERAGE = 0.75

    /** Extra weight when the source name or section heading names the term. */
    private const val HEADING_WEIGHT = 0.5

    /**
     * One answer from the passages already selected. Agreements are combined,
     * disagreements are named, and each claim keeps its source number. Gaps
     * stay gaps: the model must not fill them or walk every file.
     */
    private const val ANSWER_INSTRUCTION =
        "Answer the question directly first. " +
            "Combine facts the sources agree on into one answer. " +
            "When sources disagree, say so and cite both. " +
            "Cite each claim by number or name like [1]. " +
            "Say what the sources do not cover. " +
            "Use short headings for distinct aspects the question touches. " +
            "Do not invent facts, and do not summarize every source."

    /**
     * Sent to the model when the library has nothing relevant, so a general
     * answer is labeled as general knowledge and never presented as if it
     * came from the user's documents.
     */
    private const val NO_LIBRARY_MATCH_INSTRUCTION =
        "No relevant passages were found in the user's downloaded library for this question. " +
            "Say that no library source covers it. Label any further answer as general knowledge, " +
            "and state that it does not come from the library. Do not invent library sources."

    /** Whole-file parse results kept between questions; entries are re-read when the file changes. */
    private const val MAX_CACHED_FILES = 24

    private val stopwords = setOf(
        "the", "and", "for", "are", "but", "not", "you", "your", "this", "that",
        "with", "from", "have", "has", "was", "were", "what", "how", "its",
        "about", "into", "than", "then", "them", "they", "there", "here",
        "where", "when", "which", "while", "does", "could", "would", "should",
        "please", "can", "did", "some", "kind", "sort", "type", "around",
    )

    private val inflections = setOf("s", "es", "ed", "ing", "er", "ers")
    private val citedPagePattern = Regex("""(?:\bp\.|\bpage)\s*(\d+)\b""", RegexOption.IGNORE_CASE)

    /**
     * [maxHits] defaults to the current resource mode's passage budget so
     * low-memory devices retrieve less material per question instead of
     * hardcoding one library-wide constant.
     */
    fun retrieve(context: Context, libraryDir: File, question: String, maxHits: Int? = null): List<RagHit> {
        val terms = termsOf(question)
        if (terms.isEmpty()) return emptyList()
        val matches = runCatching {
            LibraryAnalysisRepository(context.applicationContext, libraryDir).use { repository ->
                repository.searchAnalysis(terms)
            }
        }.getOrDefault(emptyList())
        val passageHits = passageHits(context, libraryDir, terms)
        val coveredPaths = passageHits.mapNotNull { it.linkTarget }.toSet()
        val hits = mutableListOf<RagHit>()
        hits += passageHits
        if (matches.isNotEmpty()) {
            hits += hitsFromMatchedFiles(context, libraryDir, matches, terms, coveredPaths)
        }
        hits += bibleHits(context, terms)
        val limit = maxHits ?: AIResourceManager.retrievalBatchSize(context)
        val rankedHits = rankByRelevance(
            hits.distinctBy { it.source to it.locator },
            question,
        ).take(limit.coerceAtLeast(1))

        val usedRelativePaths = libraryPathsUsed(matches, rankedHits)
        if (usedRelativePaths.isNotEmpty()) {
            runCatching {
                LibraryAnalysisRepository(context.applicationContext, libraryDir).use { repo ->
                    repo.recordInteractions(usedRelativePaths)
                }
            }
        }

        return rankedHits
    }

    /**
     * Opens only the library files the index already marked as relevant.
     * Document answers come from the extracted text. ZIM and map answers
     * come from those files.
     */
    private fun hitsFromMatchedFiles(
        context: Context,
        libraryDir: File,
        matches: List<ScoredAnalysisFile>,
        terms: List<String>,
        coveredPaths: Set<String>,
    ): List<RagHit> {
        val documents = mutableListOf<File>()
        val zims = mutableListOf<File>()
        val maps = mutableListOf<File>()
        DocumentIndexRepository(context.applicationContext, libraryDir).use { documentsIndex ->
            for (match in matches) {
                val relative = match.analysis.relativePath
                val file = runCatching { LibraryFileAccess.resolve(libraryDir, relative) }.getOrNull()
                    ?: continue
                when (file.extension.lowercase()) {
                    "zim" -> if (zims.size < MAX_ZIM_ARCHIVES) zims += file
                    "mbtiles", "gpx", "kml" -> if (maps.size < MAX_MAP_FILES) maps += file
                    else -> {
                        val readable = readableDocument(documentsIndex, libraryDir, file, relative)
                        if (readable != null && documents.size < MAX_TEXT_FILES) documents += readable
                    }
                }
            }
        }
        val hits = mutableListOf<RagHit>()
        hits += documentHits(context, libraryDir, documents, terms, coveredPaths)
        hits += zimHits(context, libraryDir, zims, terms)
        hits += mapHits(libraryDir, maps, terms)
        return hits
    }

    private fun readableDocument(
        index: DocumentIndexRepository,
        libraryDir: File,
        file: File,
        relativePath: String,
    ): File? {
        val row = runCatching { index.findByPath(relativePath) }.getOrNull()
        if (row != null && row.extractionStatus == DocumentExtractionStatus.READY) {
            val sidecar = File(libraryDir, "documents/extracted/by-id/${row.documentId}.txt")
            if (sidecar.isFile && sidecar.length() > 0L) return sidecar
        }
        val extension = file.extension.lowercase()
        return file.takeIf { extension == "txt" || extension == "md" || extension == "markdown" || extension == "mdown" }
    }

    private fun libraryPathsUsed(matches: List<ScoredAnalysisFile>, hits: List<RagHit>): List<String> {
        if (matches.isEmpty() || hits.isEmpty()) return emptyList()
        val targets = hits.mapNotNull { it.linkTarget?.replace('\\', '/') }
        return matches.map { it.analysis.relativePath }.filter { path ->
            targets.any { target -> target == path || target.startsWith("$path|") }
        }
    }

    /** Characters left for passages after the prior-exchange block is reserved. */
    fun contextRoom(maxPromptChars: Int, priorExchange: String? = null): Int =
        (maxPromptChars - earlierBlock(priorExchange).length).coerceAtLeast(0)

    /**
     * One ranked list for an answer. Document, ZIM, Bible, and map passages
     * share one relevance check and one score. Duplicate text is removed.
     * At most [maxSources] sources and [passagesPerSource] passages from each
     * are kept, and a passage that does not fit [maxPromptChars] is left out.
     * A weak passage is never added to fill those limits.
     */
    fun mergeSources(
        hits: List<RagHit>,
        question: String,
        maxPromptChars: Int = MAX_PROMPT_CHARS,
        priorExchange: String? = null,
        maxSources: Int = MAX_ANSWER_SOURCES,
        passagesPerSource: Int = MAX_ANSWER_PASSAGES,
    ): List<RagHit> {
        val relevant = relevantOnly(dedupePassages(hits), question)
        val ranked = rankByRelevance(relevant, question)
        val limited = takeSourceBudget(ranked, maxSources, passagesPerSource)
        return passagesThatFit(limited, contextRoom(maxPromptChars, priorExchange))
    }

    /**
     * One tappable citation per file and page. The label is the file name
     * plus the page when the passage has one. A ZIM label is the archive
     * and article. A Bible label is the translation and verse. The same
     * file and page is listed once.
     */
    fun sourceCitations(hits: List<RagHit>): List<SourceLink> {
        val links = mutableListOf<SourceLink>()
        val seen = HashSet<String>()
        for (hit in hits) {
            val kind = hit.linkKind ?: continue
            val target = hit.linkTarget?.takeIf { it.isNotBlank() } ?: continue
            val page = citedPage(hit)
            val label = citationLabel(hit, page)
            if (label.isBlank()) continue
            val key = "$kind\u0000$target\u0000${page ?: hit.locator}"
            if (!seen.add(key)) continue
            links += SourceLink(label, kind, target, page)
        }
        return links
    }

    /** The sources line written under an answer. Each label is the tap target. */
    fun sourceLine(links: List<SourceLink>): String {
        if (links.isEmpty()) return ""
        return "Sources: " + links.joinToString("; ") { it.label }
    }

    private fun citedPage(hit: RagHit): Int? {
        if (hit.linkKind != SourceLinkKind.DOCUMENT) return null
        val match = citedPagePattern.find(hit.locator) ?: citedPagePattern.find(hit.source)
        return match?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }
    }

    private fun citationLabel(hit: RagHit, page: Int?): String {
        val name = hit.source.substringBefore(" · ").trim().ifBlank { hit.source.trim() }
        val place = when (hit.linkKind) {
            SourceLinkKind.ZIM_ARTICLE ->
                hit.source.substringAfter(" · ", "").trim().ifBlank { hit.locator.trim() }
            SourceLinkKind.BIBLE -> hit.locator.trim()
            else -> when {
                page != null -> "p. $page"
                else -> {
                    val locator = hit.locator.trim()
                    when {
                        locator.isEmpty() || locator.equals(name, ignoreCase = true) -> ""
                        locator.startsWith("$name ·", ignoreCase = true) ->
                            locator.substringAfter(" · ").trim()
                        else -> locator
                    }
                }
            }
        }
        return if (place.isBlank() || place.equals(name, ignoreCase = true)) name else "$name · $place"
    }

    /** Prompt + short source label for the user bubble, or (question, null) when nothing matched. */
    fun buildPrompt(
        question: String,
        hits: List<RagHit>,
        maxPromptChars: Int = MAX_PROMPT_CHARS,
        priorExchange: String? = null,
    ): Pair<String, String?> {
        val priorBlock = earlierBlock(priorExchange)
        if (hits.isEmpty()) {
            // No relevant library material: say so explicitly instead of
            // letting a general answer look library-backed.
            return "$priorBlock$NO_LIBRARY_MATCH_INSTRUCTION\n\nQuestion: $question" to null
        }
        val contextText = StringBuilder()
        val included = mutableListOf<RagHit>()
        val room = contextRoom(maxPromptChars, priorExchange)
        for (hit in hits) {
            val block = "[${included.size + 1}] ${hit.source} — ${hit.locator}: ${hit.text}"
            if (contextText.length + block.length > room && included.isNotEmpty()) break
            if (contextText.isNotEmpty()) contextText.append("\n\n")
            contextText.append(block)
            included += hit
        }
        val prompt = "$ANSWER_INSTRUCTION\n\n$priorBlock$contextText\n\nQuestion: $question"
        val label = included.map { it.source }.distinct().joinToString("; ").take(140)
        return prompt to label
    }

    fun termsOf(question: String): List<String> =
        question.lowercase()
            .split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.length >= 3 && it !in stopwords }
            .distinct()
            .take(12)

    /**
     * Search text for this turn. A short follow-up such as "what temperature?"
     * keeps the previous question and a short slice of the previous answer, so
     * retrieval stays on that subject. A new question with its own content
     * words is searched alone.
     */
    fun retrievalQuestion(
        current: String,
        previousUser: String? = null,
        previousAnswer: String? = null,
    ): String {
        if (termsOf(current).size >= 3) return current
        val priorUser = previousUser?.trim().orEmpty()
        if (priorUser.isEmpty()) return current
        val priorAnswer = previousAnswer?.trim()?.take(280).orEmpty()
        return listOf(current, priorUser, priorAnswer).filter { it.isNotBlank() }.joinToString("\n")
    }

    /**
     * Reranks [hits] for general chat: passages whose title/locator contains
     * a question term first, then raw term coverage, then BM25. BM25 alone
     * lets one huge archive dominate (a plant article mentioning "water"
     * outranked the water article for "how do I purify water").
     */
    fun rankForChat(hits: List<RagHit>, question: String): List<RagHit> {
        val terms = termsOf(question)
        if (terms.isEmpty()) return hits
        fun titleMatches(hit: RagHit): Int {
            val title = hit.source.substringAfter("·", hit.source)
            return terms.count { containsTerm(title, it) }
        }
        fun coverage(hit: RagHit): Int {
            val haystack = "${hit.source} ${hit.locator} ${hit.text}"
            return terms.count { containsTerm(haystack, it) }
        }
        return hits.sortedWith(
            compareByDescending<RagHit> { titleMatches(it) }
                .thenByDescending { coverage(it) }
                .thenByDescending { it.score },
        )
    }

    /**
     * Strict relevance gate: keeps only passages that genuinely cover the
     * question, weighted by how rare each term is in the candidate set, so a
     * common word ("red", "water") cannot carry an unrelated passage.
     *
     * There is deliberately no "return everything" fallback. An unrelated
     * passage is worse than none, because the model will cite it as if it
     * answered the question.
     */
    fun relevantOnly(hits: List<RagHit>, question: String): List<RagHit> {
        val terms = termsOf(question)
        if (terms.isEmpty() || hits.isEmpty()) return emptyList()
        val weights = termWeights(terms, hits)
        val total = weights.values.sum()
        if (total <= 0.0) return emptyList()
        val required = minOf(2, terms.size)
        return hits.filter { hit ->
            val body = haystackOf(hit)
            val heading = headingOf(hit)
            val matched = terms.filter { containsTerm(body, it) }
            if (matched.size < required) return@filter false
            val coverage = matched.sumOf { weights[it] ?: 0.0 } / total
            if (coverage < MIN_WEIGHTED_COVERAGE) return@filter false
            // A passage must be about the question, not merely mention a
            // word from it: its title/section has to name a matched term, or
            // its body has to cover most of the question.
            val headingMatch = matched.any { containsTerm(heading, it) }
            headingMatch || coverage >= TITLE_FREE_COVERAGE
        }.sortedByDescending { relevanceOf(it, terms, weights, total) }
    }

    /**
     * Rewrites [RagHit.score] to a common 0..1 relevance scale and sorts by
     * it. Raw per-source scores are not comparable: ZIM passages used to be
     * hard-coded at 80 and always outranked BM25 documents regardless of how
     * well they matched. BM25 now only breaks ties between equal coverage.
     */
    fun rankByRelevance(hits: List<RagHit>, question: String): List<RagHit> {
        val terms = termsOf(question)
        if (terms.isEmpty() || hits.isEmpty()) return hits
        val weights = termWeights(terms, hits)
        val total = weights.values.sum()
        if (total <= 0.0) return hits
        return hits
            .map { hit -> hit to relevanceOf(hit, terms, weights, total) }
            .sortedWith(
                compareByDescending<Pair<RagHit, Double>> { it.second }
                    .thenByDescending { it.first.score },
            )
            .map { (hit, relevance) -> hit.copy(score = relevance) }
    }

    /**
     * Rarity weight per term, computed over the candidate passages only.
     * A term present in most candidates is weak evidence; a term present in
     * one or two is strong evidence.
     */
    private fun termWeights(terms: List<String>, hits: List<RagHit>): Map<String, Double> {
        val haystacks = hits.map(::haystackOf)
        return terms.associateWith { term ->
            val documentFrequency = haystacks.count { containsTerm(it, term) }
            ln(1.0 + hits.size.toDouble() / (1 + documentFrequency))
        }
    }

    private fun haystackOf(hit: RagHit): String =
        "${hit.source} ${hit.locator} ${hit.text}".lowercase()

    private fun headingOf(hit: RagHit): String =
        "${hit.source} ${hit.locator}".lowercase()

    private fun relevanceOf(
        hit: RagHit,
        terms: List<String>,
        weights: Map<String, Double>,
        total: Double,
    ): Double {
        if (total <= 0.0) return 0.0
        val body = haystackOf(hit)
        val heading = headingOf(hit)
        var score = 0.0
        for (term in terms) {
            if (!containsTerm(body, term)) continue
            val weight = weights[term] ?: 0.0
            score += weight
            if (containsTerm(heading, term)) score += weight * HEADING_WEIGHT
        }
        return score / (total * (1.0 + HEADING_WEIGHT))
    }

    /**
     * "purify" matches "purification". A shorter word matches the word and its
     * inflections ("cook", "cooking") and does not match a different word that
     * only begins the same way ("cookies").
     */
    private fun containsTerm(text: String, term: String): Boolean {
        if (term.isEmpty()) return false
        val prefix = if (term.length >= 5) term.take(5) else term
        return text.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).any { token ->
            if (token.isEmpty()) return@any false
            if (term.length >= 5) {
                token.startsWith(prefix)
            } else {
                token == term || isInflection(term, token)
            }
        }
    }

    private fun isInflection(term: String, token: String): Boolean {
        if (!token.startsWith(term) || token.length == term.length) return false
        return token.substring(term.length) in inflections
    }

    /**
     * Keeps at most [perSource] hits per archive (the source prefix before
     * " · "), preserving order. For general chat this stops one huge archive
     * from filling the whole prompt with its own passages.
     */
    private fun earlierBlock(priorExchange: String?): String {
        val earlier = priorExchange?.trim()?.take(560).orEmpty()
        return if (earlier.isEmpty()) "" else "Earlier in this conversation:\n$earlier\n\n"
    }

    /** Same passage text from two files counts once. The higher score is kept. */
    private fun dedupePassages(hits: List<RagHit>): List<RagHit> {
        val best = LinkedHashMap<String, RagHit>()
        for (hit in hits) {
            val text = hit.text.lowercase().replace(Regex("\\s+"), " ").trim()
            val key = text.ifBlank { "${hit.source}\u0000${hit.locator}\u0000${hit.linkTarget.orEmpty()}" }
            val current = best[key]
            if (current == null || hit.score > current.score) best[key] = hit
        }
        return best.values.toList()
    }

    private fun takeSourceBudget(
        hits: List<RagHit>,
        maxSources: Int,
        passagesPerSource: Int,
    ): List<RagHit> {
        if (maxSources <= 0 || passagesPerSource <= 0) return emptyList()
        val passages = HashMap<String, Int>()
        val sources = LinkedHashSet<String>()
        val kept = mutableListOf<RagHit>()
        for (hit in hits) {
            val key = hit.source.substringBefore(" · ")
            val count = passages[key] ?: 0
            if (count >= passagesPerSource) continue
            if (key !in sources && sources.size >= maxSources) continue
            sources += key
            passages[key] = count + 1
            kept += hit
        }
        return kept
    }

    private fun passagesThatFit(hits: List<RagHit>, room: Int): List<RagHit> {
        val kept = mutableListOf<RagHit>()
        var used = 0
        for (hit in hits) {
            val block = "[${kept.size + 1}] ${hit.source} — ${hit.locator}: ${hit.text}"
            val separator = if (used > 0) 2 else 0
            if (used + separator + block.length > room) continue
            used += separator + block.length
            kept += hit
        }
        return kept
    }

    fun limitPerSource(hits: List<RagHit>, perSource: Int): List<RagHit> {
        if (perSource <= 0) return hits
        val counts = HashMap<String, Int>()
        return hits.filter { hit ->
            val key = hit.source.substringBefore(" · ")
            val seen = counts[key] ?: 0
            if (seen >= perSource) {
                false
            } else {
                counts[key] = seen + 1
                true
            }
        }
    }

    /**
     * Full text of the page a hit came from, for the structured
     * "From the sources" finish of a chat answer. ZIM hits carry only a
     * capped snippet in [RagHit.text], so the whole article is re-read
     * (plain text, bounded) — the sections then quote the actual page,
     * including parts past the snippet cap. Document/Bible/map hits
     * already carry their relevant chunk/verse text, which is returned
     * as-is. Best-effort: any failure falls back to [RagHit.text].
     * Call off the main thread.
     */
    fun pageText(context: Context, libraryDir: File, hit: RagHit, maxChars: Int = 8000): String {
        if (hit.linkKind != SourceLinkKind.ZIM_ARTICLE) return hit.text
        return try {
            val parts = hit.linkTarget?.split("|", limit = 2)
            if (parts == null || parts.size != 2) return hit.text
            runCatching { ZimArchive.ensureLoaded(context.applicationContext) }
            val archiveFile = runCatching {
                LibraryFileAccess.resolve(libraryDir, parts[0])
            }.getOrNull() ?: return hit.text
            val archive = ZimArchive.open(context, archiveFile)
            try {
                val item = archive.get(parts[1]) ?: return hit.text
                if (item.tooLarge) return hit.text
                ZimText.plain(item.mime, item.bytes).take(maxChars).ifBlank { hit.text }
            } finally {
                archive.close()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            hit.text
        } catch (_: LinkageError) {
            hit.text
        }
    }

    // ------------------------------------------------------------------
    // Documents (extracted sidecars + loose text files), chunk-scored.
    // ------------------------------------------------------------------

    private class Chunk(
        val source: String,
        val locator: String,
        val text: String,
        val lower: String,
        val linkTarget: String? = null,
    )

    private class CachedChunk(
        val text: String,
        val lower: String,
        val section: String?,
    )

    private class CachedFile(
        val size: Long,
        val lastModified: Long,
        val chunks: List<CachedChunk>,
    )

    private val chunkCacheLock = Any()
    private val chunkCache = object : LinkedHashMap<String, CachedFile>(MAX_CACHED_FILES + 1, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedFile>): Boolean =
            size > MAX_CACHED_FILES
    }

    /**
     * Splits a file into lowercased chunks once per (path, size, mtime).
     * Questions repeat the same corpus, so re-reading, chunking and
     * lowercasing every file on every question was wasted work.
     */
    private fun cachedChunks(file: File, kind: String, load: () -> String): List<CachedChunk> {
        val key = "$kind:${file.absolutePath}"
        val size = file.length()
        val modified = file.lastModified()
        synchronized(chunkCacheLock) {
            val cached = chunkCache[key]
            if (cached != null && cached.size == size && cached.lastModified == modified) {
                return cached.chunks
            }
            val text = load()
            val chunks = if (text.isBlank()) {
                emptyList()
            } else {
                chunkWindows(text).map { chunk ->
                    CachedChunk(chunk, chunk.lowercase(), sectionOf(chunk))
                }
            }
            chunkCache[key] = CachedFile(size, modified, chunks)
            return chunks
        }
    }

    private fun passageHits(context: Context, libraryDir: File, terms: List<String>): List<RagHit> {
        val passages = runCatching {
            PassageIndexRepository(context.applicationContext, libraryDir).use { index ->
                index.search(terms, limit = 40)
            }
        }.getOrDefault(emptyList())
        return passages.map { passage ->
            val locator = PassageText.locator(passage.sectionTitle, passage.pageNumber)
                .ifBlank { passage.fileName }
            RagHit(
                source = passage.fileName,
                locator = locator,
                text = passage.text.trim().take(1400),
                score = terms.count { term ->
                    PassageText.accepts("${passage.fileName} ${passage.sectionTitle.orEmpty()} ${passage.text}", term)
                }.toDouble(),
                linkKind = SourceLinkKind.DOCUMENT,
                linkTarget = passage.relativePath,
            )
        }
    }

    private fun documentHits(
        context: Context,
        libraryDir: File,
        files: List<File>,
        terms: List<String>,
        coveredPaths: Set<String>,
    ): List<RagHit> {
        if (files.isEmpty()) return emptyList()
        val records = sidecarRecords(context, libraryDir, files)
        val chunks = mutableListOf<Chunk>()
        for (file in files) {
            if (chunks.size >= MAX_CHUNKS) break
            val record = records[file.nameWithoutExtension]
            val linkTarget = record?.relativePath ?: relativePathOf(libraryDir, file)
            if (linkTarget in coveredPaths) continue
            val cached = cachedChunks(file, "doc") { readLimited(file, MAX_FILE_CHARS) }
            if (cached.isEmpty()) continue
            val source = record?.displayName ?: displaySourceName(file)
            for (cachedChunk in cached) {
                if (chunks.size >= MAX_CHUNKS) break
                val locator = cachedChunk.section?.let { "$source · $it" } ?: source
                chunks += Chunk(source, locator, cachedChunk.text, cachedChunk.lower, linkTarget)
            }
        }
        return scoreTopChunks(chunks, terms, maxPerSource = MAX_DOC_HITS_PER_FILE)
    }

    private fun sidecarRecords(
        context: Context,
        libraryDir: File,
        files: List<File>,
    ): Map<String, IndexedDocument> {
        val ids = files.mapNotNull { file ->
            file.nameWithoutExtension.takeIf {
                it.matches(Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$"))
            }
        }
        if (ids.isEmpty()) return emptyMap()
        return runCatching {
            DocumentIndexRepository(context.applicationContext, libraryDir).use { repository ->
                ids.mapNotNull { id ->
                    repository.findById(id)?.let { id to it }
                }.toMap()
            }
        }.getOrDefault(emptyMap())
    }

    private fun relativePathOf(libraryDir: File, file: File): String = runCatching {
        libraryDir.canonicalFile.toPath()
            .relativize(file.canonicalFile.toPath()).toString().replace('/', '\\')
    }.getOrElse { file.name }

    private fun displaySourceName(file: File): String =
        file.name.removeSuffix(".extracted.txt").removeSuffix(".txt")

    private fun sectionOf(chunkText: String): String? =
        Regex("""\[([^\]]{1,80})]""").find(chunkText.trimStart())
            ?.groupValues?.get(1)?.trim()?.takeIf { it.isNotBlank() }

    private fun chunkWindows(text: String): List<String> {
        if (text.length <= CHUNK_CHARS) return listOf(text)
        val chunks = mutableListOf<String>()
        var start = 0
        while (start < text.length) {
            val end = minOf(text.length, start + CHUNK_CHARS)
            chunks += text.substring(start, end)
            if (end == text.length) break
            start += CHUNK_CHARS - CHUNK_OVERLAP
        }
        return chunks
    }

    private fun scoreTopChunks(
        chunks: List<Chunk>,
        terms: List<String>,
        maxPerSource: Int,
    ): List<RagHit> {
        if (chunks.isEmpty()) return emptyList()
        val docFreq = terms.associateWith { term ->
            chunks.count { it.lower.contains(term) }
        }
        val scored = chunks.mapIndexed { index, chunk ->
            val sourceLower = chunk.source.lowercase()
            val locatorLower = chunk.locator.lowercase()
            var score = 0.0
            for (term in terms) {
                val tf = countOccurrences(chunk.lower, term).toDouble()
                if (tf <= 0) continue
                val idf = ln(1.0 + chunks.size.toDouble() / (1 + (docFreq[term] ?: 0)))
                score += (tf / (1.0 + ln(1.0 + chunk.text.length / 500.0))) * idf
                if (sourceLower.contains(term)) score += 3.0
                if (locatorLower.contains(term)) score += 1.5
            }
            Triple(chunk, score, index)
        }.filter { it.second > 0.0 }
            .sortedWith(compareByDescending<Triple<Chunk, Double, Int>> { it.second }.thenBy { it.third })

        val perSource = mutableMapOf<String, Int>()
        val results = mutableListOf<RagHit>()
        for ((chunk, score, _) in scored) {
            val count = perSource.getOrDefault(chunk.source, 0)
            if (count >= maxPerSource) continue
            perSource[chunk.source] = count + 1
            results += RagHit(
                chunk.source,
                chunk.locator,
                chunk.text.trim().take(1400),
                score,
                linkKind = if (chunk.linkTarget != null) SourceLinkKind.DOCUMENT else null,
                linkTarget = chunk.linkTarget,
            )
        }
        return results
    }

    private fun countOccurrences(haystack: String, needle: String): Int {
        if (needle.isEmpty()) return 0
        var count = 0
        var from = 0
        while (true) {
            val index = haystack.indexOf(needle, from)
            if (index < 0) return count
            count += 1
            from = index + needle.length
        }
    }

    // ------------------------------------------------------------------
    // ZIM archives via libzim search (existing ZimReference passages).
    // ------------------------------------------------------------------

    private fun zimHits(
        context: Context,
        libraryDir: File,
        archives: List<File>,
        terms: List<String>,
    ): List<RagHit> {
        if (archives.isEmpty()) return emptyList()
        return runCatching {
            // Title hits lead: an article actually named after a question term
            // ("Purified water") beats a huge archive's BM25 text matches.
            val titlePassages = ZimReference.titlePassages(context, archives, terms, limit = 2)
            val passages = ZimReference.passages(context, archives, terms, limit = 3)
            (titlePassages + passages)
                .distinctBy { it.articlePath }
                .mapIndexed { index, passage ->
                    RagHit(
                        passage.source,
                        passage.source,
                        passage.text.take(1200),
                        80.0 - index * 10.0,
                        linkKind = SourceLinkKind.ZIM_ARTICLE,
                        linkTarget = "${relativePathOf(libraryDir, passage.archiveFile)}|${passage.articlePath}",
                        imagePath = passage.imageFiles.firstOrNull()?.absolutePath,
                    )
                }
        }.getOrDefault(emptyList())
    }

    // ------------------------------------------------------------------
    // Bible: KJV FTS verses + user notes/highlights.
    // ------------------------------------------------------------------

    private fun bibleHits(context: Context, terms: List<String>): List<RagHit> {
        val hits = mutableListOf<RagHit>()
        val dbFile = BibleDatabaseInstaller.ensureInstalled(context) ?: return emptyList()
        val db = runCatching {
            SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READONLY)
        }.getOrNull() ?: return emptyList()
        try {
            val bookNames = mutableMapOf<Int, String>()
            db.rawQuery("SELECT id, name FROM books ORDER BY id", null).use { cursor ->
                while (cursor.moveToNext()) bookNames[cursor.getInt(0)] = cursor.getString(1)
            }
            val ftsQuery = terms.joinToString(" ") { "\"${it.replace("\"", "")}\"" }
            if (ftsQuery.isNotBlank()) {
                runCatching {
                    db.rawQuery(
                        "SELECT v.book, v.chapter, v.verse, v.text FROM verses_fts " +
                            "JOIN verses v ON v.id = verses_fts.rowid " +
                            "WHERE verses_fts MATCH ? AND v.translation = 'KJV' " +
                            "ORDER BY bm25(verses_fts) LIMIT 5",
                        arrayOf(ftsQuery),
                    ).use { cursor ->
                        var rank = 0
                        while (cursor.moveToNext()) {
                            val bookId = cursor.getInt(0)
                            val book = bookNames[bookId] ?: "Book $bookId"
                            val locator = "$book ${cursor.getInt(1)}:${cursor.getInt(2)} (KJV)"
                            hits += RagHit(
                                "Bible (KJV)",
                                locator,
                                cursor.getString(3).take(500),
                                55.0 - rank * 5.0,
                                linkKind = SourceLinkKind.BIBLE,
                                linkTarget = "KJV:$bookId:${cursor.getInt(1)}:${cursor.getInt(2)}",
                            )
                            rank += 1
                        }
                    }
                }
            }
            hits += bibleMarkHits(context, db, bookNames, terms)
        } catch (_: Exception) {
            // Bible is best-effort context; other sources still apply.
        } finally {
            db.close()
        }
        return hits
    }

    private fun bibleMarkHits(
        context: Context,
        db: SQLiteDatabase,
        bookNames: Map<Int, String>,
        terms: List<String>,
    ): List<RagHit> {
        val userDbFile = context.getDatabasePath("bible_user.db")
        if (!userDbFile.isFile) return emptyList()
        val userDb = runCatching {
            SQLiteDatabase.openDatabase(userDbFile.path, null, SQLiteDatabase.OPEN_READONLY)
        }.getOrNull() ?: return emptyList()
        val hits = mutableListOf<RagHit>()
        try {
            userDb.rawQuery(
                "SELECT ref, bookmark, highlight, note FROM marks WHERE note != '' OR highlight != 0 OR bookmark != 0",
                null,
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val ref = cursor.getString(0)
                    val parts = ref.split(":")
                    if (parts.size != 4) continue
                    val translation = parts[0]
                    val bookId = parts[1].toIntOrNull() ?: continue
                    val chapter = parts[2].toIntOrNull() ?: continue
                    val verse = parts[3].toIntOrNull() ?: continue
                    val note = cursor.getString(3).orEmpty()
                    val verseText = runCatching {
                        db.rawQuery(
                            "SELECT text FROM verses WHERE translation = ? AND book = ? AND chapter = ? AND verse = ?",
                            arrayOf(translation, bookId.toString(), chapter.toString(), verse.toString()),
                        ).use { verseCursor ->
                            if (verseCursor.moveToFirst()) verseCursor.getString(0) else ""
                        }
                    }.getOrDefault("")
                    val haystack = "$note $verseText".lowercase()
                    val matched = terms.count { it in haystack }
                    if (matched == 0) continue
                    val book = bookNames[bookId] ?: "Book $bookId"
                    val flags = buildList {
                        if (cursor.getInt(1) != 0) add("bookmarked")
                        if (cursor.getInt(2) != 0) add("highlighted")
                    }
                    val locator = "$book $chapter:$verse ($translation" +
                        if (flags.isNotEmpty()) ", ${flags.joinToString(", ")})" else ")"
                    val combined = buildString {
                        append(verseText)
                        if (note.isNotBlank()) append("\nYour note: ").append(note)
                    }
                    hits += RagHit(
                        "Bible (KJV)",
                        locator,
                        combined.take(700),
                        40.0 + matched * 3.0,
                        linkKind = SourceLinkKind.BIBLE,
                        linkTarget = "$translation:$bookId:$chapter:$verse",
                    )
                }
            }
        } catch (_: Exception) {
            return emptyList()
        } finally {
            userDb.close()
        }
        return hits.sortedByDescending { it.score }.take(3)
    }

    // ------------------------------------------------------------------
    // Map metadata (MBTiles metadata table, GPX/KML text).
    // ------------------------------------------------------------------

    private fun mapHits(libraryDir: File, files: List<File>, terms: List<String>): List<RagHit> {
        if (files.isEmpty()) return emptyList()
        val chunks = mutableListOf<Chunk>()
        for (file in files) {
            if (chunks.size >= MAX_CHUNKS) break
            val target = runCatching { LibraryFileAccess.relativePath(libraryDir, file) }.getOrNull()
            val cached = cachedChunks(file, "map") { mapFileText(file) }
            for (cachedChunk in cached) {
                if (chunks.size >= MAX_CHUNKS) break
                chunks += Chunk(file.name, file.name, cachedChunk.text, cachedChunk.lower, target)
            }
        }
        return scoreTopChunks(chunks, terms, maxPerSource = 1)
    }

    private fun mapFileText(file: File): String {
        return when (file.extension.lowercase()) {
            "mbtiles" -> runCatching {
                SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                    val lines = mutableListOf<String>()
                    db.rawQuery("SELECT name, value FROM metadata", null).use { cursor ->
                        while (cursor.moveToNext()) {
                            lines += "${cursor.getString(0)}: ${cursor.getString(1)}"
                        }
                    }
                    lines.joinToString("\n")
                }
            }.getOrDefault("")
            "gpx", "kml" -> runCatching {
                EpubBookParser.stripHtml(readLimited(file, MAX_FILE_CHARS))
            }.getOrDefault("")
            else -> ""
        }
    }

    private fun readLimited(file: File, limitChars: Int): String {
        return runCatching {
            file.inputStream().use { input ->
                val reader = input.bufferedReader(Charsets.UTF_8)
                val buffer = CharArray(8192)
                val text = StringBuilder()
                while (text.length < limitChars) {
                    val count = reader.read(buffer)
                    if (count < 0) break
                    val room = limitChars - text.length
                    text.append(buffer, 0, minOf(count, room))
                }
                text.toString()
            }
        }.getOrDefault("")
    }
}
