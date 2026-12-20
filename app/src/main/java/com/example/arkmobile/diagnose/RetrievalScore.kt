package com.example.arkmobile.diagnose

/**
 * Recall@3 for one labeled list. The query string is used only by the
 * caller-supplied search and is not part of the result.
 */
internal object RetrievalScore {
    data class Labeled(val bucket: String, val relevant: List<Long>, val text: String)
    data class Bucket(val name: String, val count: Int, val mean: Double)

    fun at3(relevant: List<Long>, ranked: List<Long>): Double {
        if (relevant.isEmpty()) return 0.0
        val top = ranked.take(3).toSet()
        return relevant.count { it in top }.toDouble() / relevant.size.toDouble()
    }

    fun byBucket(items: List<Labeled>, rank: (String) -> List<Long>): List<Bucket> {
        val scores = linkedMapOf<String, MutableList<Double>>()
        for (item in items) {
            if (item.bucket != "critical" && item.bucket != "general") continue
            val score = at3(item.relevant, rank(item.text))
            scores.getOrPut(item.bucket) { mutableListOf() }.add(score)
        }
        return scores.map { (name, values) ->
            Bucket(name, values.size, values.sum() / values.size.toDouble())
        }
    }
}
