package com.example.arkmobile.pack

/**
 * Turns a typed question into an FTS5 MATCH string. Tokens are OR'd so one
 * shared word is enough to surface a passage.
 */
object PackQuery {
    private val token = Regex("[\\p{L}\\p{N}]+")

    fun tokens(text: String): List<String> =
        token.findAll(text).map { it.value.lowercase() }.filter { it.isNotBlank() }.toList()

    fun match(text: String): String? {
        val parts = tokens(text)
        if (parts.isEmpty()) return null
        return parts.joinToString(" OR ") { "\"${it.replace("\"", "\"\"")}\"" }
    }

    /** How many query tokens appear as whole words in [text]. */
    fun hitCount(text: String, queryTokens: List<String>): Int {
        if (queryTokens.isEmpty()) return 0
        val words = tokens(text).toSet()
        return queryTokens.count { it in words }
    }
}
