package com.example.arkmobile.cards

import com.example.arkmobile.library.JsonLite

/**
 * Reads the card file and the tuning phrase list. Placeholder cards are
 * dropped unless [allowPlaceholders] is true.
 */
object EmergencyCardLoader {

    fun load(text: String, allowPlaceholders: Boolean): List<EmergencyCard> {
        val root = requireObject(JsonLite.parse(text), "Card file must be a JSON object")
        val rows = listOrEmpty(root["cards"])
        return rows.map { parseCard(it) }.filter { allowPlaceholders || !it.placeholder }
    }

    /**
     * Maps a card phrase to extra phrases that should hit the same card.
     * The keys and values are matched as written, after the matcher's
     * normalizer runs.
     */
    fun loadSynonyms(text: String): Map<String, List<String>> {
        val root = requireObject(JsonLite.parse(text), "Synonym file must be a JSON object")
        val rows = listOrEmpty(root["expansions"])
        val synonyms = linkedMapOf<String, List<String>>()
        for (row in rows) {
            val fields = requireObject(row, "Each synonym entry must be an object")
            val phrase = requireString(fields, "phrase", "A synonym entry needs a phrase")
            synonyms[phrase] = stringList(fields["also"])
        }
        return synonyms
    }

    private fun parseCard(row: Any?): EmergencyCard {
        val fields = requireObject(row, "Each card must be an object")
        return EmergencyCard(
            id = requireString(fields, "id", "Card is missing id"),
            title = requireString(fields, "title", "Card is missing title"),
            urgency = requireString(fields, "urgency", "Card is missing urgency"),
            steps = stringList(fields["steps"]),
            warnings = stringList(fields["warnings"]),
            sourceName = requireString(fields, "sourceName", "Card is missing sourceName"),
            source = requireString(fields, "source", "Card is missing source"),
            reviewDate = requireString(fields, "reviewDate", "Card is missing reviewDate"),
            placeholder = fields["placeholder"] == true,
            phrases = stringList(fields["phrases"]),
        )
    }

    private fun requireObject(value: Any?, message: String): Map<*, *> {
        if (value is Map<*, *>) return value
        error(message)
    }

    private fun requireString(fields: Map<*, *>, key: String, message: String): String {
        val value = fields[key]
        if (value is String) return value
        error(message)
    }

    private fun listOrEmpty(value: Any?): List<*> =
        if (value is List<*>) value else emptyList<Any?>()

    private fun stringList(value: Any?): List<String> {
        if (value !is List<*>) return emptyList()
        return value.map { item ->
            if (item is String) item else error("Card lists must contain strings")
        }
    }
}
