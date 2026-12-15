package com.example.arkmobile.cards

/**
 * Keyword and phrase matcher. One listed phrase is enough to return a card,
 * so an ambiguous query shows every card that shares that phrase.
 */
object EmergencyCardMatcher {

    fun match(
        query: String,
        cards: List<EmergencyCard>,
        synonyms: Map<String, List<String>> = emptyMap(),
    ): List<EmergencyCard> {
        val wanted = tokens(query)
        if (wanted.isEmpty()) return cards
        return cards.map { card -> card to score(wanted, card, synonyms) }
            .filter { it.second > 0 }
            .sortedByDescending { it.second }
            .map { it.first }
    }

    private fun score(
        wanted: List<String>,
        card: EmergencyCard,
        synonyms: Map<String, List<String>>,
    ): Int {
        val phrases = card.phrases + card.phrases.flatMap { synonyms[it].orEmpty() }
        return phrases.map { tokens(it) }
            .filter { it.isNotEmpty() }
            .distinct()
            .count { phrase -> containsInOrder(wanted, phrase) }
    }

    internal fun tokens(text: String): List<String> =
        text.lowercase()
            .split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.isNotBlank() }

    private fun containsInOrder(query: List<String>, phrase: List<String>): Boolean {
        if (phrase.size > query.size) return false
        for (start in 0..query.size - phrase.size) {
            if (query.subList(start, start + phrase.size) == phrase) return true
        }
        return false
    }
}
