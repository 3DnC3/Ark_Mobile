package com.example.arkmobile.pack

/**
 * Combines FTS5 bm25 with cosine similarity.
 *
 * bm25 from SQLite is lower-is-better. Cosine is the dot product of two
 * L2-normalized vectors. A hit with only one of the two signals keeps that
 * signal. Ties break toward the smaller chunk id.
 *
 * tools/pack/benchmark_pack.py uses the same FTS ordering when the vector
 * leg is skipped.
 */
object PackRanker {
    data class Candidate(
        val chunkId: Long,
        val bm25: Double?,
        val cosine: Double?,
    )

    data class Scored(val candidate: Candidate, val score: Double)

    fun rank(candidates: List<Candidate>): List<Scored> {
        val ftsRaw = candidates.mapNotNull { candidate ->
            candidate.bm25?.let { candidate.chunkId to -it }
        }.toMap()
        val maxRaw = ftsRaw.values.maxOrNull()?.takeIf { it > 0.0 } ?: 0.0
        return candidates
            .map { candidate -> Scored(candidate, score(candidate, ftsRaw, maxRaw)) }
            .sortedWith(compareByDescending<Scored> { it.score }.thenBy { it.candidate.chunkId })
    }

    private fun score(candidate: Candidate, ftsRaw: Map<Long, Double>, maxRaw: Double): Double {
        val fts = ftsRaw[candidate.chunkId]?.let { raw -> if (maxRaw == 0.0) 0.0 else raw / maxRaw }
        val cosine = candidate.cosine?.let { (it + 1.0) / 2.0 }
        return when {
            fts != null && cosine != null -> 0.5 * fts + 0.5 * cosine
            fts != null -> fts
            cosine != null -> cosine
            else -> 0.0
        }
    }
}
