package com.example.arkmobile.identify

import android.content.Context
import com.example.arkmobile.LibraryIdentifySearch
import com.example.arkmobile.LibraryStorageManager
import com.example.arkmobile.PhotoLabeler
import com.example.arkmobile.ai.resource.AIResourceManager
import com.example.arkmobile.ai.resource.OperatingMode
import com.example.arkmobile.identify.plant.PlantIdentificationManager
import com.example.arkmobile.identify.plant.PlantSafetyValidator
import com.example.arkmobile.library.PlantArticleMatch
import com.example.arkmobile.library.rag.RagHit
import com.example.arkmobile.library.rag.RagRetriever
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber

enum class ConfidenceTier { HIGH, MEDIUM, LOW }

/** A library hit with its computed term coverage (0..1) for the query. */
data class ScoredHit(
    val hit: RagHit,
    val coverage: Double,
)

/**
 * Pure confidence scoring over [RagHit]s for an identification query.
 * Kept separate from Android/Context so tiers can be unit-tested and the
 * thresholds tuned in [IdentifyConfig].
 *
 * Caps:
 *  - ML-label, user-typed, BioCLIP, and OpenPlants descriptions can reach
 *    at most MEDIUM on text evidence alone. BioCLIP zero-shot naming
 *    disagrees with its teacher on ~28% of species (mostly same-genus), so
 *    a lone BioCLIP name must not claim HIGH; the separate MobileNet visual
 *    corroboration in [IdentifyUseCase] can still lift that MEDIUM to HIGH.
 *    An OpenPlants photo score stays at MEDIUM.
 *  - A vision description flagged unclear (blurry/dark/multi-subject)
 *    always takes the LOW path: poor photos ask for a clearer photo or
 *    more information instead of guessing.
 */
object IdentifyScoring {

    /**
     * Generic appearance words that appear in almost any document; they
     * never count toward coverage on their own (a black photo describes as
     * "dark, black" and must not match half the library). Distinctive terms
     * (names, leaf/shape specifics, imprint codes) drive confidence.
     */
    private val GENERIC_TERMS = setOf(
        "black", "white", "dark", "brown", "green", "red", "yellow", "blue",
        "orange", "purple", "pink", "gray", "grey", "round", "oval", "small",
        "large", "big", "little", "blank", "color", "colour", "shaped",
    )

    fun distinctiveTerms(terms: List<String>): List<String> =
        terms.filter { it.lowercase() !in GENERIC_TERMS }

    /** Fraction of distinctive query terms present in the hit's source/locator/text. */
    fun coverageOf(hit: RagHit, terms: List<String>): Double {
        val distinctive = distinctiveTerms(terms)
        if (distinctive.isEmpty()) return 0.0
        val haystack = "${hit.source} ${hit.locator} ${hit.text}".lowercase()
        val matched = distinctive.count { it in haystack }
        return matched.toDouble() / distinctive.size.toDouble()
    }

    /**
     * True when the hit's source/locator mentions [taxon]'s genus as a whole
     * word. A shared epithet alone ("Phaenocoma prolifera" vs "Ampelopteris
     * prolifera") must never establish a species.
     */
    fun taxonomicMatch(hit: RagHit, taxon: String): Boolean {
        val genus = taxon.lowercase().trim().substringBefore(' ')
        if (genus.isBlank()) return true
        val haystack = "${hit.source} ${hit.locator}".lowercase()
        return Regex("\\b${Regex.escape(genus)}\\b").containsMatchIn(haystack)
    }

    /**
     * Distinctive name/imprint tokens worth matching: the tentative name
     * plus alphanumeric codes (e.g. a pill imprint) from the markings.
     */
    fun nameTokens(description: VisionDescription?): List<String> {
        if (description == null) return emptyList()
        val fromName = tokenize(description.name)
        val fromMarkings = tokenize(description.markings)
            .filter { token -> token.any { it.isDigit() } || token.length >= 5 }
        return (fromName + fromMarkings).distinct()
    }

    fun tierFor(
        terms: List<String>,
        scoredHits: List<ScoredHit>,
        description: VisionDescription?,
        requireNameForHigh: Boolean = false,
    ): ConfidenceTier {
        // Poor photos (blurry/dark/multi-subject) always take the
        // low-confidence path with a request for more information.
        if (description?.unclear == true) return ConfidenceTier.LOW
        val top = scoredHits.maxByOrNull { it.coverage } ?: return ConfidenceTier.LOW
        if (terms.isEmpty() || top.coverage <= 0.0) return ConfidenceTier.LOW

        val tokens = nameTokens(description)
        fun containsToken(haystack: String): Boolean {
            val lower = haystack.lowercase()
            return tokens.any { it in lower }
        }
        val nameInSource = containsToken("${top.hit.source} ${top.hit.locator}")
        val nameAnywhere = nameInSource || containsToken(top.hit.text)

        var tier = when {
            (nameInSource && top.coverage >= IdentifyConfig.HIGH_NAME_COVERAGE) ||
                (!requireNameForHigh && top.coverage >= IdentifyConfig.HIGH_COVERAGE) ->
                ConfidenceTier.HIGH
            top.coverage >= IdentifyConfig.MEDIUM_COVERAGE ||
                (nameAnywhere && top.coverage >= IdentifyConfig.NAME_MEDIUM_COVERAGE) ->
                ConfidenceTier.MEDIUM
            else -> ConfidenceTier.LOW
        }

        // Only the vision-LLM path may claim HIGH on text coverage alone.
        // BioCLIP, OpenPlants, ML labels, and user text cap at MEDIUM here.
        // Visual corroboration elsewhere can still lift BioCLIP; OpenPlants
        // is left at MEDIUM because a photo score is not a certain identification.
        val cappedAtMedium = description == null ||
            description.source != DescriberSource.VISION_MODEL
        if (cappedAtMedium && tier == ConfidenceTier.HIGH) tier = ConfidenceTier.MEDIUM
        return tier
    }

