package com.example.arkmobile.identify

import com.example.arkmobile.library.PlantArticleMatch
import java.util.Locale

/**
 * One BioCLIP runner-up, still in its original rank, with only that
 * candidate's plant-archive article attached.
 */
data class RankedAlternative(
    val label: String,
    val score: Float,
    val source: String?,
)

/**
 * Keeps the visual ranking apart from which species has a library article.
 * Finding an article does not confirm a candidate and does not change the
 * species the photo ranking already chose.
 */
object PlantCandidateRanking {

    /**
     * A later round may add evidence only when it is still about [visualLeader].
     * A different BioCLIP or visual name is left as an alternative.
     */
    fun mayAdoptRound(visualLeader: String?, roundCandidate: String?): Boolean {
        if (roundCandidate.isNullOrBlank() || visualLeader.isNullOrBlank()) return true
        return PlantArticleMatch.sameName(roundCandidate, visualLeader) ||
            PlantArticleMatch.titleStartsWithName(roundCandidate, visualLeader)
    }

    /** The name shown for the identification. Library retrieval cannot replace it. */
    fun displayedSpecies(visualLeader: String?, libraryPreferredName: String?): String? = visualLeader

    /**
     * Runner-up candidates in the original BioCLIP order. [articles] maps a
     * scientific name to the archive source that belongs to that name.
     * The displayed leader is omitted. Nothing here is marked confirmed.
     */
    fun alternatives(
        candidates: List<BioClipCandidate>,
        displayedName: String?,
        articles: List<Pair<String, String>>,
    ): List<RankedAlternative> {
        return candidates
            .filterNot { candidate ->
                displayedName != null && (
                    candidate.label == displayedName ||
                        PlantArticleMatch.sameName(candidate.label, displayedName)
                    )
            }
            .map { candidate ->
                val source = articles.firstOrNull { (name, _) ->
                    PlantArticleMatch.sameName(name, candidate.label)
                }?.second
                RankedAlternative(candidate.label, candidate.similarity, source)
            }
    }

    fun alternativesNote(alternatives: List<RankedAlternative>): String? {
        if (alternatives.isEmpty()) return null
        return buildString {
            append("Other candidates in the original ranking. ")
            append("An article belongs to that name only and does not confirm the identification.")
            alternatives.forEach { alternative ->
                append("\n")
                append(alternative.label)
                append(" (")
                append(String.format(Locale.US, "%.2f", alternative.score))
                append("): ")
                if (alternative.source == null) {
                    append("no plant-archive article.")
                } else {
                    append(alternative.source)
                    append(".")
                }
            }
        }
    }
}
