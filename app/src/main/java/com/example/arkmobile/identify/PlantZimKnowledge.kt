package com.example.arkmobile.identify

import android.content.Context
import com.example.arkmobile.SourceLink
import com.example.arkmobile.SourceLinkKind
import com.example.arkmobile.library.PlantArticleMatch
import com.example.arkmobile.library.ZimReference
import com.example.arkmobile.library.rag.RagHit
import java.io.File

/**
 * One downloaded plant-archive article, still tied to the BioCLIP
 * scientific name that was searched.
 */
data class CandidateKnowledge(
    val candidate: String,
    val aliases: List<String>,
    val hit: RagHit,
)

/** Whether the plant archive was installed, and the articles that were found. */
data class PlantArchiveLookup(
    val installed: Boolean,
    val articles: List<CandidateKnowledge>,
)

/** One plant-database page the user can open to check an unconfirmed name. */
data class PlantArchiveMatch(
    val name: String,
    val title: String,
    val traits: List<String>,
    val link: SourceLink?,
)

/**
 * Plant-database pages for the names on an Identify answer.
 * [family] is the family of the closest guess. [familyLink] opens the
 * family page when the archive has one, otherwise the species page that
 * named the family.
 */
data class PlantVerification(
    val matches: List<PlantArchiveMatch>,
    val family: String?,
    val familyLink: SourceLink?,
    val familyFromSpeciesArticle: Boolean,
) {
    val links: List<SourceLink>
        get() = matches.mapNotNull { it.link } + listOfNotNull(familyLink)

    fun matchFor(name: String): PlantArchiveMatch? =
        matches.firstOrNull { PlantArticleMatch.sameName(it.name, name) }
}

/**
 * Reads species articles from the installed plant ZIM and chooses which
 * of those articles belongs to a later identification query.
 *
 * This does not copy the archive and does not consult the analysis sample.
 */
object PlantZimKnowledge {

    fun lookup(
        context: Context,
        libraryDir: File,
        scientificNames: List<String>,
    ): PlantArchiveLookup {
        val requested = scientificNames
            .map { it.trim() }
            .filter { PlantArticleMatch.binomialTokens(it).size >= 2 }
            .distinctBy { it.lowercase() }
            .take(IdentifyConfig.BIOCLIP_TOP_K)
        if (requested.isEmpty() || !PlantDatabase.isInstalled(context)) {
            return PlantArchiveLookup(installed = PlantDatabase.isInstalled(context) && requested.isNotEmpty(), articles = emptyList())
        }
        val archive = PlantDatabase.destination(context) ?: return PlantArchiveLookup(installed = false, articles = emptyList())
        val found = ZimReference.candidateArticles(context, libraryDir, archive, requested)
        IdentifyLog.write(
            context,
            "plant zim direct " + requested.joinToString { name ->
                val article = found.firstOrNull { PlantArticleMatch.sameName(it.candidate, name) }
                if (article == null) "$name=miss" else "$name=${article.passage.source}"
            },
        )
        return PlantArchiveLookup(
            installed = true,
            articles = found.map { article ->
                val passage = article.passage
                CandidateKnowledge(
                    candidate = article.candidate,
                    aliases = article.aliases,
                    hit = knowledgeHit(article.candidate, passage.source, passage.text, "${article.relativePath}|${passage.articlePath}", passage.imageFiles.firstOrNull()?.absolutePath),
                )
            },
        )
    }

    /** Family page for [familyName], or null when the archive has no such article. */
    fun familyArticle(
        context: Context,
        libraryDir: File,
        familyName: String,
    ): CandidateKnowledge? {
        if (!PlantArticleMatch.isFamilyName(familyName) || !PlantDatabase.isInstalled(context)) return null
        val archive = PlantDatabase.destination(context) ?: return null
        val found = ZimReference.familyArticle(context, libraryDir, archive, familyName) ?: return null
        val passage = found.passage
        return CandidateKnowledge(
            candidate = familyName,
            aliases = found.aliases,
            hit = knowledgeHit(
                familyName,
                passage.source,
                passage.text,
                "${found.relativePath}|${passage.articlePath}",
                passage.imageFiles.firstOrNull()?.absolutePath,
            ),
        )
    }