    private fun tokenize(text: String): List<String> =
        text.lowercase()
            .split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.length >= 3 }
            .distinct()

    // ------------------------------------------------------------------
    // Direct-quote analysis of the retrieved passages: the answer quotes
    // the library's own lines under edible/poison/medicinal headings.
    // ------------------------------------------------------------------

    data class AnalyzedInfo(
        val description: List<String> = emptyList(),
        val edible: List<String> = emptyList(),
        val poison: List<String> = emptyList(),
        val medicinal: List<String> = emptyList(),
    ) {
        fun isEmpty(): Boolean =
            description.isEmpty() && edible.isEmpty() && poison.isEmpty() && medicinal.isEmpty()
    }

    private val POISON_PATTERN = Regex(
        "(?i)poison|toxic|deadly|venom|inedible|do not eat|don't eat|unsafe to eat|cannot be eaten",
    )
    // No bare "used for": any object can be "used for" ship's masts, timber,
    // etc., which leaked unrelated sentences into medicinal sections.
    private val MEDICINAL_PATTERN = Regex(
        "(?i)medicinal|medicine|treat|remed|heal|poultice|infusion|tincture|salve|ointment",
    )
    private val EDIBLE_PATTERN = Regex(
        "(?i)edible|can be eaten|eat raw|\\beat\\b|cook|boil|bake|fried|recipe|prepare|steamed|roasted|nutritious",
    )

    /**
     * Follow-up queries for the deepening search rounds: (query, candidate
     * name override). Ordered most-specific first. Blank/duplicate queries
     * relative to [originalQuery] are dropped.
     */
    fun followUpQueries(
        description: VisionDescription?,
        topHitSource: String?,
        originalQuery: String,
    ): List<Pair<String, String?>> {
        val out = mutableListOf<Pair<String, String?>>()
        fun add(query: String, candidateName: String?) {
            val trimmed = query.trim()
            if (trimmed.isBlank()) return
            if (trimmed.equals(originalQuery.trim(), ignoreCase = true)) return
            if (out.any { it.first.equals(trimmed, ignoreCase = true) }) return
            out += trimmed to candidateName
        }
        val nameAndMarkings = listOfNotNull(
            description?.name?.takeIf { it.isNotBlank() },
            description?.markings?.takeIf { it.isNotBlank() },
        ).joinToString(" ")
        add(nameAndMarkings, description?.name)
        val candidateTitle = topHitSource
            ?.substringAfter("·", "")
            ?.substringBefore("—")?.trim().orEmpty()
            .ifBlank { topHitSource?.substringAfter("·", "")?.trim().orEmpty() }
        if (candidateTitle.isNotBlank()) {
            val candidateQuery = listOf(candidateTitle, description?.markings.orEmpty())
                .map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" ")
            add(candidateQuery, candidateTitle)
        }
        val distinctive = RagRetriever.termsOf(originalQuery)
            .filter { it.lowercase() !in GENERIC_TERMS }
            .joinToString(" ")
        add(distinctive, description?.name)
        return out
    }

    /** Best tier this description can ever reach (caps applied). */
    fun maxAchievableTier(description: VisionDescription?): ConfidenceTier = when {
        description?.unclear == true -> ConfidenceTier.LOW
        description?.source == DescriberSource.VISION_MODEL -> ConfidenceTier.HIGH
        else -> ConfidenceTier.MEDIUM
    }

    fun tierRank(tier: ConfidenceTier): Int = when (tier) {
        ConfidenceTier.HIGH -> 3
        ConfidenceTier.MEDIUM -> 2
        ConfidenceTier.LOW -> 1
    }

    fun sentencesOf(text: String): List<String> {
        val cleaned = text.replace('\n', ' ')
        val sentences = cleaned
            .split(Regex("(?<=[.!?])\\s+"))
            .map { it.replace(Regex("\\s+"), " ").trim() }
            .filter { it.length in 20..320 }
        // Passage text is capped (e.g. 1200 chars), so the final fragment is
        // often cut mid-word ("... 3.1mg i"). Quoting it as a complete line
        // looks broken; drop it when complete sentences remain.
        val trimmed = cleaned.trim()
        return if (
            sentences.size > 1 &&
            trimmed.isNotEmpty() &&
            !Regex("[.!?\"'”)\\]]$").containsMatchIn(trimmed)
        ) {
            sentences.dropLast(1)
        } else {
            sentences
        }
    }

    fun analyze(scoredHits: List<ScoredHit>, description: VisionDescription?): AnalyzedInfo {
        val tokens = nameTokens(description)
        val allSentences = scoredHits.flatMap { sentencesOf(it.hit.text) }.distinct()
        fun pick(predicate: (String) -> Boolean, cap: Int = 2): List<String> =
            allSentences.filter(predicate).take(cap)
        val poison = pick({ POISON_PATTERN.containsMatchIn(it) })
        val medicinal = pick({ MEDICINAL_PATTERN.containsMatchIn(it) && !POISON_PATTERN.containsMatchIn(it) })
        val edible = pick({
            EDIBLE_PATTERN.containsMatchIn(it) && !POISON_PATTERN.containsMatchIn(it)
        })
        val named = pick({ sentence ->
            tokens.any { token -> token in sentence.lowercase() }
        })
        val descriptionQuotes = if (named.isNotEmpty()) {
            named
        } else {
            allSentences.take(2)
        }
        return AnalyzedInfo(
            description = descriptionQuotes,
            edible = edible,
            poison = poison,
            medicinal = medicinal,
        )
    }

    /** Question words that appear in almost any sentence/page and so must
     *  not drive which quoted lines a chat answer shows. */
    private val QUESTION_FILLER = setOf(
        "what", "does", "did", "look", "looks", "like", "describe", "tell",
        "about", "plant", "plants", "species", "kind",
    )

    /** Appearance vocabulary, used only when the prompt asks what something
     *  looks like / to describe it. */
    private val APPEARANCE_TERMS = listOf(
        "leaves", "leaf", "stem", "stems", "flower", "flowers", "grows",
        "growing", "growth", "perennial", "annual", "rosette", "taproot",
        "root", "roots", "petal", "petals", "seed", "seeds", "tall",
        "branches", "branching",
    )

    private val PAGE_NOISE = listOf(
        "find plants", "survival guide", "about licensing", "home /",
    )

    /**
     * Chat-answer variant of [analyze], over ONE page's text: the page the
     * answer (and its picture) came from. Pooling sentences across several
     * retrieved passages leaked unrelated lines into the structured
     * sections (e.g. another plant's timber/mast sentence under
     * "Medicinal"), and taking the first two sentences as "Description"
     * quoted whatever the capped snippet happened to start with.
     *
     * Categories keep [analyze]'s patterns and 2-quote caps. Description
     * lines are the remaining sentences ranked by distinctive prompt-term
     * overlap (plus appearance vocabulary for "what does it look like"
     * prompts); nothing qualifies to an empty description section rather
     * than quoting a random snippet opener.
     */
    /**
     * Neutral "From the sources" quotes for general chat: sentences of
     * [pageText] that overlap the question's distinctive terms, ranked and
     * capped. Unlike [analyzeChatPage] nothing is forced into plant/food/
     * medicine categories.
     */
    fun chatSourceQuotes(
        pageText: String,
        promptTerms: List<String>,
        cap: Int = 3,
    ): List<String> {
        val terms = distinctiveTerms(promptTerms)
            .filter { it.lowercase() !in QUESTION_FILLER }
        if (terms.isEmpty()) return emptyList()
        val required = minOf(2, terms.size)
        return sentencesOf(pageText)
            .filter { sentence ->
                val lower = sentence.lowercase()
                PAGE_NOISE.none { it in lower }
            }
            .distinct()
            .mapNotNull { sentence ->
                val lower = sentence.lowercase()
                val score = terms.count { it in lower }
                if (score >= required) sentence to score else null
            }
            .sortedByDescending { it.second }
            .take(cap)
            .map { it.first }
    }

    fun analyzeChatPage(pageText: String, promptTerms: List<String>, prompt: String): AnalyzedInfo {
        val sentences = sentencesOf(pageText)
            .filter { sentence ->
                val lower = sentence.lowercase()
                PAGE_NOISE.none { it in lower }
            }
            .distinct()
        fun pick(predicate: (String) -> Boolean, cap: Int = 2): List<String> =
            sentences.filter(predicate).take(cap)
        val poison = pick({ POISON_PATTERN.containsMatchIn(it) })
        val medicinal = pick({
            MEDICINAL_PATTERN.containsMatchIn(it) && !POISON_PATTERN.containsMatchIn(it)
        })
        val edible = pick({
            EDIBLE_PATTERN.containsMatchIn(it) && !POISON_PATTERN.containsMatchIn(it)
        })
        val categorized = (poison + medicinal + edible).toSet()
        val distinctive = distinctiveTerms(promptTerms)
            .filter { it.lowercase() !in QUESTION_FILLER }
        val promptLower = prompt.lowercase()
        val asksAppearance = listOf("look", "looks", "like", "describe", "appearance")
            .any { it in promptLower }
        val descriptionQuotes = sentences
            .filter { it !in categorized }
            .mapNotNull { sentence ->
                val lower = sentence.lowercase()
                var score = 0
                for (term in distinctive) {
                    if (term.lowercase() in lower) score += 3
                }
                if (asksAppearance) {
                    for (term in APPEARANCE_TERMS) {
                        if (term in lower) score += 1
                    }
                }
                if (score > 0) sentence to score else null
            }
            .sortedByDescending { it.second }
            .take(2)
            .map { it.first }
        return AnalyzedInfo(
            description = descriptionQuotes,
            edible = edible,
            poison = poison,
            medicinal = medicinal,
        )
    }
}

