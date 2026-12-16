package com.example.arkmobile.pack

/** Inclusive ranges of query words inside a passage. */
object PassageHighlight {
    fun ranges(text: String, query: String): List<IntRange> {
        val wanted = PackQuery.tokens(query).toSet()
        if (wanted.isEmpty()) return emptyList()
        return Regex("[\\p{L}\\p{N}]+").findAll(text)
            .filter { it.value.lowercase() in wanted }
            .map { it.range }
            .toList()
    }
}