    /**
     * Links and titles for the names Identify is about to show.
     * A name with no article is omitted. The family link prefers a family
     * page and falls back to the closest species page that stated the family.
     */
    fun verification(
        articles: List<CandidateKnowledge>,
        orderedNames: List<String>,
        familyName: String?,
        familyArticle: CandidateKnowledge? = null,
    ): PlantVerification? {
        val matches = orderedNames.mapNotNull { name ->
            val article = articles.firstOrNull { PlantArticleMatch.sameName(it.candidate, name) }
                ?: return@mapNotNull null
            val title = article.hit.source.substringAfter("·", article.hit.source).trim()
            PlantArchiveMatch(
                name = name,
                title = title,
                traits = emptyList(),
                link = linkOrNull(name, article.hit),
            )
        }.distinctBy { it.link?.target ?: it.name.lowercase() }
        val withTraits = if (matches.isEmpty()) {
            matches
        } else {
            val leadName = matches.first().name
            val lead = articles.first { PlantArticleMatch.sameName(it.candidate, leadName) }
            val traits = BotanicalExtractor.extract(
                leadName,
                listOf(ScoredHit(lead.hit, 1.0)),
            ).characteristics.take(2)
            listOf(matches.first().copy(traits = traits)) + matches.drop(1)
        }
        val family = familyName?.trim()?.takeIf { PlantArticleMatch.isFamilyName(it) }
        val speciesLink = withTraits.firstOrNull()?.link
        val familyPage = family?.let { name -> familyArticle?.let { linkOrNull(name, it.hit) } }
        val familyFromSpecies = family != null && familyPage == null && speciesLink != null
        val familyLink = if (familyPage != null) {
            familyPage
        } else if (family != null && speciesLink != null) {
            speciesLink.copy(label = family)
        } else {
            null
        }
        if (withTraits.isEmpty() && family == null) return null
        return PlantVerification(
            matches = withTraits,
            family = family,
            familyLink = familyLink,
            familyFromSpeciesArticle = familyFromSpecies,
        )
    }

    private fun linkOrNull(label: String, hit: RagHit): SourceLink? {
        val kind = hit.linkKind ?: return null
        val target = hit.linkTarget ?: return null
        if (target.isBlank()) return null
        return SourceLink(label, kind, target)
    }

    private fun knowledgeHit(
        locator: String,
        source: String,
        text: String,
        target: String,
        imagePath: String?,
    ) = RagHit(
        source = source,
        locator = locator,
        text = text,
        score = 1.0,
        linkKind = SourceLinkKind.ZIM_ARTICLE,
        linkTarget = target,
        imagePath = imagePath,
    )

    /**
     * Articles whose scientific name is the query, or whose title contains
     * that name. A genus-only taxon does not claim a species article.
     * A common name selects an article only when the archive itself supplied
     * that alias and exactly one candidate has it.
     */
    fun hitsFor(
        articles: List<CandidateKnowledge>,
        requestedNames: List<String>,
        query: String,
        requiredTaxon: String?,
    ): List<RagHit> {
        val names = requestedNames.map { it.trim() }.filter { PlantArticleMatch.binomialTokens(it).size >= 2 }
        val probes = listOfNotNull(
            requiredTaxon?.trim()?.takeIf { it.isNotEmpty() },
            query.trim().takeIf { it.isNotEmpty() },
        )
        val exactName = names.firstOrNull { name -> probes.any { PlantArticleMatch.sameName(it, name) } }
        if (exactName != null) {
            return articles
                .filter { PlantArticleMatch.sameName(it.candidate, exactName) }
                .map { it.hit }
        }
        val contained = names.filter { name ->
            probes.any { PlantArticleMatch.titleContainsName(it, name) }
        }
        if (contained.isNotEmpty()) {
            return contained.flatMap { name ->
                articles.filter { PlantArticleMatch.sameName(it.candidate, name) }.map { it.hit }
            }.distinctBy { it.linkTarget ?: it.source }
        }
        val taxonTokens = requiredTaxon?.let { PlantArticleMatch.binomialTokens(it) }.orEmpty()
        if (taxonTokens.size == 1) return emptyList()
        val aliasQuery = query.trim()
        if (aliasQuery.isEmpty() || names.any { PlantArticleMatch.sameName(it, aliasQuery) }) {
            return emptyList()
        }
        val aliasMatches = articles.filter { article ->
            article.aliases.any { PlantArticleMatch.sameName(it, aliasQuery) }
        }
        return if (aliasMatches.size == 1) listOf(aliasMatches.first().hit) else emptyList()
    }