/** The outcome of one identification attempt, ready to show in chat. */
data class IdentifyResult(
    val tier: ConfidenceTier,
    val description: VisionDescription?,
    val hits: List<ScoredHit>,
    val queryTerms: List<String>,
    val message: String,
    /** Clickable citation targets matching the Sources line labels. */
    val links: List<com.example.arkmobile.SourceLink> = emptyList(),
    /** First display picture from the cited sources, when available. */
    val imagePath: String? = null,
    /** Article the picture was retrieved from (photo tap target). */
    val imageLink: com.example.arkmobile.SourceLink? = null,
)

/**
 * Offline identification orchestration:
 * photo → BioCLIP 2.5 Mobile species candidates (primary for plants,
 * corroborated by the MobileNet visual index and ML Kit labels; Gemma
 * vision-language description demoted to a non-plant fallback when
 * already installed, then ML Kit) → hybrid text search over the local
 * library. BioCLIP names are looked up directly in the installed plant ZIM
 * ([PlantZimKnowledge]). Another library passage is quoted only when it
 * names that same species.
 * Confidence tier → chat-ready message with sources and disclaimers.
 *
 * Typed follow-ups ("I think it is a death cap, yellow spots") enter via
 * [identifyWithText] and are searched the same way.
 */
class IdentifyUseCase(context: Context) {

    private val appContext = context.applicationContext
    private val libraryDir = LibraryStorageManager(appContext).libraryDir
    private val bioClipDescriber = BioClipPlantDescriber(appContext)
    private val visionDescriber = GemmaVisionDescriber(appContext)
    private val labelDescriber = LabelFallbackDescriber()
    private val photoLabeler = PhotoLabeler()
    private val plantIdentifier = PlantIdentificationManager(appContext)

    /**
     * Outcome of the photo-description chain. BioCLIP names are kept even
     * when the acceptance gate rejects them so retrieval can still search
     * them taxonomically instead of dropping the only plant evidence.
     * [caution] is appended to the result. It carries the do-not-eat note
     * for an OpenPlants name and is never an edibility claim.
     */
    private data class PhotoDescription(
        val description: VisionDescription?,
        val bioClipCandidates: List<BioClipCandidate>,
        val caution: String? = null,
    )

    /** OpenPlants ran and either named the photo or asked for the BioCLIP chain. */
    private data class OpenPlantsRead(
        val usable: Boolean,
        val photo: PhotoDescription?,
        val caution: String?,
    )

    /** One deepening round: query, the name it may establish, and the taxon a hit must mention. */
    private data class FollowUp(
        val query: String,
        val candidateName: String?,
        val requiredTaxon: String? = null,
    )

    suspend fun identifyPhoto(photoPath: String, userDescription: String? = null): IdentifyResult {
        // A usable OpenPlants name is looked up on its own. The BioCLIP
        // session stays closed for that photo. Missing, uncertain, or failed
        // classification falls through to the current chain.
        val plantRead = readOpenPlants(photoPath)
        if (plantRead?.usable == true && plantRead.photo != null) {
            val described = plantRead.photo
            val query = listOfNotNull(
                described.description?.searchText()?.takeIf { it.isNotBlank() },
                userDescription?.trim()?.takeIf { it.isNotBlank() },
            ).joinToString(" ")
            return searchAndRender(
                query,
                described.description,
                bioClipCandidates = described.bioClipCandidates,
                caution = described.caution,
            )
        }
        // Visual similarity against the plant database's own photos narrows
        // candidates independently of the vision model's naming. The index
        // builds in the background on first use after the DB lands.
        PlantVisualSearch.maybeBuildAsync(appContext)
        val visualCandidates = try {
            PlantVisualSearch.search(appContext, photoPath)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyList()
        }
        if (visualCandidates.isNotEmpty()) {
            IdentifyLog.write(
                appContext,
                "visual candidates=" + visualCandidates.joinToString { "${it.title}@${"%.2f".format(it.similarity)}" },
            )
        }
        val described = describePhoto(photoPath, visualCandidates, plantRead?.caution)
        // Any details the user typed after the photo are appended to the
        // visual description's query so they sharpen retrieval without
        // replacing what the photo itself established.
        val query = listOfNotNull(
            described.description?.searchText()?.takeIf { it.isNotBlank() },
            userDescription?.trim()?.takeIf { it.isNotBlank() },
        ).joinToString(" ")
        return searchAndRender(
            query,
            described.description,
            visualCandidates,
            described.bioClipCandidates,
            described.caution,
        )
    }