    /**
     * Passages that may be quoted for this species.
     *
     * A one-word taxon is a genus round and returns nothing. A species round
     * keeps that species' plant-archive article, plus another document only
     * when its source or locator contains the same binomial. A missing
     * article stays empty instead of being filled by a related species or
     * an unrelated library passage. A question with no scientific-name
     * candidates keeps ordinary retrieval.
     */
    fun speciesEvidence(
        direct: List<RagHit>,
        retrieved: List<RagHit>,
        requestedNames: List<String>,
        query: String,
        requiredTaxon: String?,
    ): List<RagHit> {
        val names = requestedNames.filter { PlantArticleMatch.binomialTokens(it).size >= 2 }
        if (names.isEmpty()) {
            return if (direct.isEmpty()) retrieved else mergeForCandidate(direct, retrieved)
        }
        if (PlantArticleMatch.binomialTokens(requiredTaxon.orEmpty()).size == 1) return emptyList()
        val probes = listOfNotNull(
            requiredTaxon?.trim()?.takeIf { it.isNotEmpty() },
            query.trim().takeIf { it.isNotEmpty() },
        )
        val exact = names.filter { name -> probes.any { PlantArticleMatch.sameName(it, name) } }
        val species = if (exact.isNotEmpty()) {
            exact
        } else {
            names.filter { name -> probes.any { PlantArticleMatch.titleContainsName(it, name) } }
        }
        if (species.isEmpty()) {
            return if (direct.isEmpty()) emptyList() else mergeForCandidate(direct, retrieved)
        }
        val named = retrieved.filter { hit ->
            val haystack = "${hit.source} ${hit.locator}"
            species.any { PlantArticleMatch.titleContainsName(haystack, it) }
        }
        return merge(direct, named)
    }

    /** Shown when the plant-archive article for [scientificName] was not used. */
    fun missingArticleNote(archiveInstalled: Boolean, scientificName: String): String {
        val reason = if (archiveInstalled) {
            "No article for this species was found in the plant archive, so species-specific edibility and toxicity are unavailable."
        } else {
            "The plant archive is not installed, so no species article is available."
        }
        return "Closest on-device guess: $scientificName. $reason"
    }

    /**
     * Tells the reader which quoted lines came from other library documents.
     * Returns null when every source is the plant archive, or when there is
     * nothing to cite.
     */
    fun otherDocumentNote(archiveInstalled: Boolean, sources: List<String>): String? {
        if (sources.isEmpty() || sources.all { it.startsWith(PlantDatabase.FILE_NAME) }) return null
        val fromArchive = sources.any { it.startsWith(PlantDatabase.FILE_NAME) }
        return when {
            !archiveInstalled ->
                "The plant archive is not installed. These lines are from other documents in your library."
            fromArchive ->
                "Other library documents are listed along with the plant archive. Their lines are not the plant-archive article."
            else ->
                "These lines are from other documents in your library. No plant-archive article was used."
        }
    }

    /**
     * When a species article was found, other passages stay only if they
     * name that same species. The plant article remains first.
     */
    fun mergeForCandidate(direct: List<RagHit>, retrieved: List<RagHit>): List<RagHit> {
        if (direct.isEmpty()) return retrieved
        val species = direct.map { it.locator }.filter { PlantArticleMatch.binomialTokens(it).size >= 2 }
        val supporting = retrieved.filter { hit ->
            val haystack = "${hit.source} ${hit.locator}"
            species.any { PlantArticleMatch.titleContainsName(haystack, it) }
        }
        return merge(direct, supporting)
    }

    /** Direct plant-archive hits stay ahead of other retrieval and are not repeated. */
    fun merge(direct: List<RagHit>, retrieved: List<RagHit>): List<RagHit> {
        val seen = HashSet<String>()
        val out = ArrayList<RagHit>(direct.size + retrieved.size)
        fun add(hit: RagHit) {
            val key = (hit.linkTarget ?: "${hit.source}\u0000${hit.locator}").lowercase()
            if (seen.add(key)) out += hit
        }
        direct.forEach(::add)
        retrieved.forEach(::add)
        return out
    }
}