    /**
     * Loads OpenPlants only for this photo, then releases it. Returns null
     * when the package is missing, memory is low, or classification produced
     * no names. An uncertain score is not a firm identification.
     */
    private suspend fun readOpenPlants(photoPath: String): OpenPlantsRead? {
        if (!plantIdentifier.isInstalled()) return null
        val mode = AIResourceManager.mode(appContext)
        if (mode == OperatingMode.LOW_MEMORY || mode == OperatingMode.EMERGENCY) {
            IdentifyLog.write(appContext, "openplants skipped under $mode")
            return null
        }
        val predictions = try {
            withTimeoutOrNull(IdentifyConfig.OPENPLANTS_TIMEOUT_MS) {
                plantIdentifier.classify(photoPath)
            } ?: emptyList()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: LinkageError) {
            emptyList()
        } catch (_: Exception) {
            emptyList()
        }
        if (predictions.isEmpty()) {
            IdentifyLog.write(appContext, "openplants produced no names")
            return null
        }
        val top = predictions.first()
        val uncertain = PlantSafetyValidator.uncertain(predictions)
        IdentifyLog.write(
            appContext,
            "openplants usable=${!uncertain} top=${top.name}@${"%.2f".format(top.probability)}",
        )
        if (uncertain) {
            return OpenPlantsRead(
                usable = false,
                photo = null,
                caution = PlantSafetyValidator.uncertainNote(predictions),
            )
        }
        val candidates = predictions.map { BioClipCandidate(it.name, it.probability) }
        return OpenPlantsRead(
            usable = true,
            caution = PlantSafetyValidator.PHOTO_IS_NOT_PROOF,
            photo = PhotoDescription(
                description = VisionDescription(
                    kind = SubjectKind.PLANT,
                    name = top.name,
                    source = DescriberSource.OPENPLANTS,
                    alternates = predictions.drop(1).map { it.name },
                ),
                bioClipCandidates = candidates,
                caution = PlantSafetyValidator.PHOTO_IS_NOT_PROOF,
            ),
        )
    }

    suspend fun identifyWithText(text: String): IdentifyResult {
        val description = VisionDescription(
            kind = SubjectKind.OTHER,
            name = text.trim(),
            source = DescriberSource.USER_TEXT,
        )
        // Reuse the established typed-description cleanup (drops generic
        // words) for the query, while keeping the user's words as the name.
        val query = LibraryIdentifySearch.explanationTerms(text)
            .joinToString(" ")
            .ifBlank { text }
        return searchAndRender(query, description)
    }

    /**
     * Photo description chain. BioCLIP 2.5 Mobile is primary for plants:
     * its top candidate names the photo only when independently
     * corroborated (MobileNet genus match, or a plant-like ML Kit label
     * with a clear BioCLIP winner — see [BioClipScoring.accepted]).
     * Anything else falls through to the cheap ML Kit label first and only
     * escalates to the large Gemma vision engine when that label is
     * inconclusive. BioCLIP failure/missing assets never block this.
     */
    private suspend fun describePhoto(
        photoPath: String,
        visualCandidates: List<VisualCandidate>,
        caution: String? = null,
    ): PhotoDescription {
        val bioCandidates = try {
            // Staged budget: the visual stage is bounded separately from the
            // vision-LLM fallback so a slow ONNX load cannot eat the whole
            // identify timeout.
            withTimeoutOrNull(IdentifyConfig.BIOCLIP_TIMEOUT_MS) {
                bioClipDescriber.classify(photoPath)
            } ?: emptyList()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyList()
        }
        if (bioCandidates.isNotEmpty()) {
            val labels = try {
                photoLabeler.label(photoPath)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                emptyList()
            }
            val accepted = BioClipScoring.accepted(
                candidates = bioCandidates,
                visualTitles = visualCandidates.map { it.title },
                mlPlantLike = LibraryIdentifySearch.hasPlantLikeLabel(labels),
                mlNonPlantVeto = LibraryIdentifySearch.hasNonPlantVetoLabel(labels),
                minSimilarityForMl = IdentifyConfig.BIOCLIP_ML_MIN_SIMILARITY,
                minMarginForMl = IdentifyConfig.BIOCLIP_ML_MIN_MARGIN,
            )
            IdentifyLog.write(
                appContext,
                "bioclip accepted=$accepted labels=" +
                    labels.joinToString { "${it.name}@${"%.2f".format(it.confidence)}" },
            )
            if (accepted) {
                return PhotoDescription(
                    description = VisionDescription(
                        kind = SubjectKind.PLANT,
                        name = bioCandidates[0].label,
                        source = DescriberSource.BIOCLIP,
                        alternates = bioCandidates.drop(1).map { it.label },
                    ),
                    bioClipCandidates = bioCandidates,
                    caution = caution,
                )
            }
        }
        // ML Kit labels are cheap and already used to corroborate BioCLIP;
        // a usable label is enough to skip the multi-gigabyte vision engine.
        val labels = try {
            labelDescriber.describe(photoPath)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        if (labels != null && !labels.isBlank()) return PhotoDescription(labels, bioCandidates, caution)
        // Expensive fallback only when the cheap evidence was inconclusive.
        val vision = try {
            visionDescriber.describe(photoPath)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        return PhotoDescription(vision ?: labels, bioCandidates, caution)
    }

    private suspend fun searchAndRender(
        query: String,
        description: VisionDescription?,
        visualCandidates: List<VisualCandidate> = emptyList(),
        bioClipCandidates: List<BioClipCandidate> = emptyList(),
        caution: String? = null,
    ): IdentifyResult {
        val requestedNames = bioClipCandidates.map { it.label }
        val plantLookup = withContext(Dispatchers.IO) {
            PlantZimKnowledge.lookup(appContext, libraryDir, requestedNames)
        }
        val plantArticles = plantLookup.articles
        suspend fun evaluate(
            roundQuery: String,
            roundDescription: VisionDescription?,
            requireNameForHigh: Boolean,
            requiredTaxon: String? = null,
        ): Triple<ConfidenceTier, List<ScoredHit>, List<String>> {
            val roundTerms = RagRetriever.termsOf(roundQuery)
            val retrieved = if (roundTerms.isEmpty()) {
                emptyList()
            } else {
                try {
                    withContext(Dispatchers.IO) {
                        RagRetriever.retrieve(appContext, libraryDir, roundQuery, maxHits = MAX_HITS)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    emptyList()
                }
            }
            val direct = PlantZimKnowledge.hitsFor(
                plantArticles,
                requestedNames,
                roundQuery,
                requiredTaxon,
            )
            val directKeys = direct.mapTo(HashSet()) { (it.linkTarget ?: it.source).lowercase() }
            val roundHits = PlantZimKnowledge.speciesEvidence(
                direct,
                retrieved,
                requestedNames,
                roundQuery,
                requiredTaxon,
            )
            val roundScored = roundHits
                .map { ScoredHit(it, IdentifyScoring.coverageOf(it, roundTerms)) }
                .filter { requiredTaxon == null || IdentifyScoring.taxonomicMatch(it.hit, requiredTaxon) }
                .sortedWith(
                    compareByDescending<ScoredHit> { it.coverage }
                        .thenByDescending { (it.hit.linkTarget ?: it.hit.source).lowercase() in directKeys },
                )
            val roundTier = IdentifyScoring.tierFor(
                roundTerms, roundScored, roundDescription, requireNameForHigh,
            )
            return Triple(roundTier, roundScored, roundTerms)
        }

        // A BioCLIP name is matched taxonomically even in the first round:
        // otherwise "Phaenocoma prolifera" accepts "Ampelopteris prolifera"
        // on the shared epithet alone.
        val initialTaxon = description?.takeIf {
            it.source == DescriberSource.BIOCLIP || it.source == DescriberSource.OPENPLANTS
        }?.name
        var (tier, scored, terms) = evaluate(
            query, description, requireNameForHigh = false, requiredTaxon = initialTaxon,
        )
        // BioCLIP order stays the displayed species. A later round may add
        // evidence for that same name. It does not replace the leader when
        // another candidate has a better article.
        val visualLeader = description
        var bestDescription = visualLeader
        // Search deeper until the best achievable tier is reached: try
        // narrower/candidate-derived queries (name+imprint, candidate name
        // from the top hit, distinctive terms) so a high-probability match
        // is found whenever the library actually contains it.
        val maxTier = IdentifyScoring.maxAchievableTier(description)
        if (tier != maxTier) {
            // Visual nearest-neighbour candidates lead the deepening rounds:
            // their article titles become candidate-name queries.
            val visualFollowUps = visualCandidates.take(2).map { candidate ->
                val candidateQuery = listOf(candidate.title, description?.markings.orEmpty())
                    .map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" ")
                candidateQuery to candidate.title
            }.filter { it.first.isNotBlank() }
            // BioCLIP runner-up species (top-2..top-5) deepen the same way:
            // each becomes a candidate-name query with a strict
            // name-in-source requirement for HIGH.
            val bioFollowUps = description?.alternates.orEmpty().map { alternate ->
                alternate to alternate
            }
            // BioCLIP names are searched even when the acceptance gate said
            // no: each becomes a strict taxonomic round (full binomial, then
            // genus) so a shared epithet can never establish a species.
            val taxonomicFollowUps = bioClipCandidates.take(5).flatMap { candidate ->
                val binomial = candidate.label.trim()
                val genus = binomial.substringBefore(' ')
                listOf(
                    FollowUp(binomial, binomial, requiredTaxon = binomial),
                    FollowUp("$genus sp.", "$genus sp.", requiredTaxon = genus),
                )
            }
            val followUps = (
                visualFollowUps.map { FollowUp(it.first, it.second) } +
                    bioFollowUps.map { FollowUp(it.first, it.second, requiredTaxon = it.second) } +
                    taxonomicFollowUps +
                    IdentifyScoring.followUpQueries(
                        description,
                        scored.firstOrNull()?.hit?.source,
                        query,
                    ).map { FollowUp(it.first, it.second) }
                ).distinctBy { it.query.lowercase() }
            for (followUp in followUps) {
                val followQuery = followUp.query
                val candidateName = followUp.candidateName
                val sameLeader = bioClipCandidates.isEmpty() ||
                    PlantCandidateRanking.mayAdoptRound(visualLeader?.name, candidateName)
                if (!sameLeader) continue
                val roundDescription = if (
                    candidateName.isNullOrBlank() || candidateName == description?.name
                ) {
                    description
                } else {
                    description?.copy(name = candidateName)
                }
                val (roundTier, roundScored, roundTerms) = evaluate(
                    followQuery, roundDescription, requireNameForHigh = true,
                    requiredTaxon = followUp.requiredTaxon,
                )
                IdentifyLog.write(
                    appContext,
                    "deepen tier=$roundTier query='$followQuery' top=${roundScored.firstOrNull()?.hit?.source}",
                )
                if (IdentifyScoring.tierRank(roundTier) > IdentifyScoring.tierRank(tier)) {
                    tier = roundTier
                    scored = roundScored
                    terms = roundTerms
                    if (bioClipCandidates.isEmpty()) bestDescription = roundDescription
                }
                if (tier == maxTier) break
            }
        }
        // Visual corroboration: a strong photo similarity whose article is
        // also among the text hits lifts MEDIUM to HIGH.
        val visualTop = visualCandidates.firstOrNull()
        if (tier == ConfidenceTier.MEDIUM && visualTop != null &&
            visualTop.similarity >= IdentifyConfig.VISUAL_HIGH_SIMILARITY &&
            bestDescription?.unclear != true &&
            bestDescription?.source != DescriberSource.OPENPLANTS
        ) {
            val corroborated = scored.any { scoredHit ->
                scoredHit.hit.source.contains(visualTop.title) ||
                    visualTop.title.contains(scoredHit.hit.source.substringAfterLast("·").trim())
            }
            if (corroborated) {
                tier = ConfidenceTier.HIGH
                IdentifyLog.write(appContext, "visual corroboration -> HIGH (${visualTop.title} @${visualTop.similarity})")
            }
        }
        // Nothing matched even the BioCLIP genus: say so instead of showing
        // an unrelated species that merely shares a word.
        val notInLibrary = bioClipCandidates.firstOrNull()?.label
            ?.takeIf { tier == ConfidenceTier.LOW }
        val displayDescription = if (bioClipCandidates.isEmpty()) {
            bestDescription
        } else {
            val name = PlantCandidateRanking.displayedSpecies(visualLeader?.name, bestDescription?.name)
            if (name.isNullOrBlank() || name == bestDescription?.name) {
                bestDescription
            } else {
                (bestDescription ?: visualLeader)?.copy(name = name)
            }
        }
        val hitsSummary = scored.take(3)
            .joinToString { "${it.hit.source}@${"%.2f".format(it.coverage)}" }
        IdentifyLog.write(
            appContext,
            "tier=$tier source=${displayDescription?.source} kind=${displayDescription?.kind} " +
                "name=${displayDescription?.name} terms=$terms hits=$hitsSummary",
        )
        Timber.tag(TAG).i(
            "tier=%s source=%s kind=%s name=%s terms=%s topCoverage=%.2f hits=%s",
            tier,
            displayDescription?.source,
            displayDescription?.kind,
            displayDescription?.name,
            terms,
            scored.firstOrNull()?.coverage ?: 0.0,
            hitsSummary,
        )
        val shown = scored.filter { it.coverage > 0.0 }.take(MAX_SHOWN_HITS)
        val analyzed = if (tier == ConfidenceTier.LOW) {
            IdentifyScoring.AnalyzedInfo()
        } else {
            IdentifyScoring.analyze(shown, displayDescription)
        }
        val links = shown.mapNotNull { scoredHit ->
            val kind = scoredHit.hit.linkKind ?: return@mapNotNull null
            val target = scoredHit.hit.linkTarget ?: return@mapNotNull null
            com.example.arkmobile.SourceLink(scoredHit.hit.source, kind, target)
        }.distinctBy { it.label }
        IdentifyLog.write(appContext, "links=${links.size} ${links.map { it.label + "->" + it.kind }}")
        return IdentifyResult(
            tier = tier,
            description = displayDescription,
            hits = scored,
            queryTerms = terms,
            message = render(
                tier,
                displayDescription,
                shown,
                analyzed,
                notInLibrary,
                archiveInstalled = plantLookup.installed,
                speciesLookup = requestedNames.any { PlantArticleMatch.binomialTokens(it).size >= 2 },
                alternativesNote = PlantCandidateRanking.alternativesNote(
                    PlantCandidateRanking.alternatives(
                        candidates = bioClipCandidates,
                        displayedName = displayDescription?.name,
                        articles = plantArticles.map { it.candidate to it.hit.source },
                    ),
                ),
                caution = caution,
            ),
            links = links,
            imagePath = shown.firstOrNull { it.hit.imagePath != null }?.hit?.imagePath,
            imageLink = shown.firstOrNull { it.hit.imagePath != null }?.hit?.let { hit ->
                val kind = hit.linkKind ?: return@let null
                val target = hit.linkTarget ?: return@let null
                com.example.arkmobile.SourceLink(hit.source, kind, target)
            },
        )
    }

    private fun render(
        tier: ConfidenceTier,
        description: VisionDescription?,
        shown: List<ScoredHit>,
        analyzed: IdentifyScoring.AnalyzedInfo,
        notInLibrary: String? = null,
        archiveInstalled: Boolean = false,
        speciesLookup: Boolean = false,
        alternativesNote: String? = null,
        caution: String? = null,
    ): String {
        val lines = mutableListOf<String>()

        when (tier) {
            ConfidenceTier.HIGH -> {
                val name = bestName(description, shown)
                lines += if (name.isNotBlank()) {
                    "Identification: $name"
                } else {
                    "Identification from your library sources:"
                }
            }
            ConfidenceTier.MEDIUM -> {
                val name = bestName(description, shown)
                lines += if (name.isNotBlank()) {
                    "Best guess: $name"
                } else {
                    "Best guess from your library sources:"
                }
                lines += ""
                lines += IdentifyConfig.MEDIUM_CONFIDENCE_WARNING
            }
            ConfidenceTier.LOW -> {
                lines += LibraryIdentifySearch.COULD_NOT_IDENTIFY
                if (notInLibrary != null) {
                    lines += ""
                    lines += if (speciesLookup) {
                        PlantZimKnowledge.missingArticleNote(archiveInstalled, notInLibrary)
                    } else {
                        "Closest on-device guess: $notInLibrary. I could not find this species in your library."
                    }
                }
                lines += ""
                lines += "Tip: send a clearer close-up photo, or add color, size, location, markings, or a name you suspect, and I will search again."
            }
        }

        // One best-guess answer, backed by direct lines quoted from the
        // retrieved passages under analysis headings (description, edibility
        // and cooking, poison, medicinal use/preparation), then sources.
        if (tier != ConfidenceTier.LOW) {
            fun section(title: String, quotes: List<String>) {
                if (quotes.isEmpty()) return
                lines += ""
                lines += title
                quotes.forEach { lines += "\"$it\"" }
            }
            section("Description", analyzed.description)
            section("Edible / cooking", analyzed.edible)
            section("Poisonous", analyzed.poison)
            section("Medicinal value / preparation", analyzed.medicinal)
            if (shown.isNotEmpty()) {
                lines += ""
                lines += "Sources: " + shown.map { it.hit.source }.distinct().joinToString("; ")
            }
            if (speciesLookup) {
                PlantZimKnowledge.otherDocumentNote(archiveInstalled, shown.map { it.hit.source })
                    ?.let { note ->
                        lines += ""
                        lines += note
                    }
            }
        }

        val topText = shown.firstOrNull()?.hit?.text.orEmpty()
        if (analyzed.poison.isNotEmpty() || AVOID_PATTERN.containsMatchIn(topText)) {
            lines += ""
            lines += IdentifyConfig.POISON_WARNING
        }

        val medical = description?.looksLikeMedicine() == true ||
            shown.any { MEDICINE_PATTERN.containsMatchIn(it.hit.source + " " + it.hit.locator) }
        if (medical) {
            lines += ""
            lines += IdentifyConfig.MEDICAL_DISCLAIMER
        }
        if (!alternativesNote.isNullOrBlank()) {
            lines += ""
            lines += alternativesNote
        }
        if (!caution.isNullOrBlank()) {
            lines += ""
            lines += caution
        }
        return lines.joinToString("\n")
    }

    private fun bestName(description: VisionDescription?, scored: List<ScoredHit>): String {
        val fromDescription = description?.name?.trim().orEmpty()
        if (fromDescription.isNotBlank()) return fromDescription
        return scored.firstOrNull()?.hit?.source?.trim().orEmpty()
    }

    private companion object {
        const val TAG = "ArkIdentify"

        // Retrieve wide, then rank by coverage: RagRetriever's raw scores mix
        // per-source scales (ZIM/Bible fixed values outrank document BM25),
        // so a narrow top-N can crowd out the best-coverage document hit.
        // Prompt-facing retrieval uses the resource mode's budget instead.
        const val MAX_HITS = 20
        const val MAX_SHOWN_HITS = 3
        val AVOID_PATTERN = Regex(
            "(?i)poison|toxic|deadly|venom|inedible|do not eat|don't eat|unsafe to eat",
        )
        val MEDICINE_PATTERN = Regex("(?i)pill|tablet|capsule|medicine|medication|pharmac")
    }
}
